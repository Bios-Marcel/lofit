package lofit

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Small, bounded HTTP transport. Each connection carries one request and is then closed. */
internal class McpHttpServer(
    port: Int = PORT,
    private val networks: Map<McpNetwork, McpTransport> =
        mapOf(McpNetwork.LOCAL to McpTransport.HTTP),
    private val interfaces: McpInterfaces? = null,
    private val authorize: (String?) -> Set<String>? = { emptySet() },
    private val dispatch: (Request) -> String?,
) : Closeable {
    class Request(val body: String, val permissions: Set<String>)

    companion object {
        const val PORT = BuildConfig.MCP_PORT
        val PROTOCOL_VERSIONS = listOf("2025-03-26", "2025-06-18", "2025-11-25")
        internal const val MAX_BODY_BYTES = 8 * 1024 * 1024
        private const val MAX_HEADER_BYTES = 16 * 1024
    }

    private val tls = if (McpTransport.HTTPS in networks.values) McpTls.load() else null
    private val listener = ServerSocket()
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private val workers =
        ThreadPoolExecutor(
            2,
            2,
            0,
            TimeUnit.SECONDS,
            ArrayBlockingQueue(8),
            { task -> Thread(task, "lofit-mcp-request").apply { isDaemon = true } },
        )
    private val acceptThread =
        Thread(::acceptClients, "lofit-mcp-listener").apply { isDaemon = true }

    val port: Int
        get() = listener.localPort

    init {
        try {
            listener.reuseAddress = true
            // A wildcard listener survives VPN reconnects. Gate both ends of each socket below.
            listener.bind(InetSocketAddress(port))
        } catch (failure: IOException) {
            close()
            throw failure
        }
        acceptThread.start()
    }

    private fun acceptClients() {
        while (!listener.isClosed) {
            val client =
                try {
                    listener.accept()
                } catch (_: IOException) {
                    break
                }
            clients.add(client)
            try {
                workers.execute {
                    try {
                        client.use(::acceptConnection)
                    } finally {
                        clients.remove(client)
                    }
                }
            } catch (_: RejectedExecutionException) {
                clients.remove(client)
                client.close()
            }
        }
    }

    override fun close() {
        listener.close()
        // A blocked accept can hold the port until it unwinds. Wait before the next bind.
        try {
            acceptThread.join()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            clients.forEach { runCatching { it.close() } }
            workers.shutdownNow()
        }
    }

    private fun acceptConnection(client: Socket) {
        try {
            client.soTimeout = 5_000
            val local = client.localAddress
            val mode =
                if (local.isLoopbackAddress || local in interfaces?.addresses.orEmpty())
                    networks.transport(local, client.inetAddress)
                else McpTransport.OFF
            when (mode) {
                McpTransport.OFF -> respond(client, 403, "Network disabled")
                McpTransport.HTTP -> serve(client, "http")
                McpTransport.HTTPS ->
                    checkNotNull(tls).wrap(client).use {
                        it.startHandshake()
                        serve(it, "https")
                    }
            }
        } catch (_: IOException) {
            // Disconnected, invalid handshake or listener stopped.
        } catch (_: Exception) {
            // A keystore error must close the connection without falling back to HTTP.
        }
    }

    private fun serve(client: Socket, scheme: String) {
        try {
            val input = BufferedInputStream(client.getInputStream())
            var headerBytes = 0
            fun line(): String {
                val bytes = ByteArrayOutputStream()
                while (true) {
                    val byte = input.read()
                    if (byte == -1) throw HttpFailure(400, "Incomplete request")
                    if (++headerBytes > MAX_HEADER_BYTES)
                        throw HttpFailure(431, "Headers too large")
                    if (byte == 10) break
                    bytes.write(byte)
                }
                return bytes.toString(Charsets.US_ASCII.name()).removeSuffix("\r")
            }
            val request = line().split(' ')
            if (request.size != 3 || request[2] != "HTTP/1.1")
                throw HttpFailure(400, "Invalid request")
            val headers = mutableMapOf<String, String>()
            while (true) {
                val header = line()
                if (header.isEmpty()) break
                val colon = header.indexOf(':')
                if (colon < 1) throw HttpFailure(400, "Invalid header")
                val name = header.substring(0, colon).lowercase(Locale.ROOT)
                if (headers.put(name, header.substring(colon + 1).trim()) != null) {
                    throw HttpFailure(400, "Duplicate header")
                }
            }
            if (!allowsAuthority(headers["host"], client.localAddress))
                throw HttpFailure(403, "Invalid host")
            headers["origin"]?.let { origin ->
                val uri = runCatching { URI(origin) }.getOrNull()
                if (
                    uri == null ||
                        uri.scheme != scheme ||
                        !allowsAuthority(uri.rawAuthority, client.localAddress) ||
                        !uri.rawPath.isNullOrEmpty() ||
                        uri.rawQuery != null ||
                        uri.rawFragment != null
                ) {
                    throw HttpFailure(403, "Invalid origin")
                }
            }
            if (request[1] != "/mcp") throw HttpFailure(404, "Not found")
            if (request[0] != "POST") {
                respond(client, 405, "Method not allowed", "Allow: POST\r\n")
                return
            }
            fun permissions() =
                authorize(headers["authorization"]) ?: throw HttpFailure(401, "API key required")
            permissions()
            headers["mcp-protocol-version"]?.let {
                if (it !in PROTOCOL_VERSIONS)
                    throw HttpFailure(400, "Unsupported MCP protocol version")
            }
            if (headers["content-type"]?.substringBefore(';')?.trim() != "application/json") {
                throw HttpFailure(415, "Use application/json")
            }
            val accept =
                headers["accept"].orEmpty().split(',').map { it.substringBefore(';').trim() }
            if ("application/json" !in accept && "*/*" !in accept)
                throw HttpFailure(406, "Accept application/json")
            val body =
                if (headers["transfer-encoding"] != null) {
                    if (
                        headers.containsKey("content-length") ||
                            headers["transfer-encoding"] != "chunked"
                    ) {
                        throw HttpFailure(400, "Invalid transfer encoding")
                    }
                    val bytes = ByteArrayOutputStream()
                    while (true) {
                        val size =
                            line().substringBefore(';').toIntOrNull(16)
                                ?: throw HttpFailure(400, "Invalid chunk")
                        if (size < 0 || size > MAX_BODY_BYTES - bytes.size())
                            throw HttpFailure(413, "Body too large")
                        if (size == 0) {
                            if (line().isNotEmpty()) throw HttpFailure(400, "Trailers unsupported")
                            break
                        }
                        bytes.write(readBody(input, size))
                        if (input.read() != 13 || input.read() != 10)
                            throw HttpFailure(400, "Invalid chunk")
                    }
                    bytes.toByteArray()
                } else {
                    val size =
                        headers["content-length"]?.toLongOrNull()
                            ?: throw HttpFailure(411, "Length required")
                    if (size < 0) throw HttpFailure(400, "Invalid length")
                    if (size > MAX_BODY_BYTES) throw HttpFailure(413, "Body too large")
                    readBody(input, size.toInt())
                }
            // The key may have been revoked during a slow upload.
            val response = dispatch(Request(body.toString(Charsets.UTF_8), permissions()))
            if (response == null) respond(client, 202, "") else respond(client, 200, response)
        } catch (failure: HttpFailure) {
            val challenge =
                if (failure.status == 401) "WWW-Authenticate: Bearer realm=\"Lofit\"\r\n" else ""
            runCatching { respond(client, failure.status, failure.message.orEmpty(), challenge) }
        } catch (_: IOException) {
            // Client disconnected or the toggle closed this socket.
        } catch (_: Exception) {
            runCatching { respond(client, 503, "MCP unavailable") }
        }
    }

    private fun allowsAuthority(authority: String?, local: InetAddress): Boolean {
        if (authority == null) return false
        val uri = runCatching { URI("http://$authority") }.getOrNull() ?: return false
        if (
            uri.port != port ||
                uri.rawUserInfo != null ||
                !uri.rawPath.isNullOrEmpty() ||
                uri.rawQuery != null ||
                uri.rawFragment != null
        )
            return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        if (host == "localhost") return local.isLoopbackAddress
        // Only numeric addresses: do not resolve untrusted DNS names from Host/Origin.
        if (!host.matches(Regex("[0-9.]+|\\[[0-9a-f:]+]"))) return false
        val address = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return false
        return address == local
    }

    private fun readBody(input: BufferedInputStream, size: Int): ByteArray {
        val bytes = ByteArray(size)
        var read = 0
        while (read < size) {
            val count = input.read(bytes, read, size - read)
            if (count < 0) throw HttpFailure(400, "Incomplete body")
            read += count
        }
        return bytes
    }

    private fun respond(client: Socket, status: Int, body: String, extraHeaders: String = "") {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val reason =
            when (status) {
                200 -> "OK"
                202 -> "Accepted"
                400 -> "Bad Request"
                401 -> "Unauthorized"
                403 -> "Forbidden"
                404 -> "Not Found"
                405 -> "Method Not Allowed"
                406 -> "Not Acceptable"
                411 -> "Length Required"
                413 -> "Content Too Large"
                415 -> "Unsupported Media Type"
                431 -> "Request Header Fields Too Large"
                else -> "Service Unavailable"
            }
        val type = if (status == 200) "application/json" else "text/plain"
        client.getOutputStream().apply {
            write(
                ("HTTP/1.1 $status $reason\r\nContent-Type: $type; charset=utf-8\r\n" +
                        "Content-Length: ${bytes.size}\r\nConnection: close\r\nCache-Control: no-store\r\n" +
                        extraHeaders +
                        "\r\n")
                    .toByteArray(Charsets.US_ASCII)
            )
            write(bytes)
            flush()
        }
    }

    private class HttpFailure(val status: Int, message: String) : Exception(message)
}
