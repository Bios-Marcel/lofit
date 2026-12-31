package lofit

import android.content.Context
import android.util.AtomicFile
import androidx.core.util.writeBytes
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/** Device-local credentials. A backup restore must never undo a revocation. */
internal class McpApiKeys(context: Context, private val previousPermissions: Set<String>) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "mcp-keys.json"))

    companion object {
        private val lock = Any()
        private val encoder = Base64.getUrlEncoder().withoutPadding()

        private fun digest(token: String) =
            encoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(token.toByteArray()))
    }

    private fun record(hash: String, permissions: Set<String>) =
        JSONObject()
            .put("hash", hash)
            .put("permissions", JSONArray(permissions.intersect(McpTool.permissions)))

    private fun JSONObject.permissions(): Set<String> {
        val grants = optJSONArray("permissions") ?: return emptySet()
        return (0 until grants.length()).map { grants.optString(it) }.intersect(McpTool.permissions)
    }

    private fun write(keys: JSONObject) = file.writeBytes(keys.toString().toByteArray())

    private fun read(): JSONObject {
        if (!file.baseFile.exists()) return JSONObject()
        val keys = JSONObject(file.readFully().decodeToString())
        // LEGACY: Snapshot the old shared grants once for each digest-only key.
        val old = keys.keys().asSequence().filter { keys.get(it) is String }.toList()
        if (old.isNotEmpty()) {
            for (name in old) keys.put(name, record(keys.getString(name), previousPermissions))
            write(keys)
        }
        return keys
    }

    fun permissionsByName(): Map<String, Set<String>> =
        synchronized(lock) {
            val keys = read()
            keys.keys().asSequence().associateWith { keys.getJSONObject(it).permissions() }
        }

    fun create(name: String, permissions: Set<String>): String =
        synchronized(lock) {
            val keys = read()
            require(name.isNotBlank() && !keys.has(name))
            val token = encoder.encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })
            write(keys.put(name, record(digest(token), permissions)))
            token
        }

    fun updatePermissions(name: String, permissions: Set<String>) =
        synchronized(lock) {
            val keys = read()
            val hash = keys.getJSONObject(name).getString("hash")
            write(keys.put(name, record(hash, permissions)))
        }

    fun revoke(name: String) =
        synchronized(lock) {
            val keys = read()
            keys.remove(name)
            write(keys)
        }

    /** Null rejects the credential. An empty set authenticates but grants no tools. */
    fun permissionsFor(header: String?): Set<String>? {
        if (header == null || !header.startsWith("Bearer ", ignoreCase = true)) return null
        val candidate = digest(header.substring(7)).toByteArray()
        val keys = synchronized(lock) { read() }
        for (name in keys.keys()) {
            val key = keys.getJSONObject(name)
            if (MessageDigest.isEqual(candidate, key.getString("hash").toByteArray())) {
                return key.permissions()
            }
        }
        return null
    }
}
