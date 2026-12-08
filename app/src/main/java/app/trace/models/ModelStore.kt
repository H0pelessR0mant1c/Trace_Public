package app.trace.models

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * Where vetted models live (noBackupFilesDir/models/<id>/) and how they get
 * there: copied out of the APK (bundled), downloaded (full flavor), or imported
 * from files picked by the user. Nothing is usable until every file matches the
 * catalog's size, SHA-256 and SHA-512.
 */
object ModelStore {
    private const val TAG = "ModelStore"
    private const val MARKER = ".verified"

    fun root(c: Context) = File(c.noBackupFilesDir, "models")
    fun dir(c: Context, m: CatalogModel) = File(root(c), m.id)

    /** A stable fingerprint of what the catalog expects; the marker must match it. */
    fun fingerprint(m: CatalogModel): String =
        if (m.files.isEmpty()) "bundled-${m.bundledAsset}" else m.files.joinToString(";") { "${it.name}:${it.sha256}" }

    fun isBundled(c: Context, m: CatalogModel): Boolean =
        m.bundledAsset != null && c.assets.list("models/${m.bundledAsset}")?.isNotEmpty() == true

    /** Installed and verified at least once (cheap check: marker + sizes). */
    fun isInstalled(c: Context, m: CatalogModel): Boolean {
        val d = dir(c, m)
        val marker = File(d, MARKER)
        if (!marker.exists() || marker.readText() != fingerprint(m)) return false
        return m.files.all { f -> File(d, f.name).length() == f.size }
    }

    fun isAvailable(c: Context, m: CatalogModel) = isInstalled(c, m) || isBundled(c, m)

    fun installedBytes(c: Context, m: CatalogModel): Long =
        dir(c, m).listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    class VerificationException(msg: String) : Exception(msg)

