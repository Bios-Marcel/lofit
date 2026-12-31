package lofit

import java.net.InetAddress
import java.net.Socket
import java.net.SocketException
import org.junit.Assert.*
import org.junit.Test

class McpHttpServerTest {
    @Test
    fun networksSelectTransportByBothEndpoints() {
        val modes =
            mapOf(
                McpNetwork.LOCAL to McpTransport.HTTP,
                McpNetwork.TAILSCALE to McpTransport.HTTPS,
                McpNetwork.LAN to McpTransport.OFF,
            )
        val cases =
            mapOf(
                McpNetwork.LOCAL to listOf("127.0.0.1", "::1"),
                McpNetwork.LAN to listOf("192.168.1.2", "10.0.0.1", "172.31.0.2"),
                McpNetwork.TAILSCALE to
                    listOf("100.64.0.1", "100.127.255.254", "fd7a:115c:a1e0::1"),
                null to
                    listOf(
                        "100.63.255.255",
                        "100.128.0.1",
                        "8.8.8.8",
                        "fd7a:115c:a1df::1",
                        "fd7a:115c:a1e1::1",
                        "2001:db8::1",
                    ),
            )
        for ((network, hosts) in cases) for (local in hosts) {
            val address = InetAddress.getByName(local)
            assertEquals(network, McpNetwork.of(address))
            for ((other, peers) in cases) for (remote in peers) {
                val expected =
                    if (network == null || network != other) McpTransport.OFF
                    else modes.getValue(network)
                assertEquals(
                    "$local <- $remote",
                    expected,
                    modes.transport(address, InetAddress.getByName(remote)),
                )
            }
        }
    }

    private fun request(
        server: McpHttpServer,
        headers: String = "",
        body: String = "{}",
        method: String = "POST",
        path: String = "/mcp",
    ): String =
        Socket("127.0.0.1", server.port).use { socket ->
            socket.soTimeout = 2_000
            socket
                .getOutputStream()
                .write(
                    ("$method $path HTTP/1.1\r\nHost: localhost:${server.port}\r\n" +
                            "Content-Type: application/json\r\nAccept: application/json, text/event-stream\r\n" +
                            headers +
                            "Content-Length: ${body.toByteArray().size}\r\n\r\n$body")
                        .toByteArray()
                )
            socket.getInputStream().bufferedReader().readText()
        }

    @Test
    fun unauthorizedRequestsNeverDispatch() {
        var calls = 0
        McpHttpServer(
                0,
                authorize = { if (it == "Bearer valid") setOf("routine_read") else null },
            ) {
                assertEquals(setOf("routine_read"), it.permissions)
                calls++
                "{}"
            }
            .use { server ->
                for (headers in
                    listOf(
                        "",
                        "Authorization: Bearer revoked\r\n",
                        "Authorization: Basic valid\r\n",
                    )) {
                    val result = request(server, headers)
                    assertTrue(result, result.startsWith("HTTP/1.1 401"))
                    assertTrue(result.contains("WWW-Authenticate: Bearer"))
                }
                assertEquals(0, calls)
                assertTrue(
                    request(server, "Authorization: Bearer valid\r\n").startsWith("HTTP/1.1 200")
                )
                assertEquals(1, calls)
            }
    }

    @Test
    fun postDispatchesAndNotificationsReturnAccepted() {
        val received = mutableListOf<String>()
        McpHttpServer(0) {
                received.add(it.body)
                if (it.body == "notification") null else "{\"result\":{}}"
            }
            .use { server ->
                val result = request(server, body = "{\"name\":\"力量\"}")
                assertTrue(result.startsWith("HTTP/1.1 200"))
                assertTrue(result.endsWith("{\"result\":{}}"))
                assertEquals("{\"name\":\"力量\"}", received.single())
                assertTrue(request(server, body = "notification").startsWith("HTTP/1.1 202"))
            }
    }

