package app.trace.security

import android.content.Context
import java.io.File
import org.json.JSONObject

/**
 * Small encrypted key-value store for anything that reveals how Trace is used
 * (per-app insertion log, stats, auto-learn hints). The whole map is one
 * AES-256-GCM blob, so even the key names (e.g. app package names) are hidden.
 */
object SecureStore {
    private const val FILE = "secure_store.bin"
    private var cache: JSONObject? = null

    private fun file(c: Context) = File(c.noBackupFilesDir, FILE)

    @Synchronized private fun data(c: Context): JSONObject {
        cache?.let { return it }
        val f = file(c)
        val obj = if (f.exists()) runCatching { JSONObject(String(KeyVault.decrypt(c, f.readBytes()))) }.getOrElse { JSONObject() } else JSONObject()
        cache = obj
        return obj
    }

    @Synchronized private fun save(c: Context) {
        val f = file(c)
        val tmp = File(f.path + ".tmp")
        tmp.writeBytes(KeyVault.encrypt(c, data(c).toString().toByteArray()))
        tmp.renameTo(f)
    }

    @Synchronized fun getLong(c: Context, key: String, def: Long = 0L) = data(c).optLong(key, def)
    @Synchronized fun getString(c: Context, key: String): String? = data(c).optString(key, "").ifEmpty { null }
    @Synchronized fun putLong(c: Context, key: String, v: Long) { data(c).put(key, v); save(c) }
    @Synchronized fun putString(c: Context, key: String, v: String?) { if (v == null) data(c).remove(key) else data(c).put(key, v); save(c) }
    @Synchronized fun keys(c: Context): List<String> = data(c).keys().asSequence().toList()
    @Synchronized fun keysWithPrefix(c: Context, prefix: String): List<String> = keys(c).filter { it.startsWith(prefix) }

    @Synchronized fun removePrefix(c: Context, prefix: String) {
        keys(c).filter { it.startsWith(prefix) }.forEach { data(c).remove(it) }; save(c)
    }
}
