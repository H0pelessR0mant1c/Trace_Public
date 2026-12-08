package app.trace.security

import android.content.Context
import android.util.Log
import java.io.File
import java.security.SecureRandom
import net.zetetic.database.sqlcipher.SQLiteDatabase

/**
 * Key for the SQLCipher database (History, Dictionary, Snippets): 32 random
 * bytes, stored only wrapped (AES-256-GCM) by the Keystore master key.
 * SQLCipher 4 encrypts every page with AES-256 and authenticates it with
 * HMAC-SHA512 (key derivation PBKDF2-HMAC-SHA512).
 */
object DbKey {
    private const val FILE = "db.key.enc"

    @Synchronized fun get(c: Context): ByteArray {
        val f = File(c.noBackupFilesDir, FILE)
        if (f.exists()) return KeyVault.decrypt(c, f.readBytes())
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val tmp = File(f.path + ".tmp")
        tmp.writeBytes(KeyVault.encrypt(c, key))
        check(tmp.renameTo(f)) { "could not store database key" }
        return key
    }

    /**
     * One-time migration: an existing plaintext trace.db from earlier versions is
     * re-written encrypted (sqlcipher_export), then the plaintext file is deleted.
     */
    /** True if [name] exists and is still an unencrypted SQLite file. */
    fun isPlaintext(c: Context, name: String): Boolean {
        val db = c.getDatabasePath(name)
        if (!db.exists() || db.length() < 16) return false
        val header = db.inputStream().use { s -> ByteArray(16).also { s.read(it) } }
        return String(header, Charsets.US_ASCII).startsWith("SQLite format 3")
    }

    /** Set when an old plaintext database couldn't be migrated (shown in Self-check; retried next start). */
    @Volatile var migrationError: String? = null

    fun migratePlaintext(c: Context, name: String, key: ByteArray) {
        if (!isPlaintext(c, name)) return
        val db = c.getDatabasePath(name)
        val enc = File(db.path + ".enc")
        enc.delete()
        var plain: SQLiteDatabase? = null
        try {
            plain = SQLiteDatabase.openDatabase(db.path, "", null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.CREATE_IF_NECESSARY, null)
            // CREATE is needed: ATTACH inherits the connection's flags and must create the new file.
            // One connection only: with write-ahead logging the pool may run each statement on a
            // different connection, and ATTACH only applies to the connection that ran it (this
            // failed in testing with "unknown database encrypted"). Disabling WAL also checkpoints
            // any data still in the -wal file into the main file first.
            plain.disableWriteAheadLogging()
            val version = plain.version
            val counts = TABLES.map { t -> count(plain, t) }
            // Path and key are bound, never written into the SQL: SQLite logs failing statements
            // to logcat, and the key must never appear there. The key is passed as a blob,
            // exactly as SupportOpenHelperFactory(key) passes it when Room opens the file.
            plain.execSQL("ATTACH DATABASE ? AS encrypted KEY ?", arrayOf<Any>(enc.path, key))
            plain.rawExecSQL("SELECT sqlcipher_export('encrypted')")
            plain.rawExecSQL("PRAGMA encrypted.user_version = $version")
            plain.rawExecSQL("DETACH DATABASE encrypted")
            plain.close(); plain = null
            // Check the encrypted copy opens with the key and has the same rows before replacing anything.
            val check = SQLiteDatabase.openDatabase(enc.path, key, null, SQLiteDatabase.OPEN_READONLY, null)
            val ok = check.version == version && TABLES.map { t -> count(check, t) } == counts
            check.close()
            check(ok) { "encrypted copy failed verification" }
            listOf("-wal", "-shm", "-journal").forEach { File(db.path + it).delete() }
            // Overwrite the plaintext before deleting it.
            val size = db.length().toInt().coerceAtMost(64 shl 20)
            runCatching { java.io.RandomAccessFile(db, "rw").use { f -> f.write(ByteArray(size)); f.fd.sync() } }
            db.delete()
            check(enc.renameTo(db)) { "could not move encrypted database into place" }
            migrationError = null
            Log.i("DbKey", "database migrated to SQLCipher")
        } catch (t: Throwable) {
            runCatching { plain?.close() }
            enc.delete()
            migrationError = "${t.javaClass.simpleName}: ${t.message}"
            Log.e("DbKey", "migration failed: ${t.javaClass.simpleName}")
            throw t
        }
    }

    private val TABLES = listOf("dictionary", "snippets", "history")
    private fun count(d: SQLiteDatabase, table: String): Long = runCatching {
        d.rawQuery("SELECT count(*) FROM $table", null).use { cur -> if (cur.moveToFirst()) cur.getLong(0) else -1L }
    }.getOrDefault(-1L)
}