    @Test
    fun invalidOriginsHostsVersionsPathsAndMethodsNeverDispatch() {
        var calls = 0
        McpHttpServer(0) {
                calls++
                "{}"
            }
            .use { server ->
                assertTrue(
                    request(server, "Origin: https://evil.example\r\n").startsWith("HTTP/1.1 403")
                )
                assertTrue(request(server, "Origin: null\r\n").startsWith("HTTP/1.1 403"))
                assertTrue(
                    request(server, "MCP-Protocol-Version: unsupported\r\n")
                        .startsWith("HTTP/1.1 400")
                )
                assertTrue(request(server, method = "GET").startsWith("HTTP/1.1 405"))
                assertTrue(request(server, path = "/routines").startsWith("HTTP/1.1 404"))
                val badHost = raw(server, "POST /mcp HTTP/1.1\r\nHost: evil.example\r\n\r\n")
                assertTrue(badHost.startsWith("HTTP/1.1 403"))
                assertEquals(0, calls)
                assertTrue(
                    request(server, "Origin: http://localhost:${server.port}\r\n")
                        .startsWith("HTTP/1.1 200")
                )
                assertEquals(1, calls)
                assertTrue(
                    raw(
                            server,
                            "POST /mcp HTTP/1.1\r\nHost: 100.100.100.100:${server.port}\r\n\r\n",
                        )
                        .startsWith("HTTP/1.1 403")
                )
                assertTrue(
                    request(server, "Origin: http://localhost:${server.port}@evil.example\r\n")
                        .startsWith("HTTP/1.1 403")
                )
                assertTrue(
                    request(server, "Origin: http://localhost:${server.port}/mcp\r\n")
                        .startsWith("HTTP/1.1 403")
                )
                assertEquals(1, calls)
            }
    }

    @Test
    fun chunkedRequestsWorkAndOversizedBodiesAreRejectedBeforeReading() {
        McpHttpServer(0) {
                assertEquals("{}", it.body)
                "{}"
            }
            .use { server ->
                val headers =
                    "POST /mcp HTTP/1.1\r\nHost: localhost:${server.port}\r\n" +
                        "Content-Type: application/json\r\nAccept: application/json\r\n"
                assertTrue(
                    raw(server, headers + "Transfer-Encoding: chunked\r\n\r\n2\r\n{}\r\n0\r\n\r\n")
                        .startsWith("HTTP/1.1 200")
                )
                assertTrue(
                    raw(
                            server,
                            headers + "Content-Length: ${McpHttpServer.MAX_BODY_BYTES + 1}\r\n\r\n",
                        )
                        .startsWith("HTTP/1.1 413")
                )
                assertTrue(
                    raw(
                            server,
                            headers +
                                "Transfer-Encoding: chunked\r\n\r\n${(McpHttpServer.MAX_BODY_BYTES + 1).toString(16)}\r\n",
                        )
                        .startsWith("HTTP/1.1 413")
                )
                assertTrue(
                    raw(
                            server,
                            headers + "Transfer-Encoding: chunked\r\nContent-Length: 2\r\n\r\n{}",
                        )
                        .startsWith("HTTP/1.1 400")
                )
            }
    }

    @Test
    fun closeDisconnectsPendingClientsAndReleasesThePort() {
        val server =
            McpHttpServer(0) {
                fail("Incomplete request must not dispatch")
                null
            }
        val port = server.port
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 2_000
            socket.getOutputStream().write("POST /mcp HTTP/1.1\r\n".toByteArray())
            server.close()
            try {
                assertEquals(-1, socket.getInputStream().read())
            } catch (_: SocketException) {
                // A reset also confirms that the server closed the pending connection.
            }
        }
        McpHttpServer(port) { "{}" }.use { assertTrue(request(it).startsWith("HTTP/1.1 200")) }
    }

    private fun raw(server: McpHttpServer, request: String): String =
        Socket("127.0.0.1", server.port).use {
            it.soTimeout = 2_000
            it.getOutputStream().write(request.toByteArray())
            it.getInputStream().bufferedReader().readText()
        }
}