    /** One read per file, both digests at once. */
    fun digests(input: InputStream, progress: (Long) -> Unit = {}): Pair<String, String> {
        val d256 = MessageDigest.getInstance("SHA-256")
        val d512 = MessageDigest.getInstance("SHA-512")
        val buf = ByteArray(1 shl 20)
        var done = 0L
        input.use { s ->
            while (true) {
                val n = s.read(buf)
                if (n < 0) break
                d256.update(buf, 0, n); d512.update(buf, 0, n)
                done += n
                progress(done)
            }
        }
        return d256.digest().hex() to d512.digest().hex()
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    /**
     * Full verification of an installed model (used at every load). Throws with
     * a precise message if anything differs.
     */
    private const val SEALED = ".sealed"
    /** A full re-hash happens in the charging + idle job; this is the fallback if that never got to run. */
    private const val FULL_MAX_AGE_MS = 30L * 24 * 3600 * 1000

    /** What a file looks like on disk (size + modification time), for the cheap check. */
    private fun stamp(d: File, m: CatalogModel) = m.files.joinToString(";") { f ->
        val file = File(d, f.name); "${f.name}:${file.length()}:${file.lastModified()}"
    }

    /**
     * Checks [m]'s files. [full] = read and hash every byte (SHA-256 + SHA-512). Otherwise, if a sealed record
     * says these exact files (size + modification time) passed a full check recently, that's enough.
     *
     * Why: 0.3 hashed every byte at every load (~500 MB for Qwen, ~630 MB for Parakeet), and the cleanup model
     * reloaded often, so the phone kept reading and hashing gigabytes and warmed up. The sealed record is
     * AES-256-GCM encrypted with the Keystore key, so it can't be edited to vouch for other files, and model
     * folders are private to Trace (changing them needs root). Any change in size or time forces a full check.
     */
    fun verify(c: Context, m: CatalogModel, full: Boolean = false, progress: (Float) -> Unit = {}) {
        if (m.files.isEmpty()) return  // test-only bundled model without a manifest
        val d = dir(c, m)
        for (f in m.files) {
            val file = File(d, f.name)
            if (!file.exists()) throw VerificationException("${f.name} is missing")
            if (file.length() != f.size) throw VerificationException("${f.name} has the wrong size")
        }
        if (!full && sealedOk(c, d, m)) return
        val total = m.downloadBytes.coerceAtLeast(1)
        var before = 0L
        for (f in m.files) {
            val file = File(d, f.name)
            val (s256, s512) = digests(file.inputStream()) { progress((before + it).toFloat() / total) }
            if (s256 != f.sha256 || s512 != f.sha512) {
                File(d, SEALED).delete()
                throw VerificationException("${f.name} failed its checksum")
            }
            before += f.size
        }
        File(d, MARKER).writeText(fingerprint(m))
        runCatching {
            val record = "${fingerprint(m)}|${stamp(d, m)}|${System.currentTimeMillis()}"
            File(d, SEALED).writeBytes(app.trace.security.KeyVault.encrypt(c, record.toByteArray()))
        }
    }

    private fun sealedOk(c: Context, d: File, m: CatalogModel): Boolean = runCatching {
        val parts = String(app.trace.security.KeyVault.decrypt(c, File(d, SEALED).readBytes())).split('|')
        parts.size == 3 && parts[0] == fingerprint(m) && parts[1] == stamp(d, m) &&
            System.currentTimeMillis() - parts[2].toLong() < FULL_MAX_AGE_MS
    }.getOrDefault(false)

    /** Full re-check of every installed model (run by [ModelVerifyJob] while charging and idle). */
    fun verifyAllFull(c: Context) {
        for (m in ModelCatalog.all) if (isInstalled(c, m)) runCatching { verify(c, m, full = true) }
            .onFailure { Log.w(TAG, "${m.id} failed its periodic check") }
    }

    /**
     * Makes [m] ready to load and returns its directory: copies a bundled model
     * out of the APK if needed, then verifies every file.
     */
    fun ensureReady(c: Context, m: CatalogModel, progress: (stage: String, Float) -> Unit = { _, _ -> }): File {
        val d = dir(c, m)
        if (!isInstalled(c, m)) {
            if (!isBundled(c, m)) throw VerificationException("${m.name} is not installed")
            copyBundled(c, m) { progress("Unpacking", it) }
            verify(c, m, full = true) { progress("Verifying", it) }
        }
        verify(c, m) { progress("Verifying", it) }
        return d
    }

    private fun copyBundled(c: Context, m: CatalogModel, progress: (Float) -> Unit) {
        val assetDir = "models/${m.bundledAsset}"
        val names = c.assets.list(assetDir)?.filter { it != "VERSION" }.orEmpty()
        val staging = File(root(c), "${m.id}.tmp").apply { deleteRecursively(); mkdirs() }
        val sizes = names.associateWith { n ->
            runCatching { c.assets.openFd("$assetDir/$n").use { it.length } }
                .getOrElse { c.assets.open("$assetDir/$n").use { s -> s.skip(Long.MAX_VALUE) } }
        }
        val total = sizes.values.sum().coerceAtLeast(1)
        var done = 0L
        val buf = ByteArray(1 shl 20)
        for (n in names) {
            c.assets.open("$assetDir/$n").use { input ->
                File(staging, n).outputStream().use { out ->
                    while (true) {
                        val r = input.read(buf); if (r < 0) break
                        out.write(buf, 0, r); done += r; progress(done.toFloat() / total)
                    }
                }
            }
        }
        val d = dir(c, m)
        d.deleteRecursively()
        check(staging.renameTo(d)) { "could not install ${m.id}" }
        if (m.files.isEmpty()) File(d, MARKER).writeText(fingerprint(m))
    }

    /**
     * Imports model files the user picked with the system file picker. Each picked
     * file is matched to a catalog file by name, streamed into staging while hashing,
     * and only moved into place if size + SHA-256 + SHA-512 all match.
     * Returns a human-readable result.
     */
    fun importFiles(c: Context, uris: List<Uri>, progress: (String, Float) -> Unit = { _, _ -> }): String {
        val results = mutableListOf<String>()
        val byName = mutableMapOf<String, Uri>()
        for (u in uris) displayName(c, u)?.let { byName[it] = u }
        var installed = 0
        for (m in ModelCatalog.all) {
            val wanted = m.files.filter { it.name in byName }
            if (wanted.isEmpty()) continue
            val d = dir(c, m).apply { mkdirs() }
            for (f in wanted) {
                val part = File(d, f.name + ".import")
                try {
                    val (s256, s512) = c.contentResolver.openInputStream(byName.getValue(f.name))!!.use { input ->
                        part.outputStream().use { out ->
                            digests(TeeInputStream(input, out)) { progress(f.name, it.toFloat() / f.size) }
                        }
                    }
                    if (part.length() != f.size || s256 != f.sha256 || s512 != f.sha512) {
                        part.delete(); results += "${f.name}: rejected (checksum does not match the vetted file)"
                    } else {
                        val target = File(d, f.name); target.delete()
                        check(part.renameTo(target))
                        results += "${f.name}: OK"
                    }
                } catch (e: Exception) {
                    part.delete(); results += "${f.name}: failed (${e.message})"
                }
            }
            if (m.files.all { File(d, it.name).length() == it.size }) {
                File(d, MARKER).writeText(fingerprint(m)); installed++
                results += "→ ${m.name} is ready"
            }
        }
        if (results.isEmpty()) return "None of the selected files belong to a vetted model."
        Log.i(TAG, "import: $installed model(s) completed")
        return results.joinToString("\n")
    }

    private fun displayName(c: Context, u: Uri): String? = runCatching {
        c.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()

    fun delete(c: Context, m: CatalogModel) {
        dir(c, m).deleteRecursively()
    }

    /** Removes leftovers from older Trace versions (models/<asset-dir>/). */
    fun cleanupLegacy(c: Context) {
        val known = (ModelCatalog.all + ModelCatalog.tinyForTests).map { it.id }.toSet()
        root(c).listFiles()?.filter { it.isDirectory && it.name !in known }?.forEach { it.deleteRecursively() }
    }
}

/** Copies everything read to [out] (used to hash while writing). */
class TeeInputStream(private val input: InputStream, private val out: java.io.OutputStream) : InputStream() {
    override fun read(): Int = input.read().also { if (it >= 0) out.write(it) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = input.read(b, off, len).also { if (it > 0) out.write(b, off, it) }
    override fun close() { input.close() }
}
