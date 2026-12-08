package app.trace.models.download

import app.trace.models.ModelFile
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * The only code in Trace that downloads anything. Pure logic over a [Transport],
 * so every rule is unit tested (see src/testFull):
 *  - nothing happens unless [isAllowed] (the master switch) says so, checked per chunk;
 *  - only HTTPS URLs on Hugging Face hosts ([HostPolicy]); redirects are checked hop by hop;
 *  - interrupted downloads resume from the .part file (HTTP Range);
 *  - the finished file must match the catalog's size, SHA-256 and SHA-512, or it is deleted.
 */
object HostPolicy {
    /** huggingface.co itself and its own CDN/storage hosts (*.hf.co), HTTPS only. */
    fun allowed(url: String): Boolean {
        val u = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        if (u.scheme != "https" || u.userInfo != null) return false
        if (u.port != -1 && u.port != 443) return false
        val host = u.host?.lowercase() ?: return false
        return host == "huggingface.co" || (host.endsWith(".hf.co") && host.length > ".hf.co".length)
    }
}

interface Transport {
    class Response(val code: Int, val contentLength: Long, val body: InputStream, val totalLength: Long)
    /** Opens [url] starting at byte [offset]. Implementations must refuse non-allowlisted redirects. */
    @Throws(IOException::class)
    fun open(url: String, offset: Long): Response
}

class DownloadBlocked(msg: String) : IOException(msg)
class ChecksumMismatch(msg: String) : IOException(msg)

object Downloader {
    @Throws(IOException::class)
    fun download(
        file: ModelFile,
        dest: File,
        transport: Transport,
        isAllowed: () -> Boolean,
        onProgress: (bytes: Long, total: Long) -> Unit = { _, _ -> },
    ) {
        if (!isAllowed()) throw DownloadBlocked("Internet access for downloads is switched off")
        if (!HostPolicy.allowed(file.url)) throw DownloadBlocked("Host not allowed: ${file.url}")
        dest.parentFile?.mkdirs()
        val part = File(dest.path + ".part")
        if (dest.exists() && dest.length() == file.size && verify(dest, file)) return
        if (part.length() > file.size) part.delete()

        if (part.length() < file.size) {
            val offset = part.length()
            val resp = transport.open(file.url, offset)
            if (resp.code == 200 && offset > 0) part.delete()  // server ignored Range: start over
            else if (resp.code != 206 && resp.code != 200) throw IOException("HTTP ${resp.code}")
            val append = resp.code == 206
            resp.body.use { input ->
                java.io.FileOutputStream(part, append).use { out ->
                    val buf = ByteArray(1 shl 16)
                    var done = if (append) offset else 0L
                    while (true) {
                        if (!isAllowed()) throw DownloadBlocked("Download stopped: internet access was switched off")
                        val n = input.read(buf)
                        if (n < 0) break
                        if (done + n > file.size) throw ChecksumMismatch("${file.name}: larger than expected")
                        out.write(buf, 0, n)
                        done += n
                        onProgress(done, file.size)
                    }
                }
            }
        }
        if (part.length() != file.size) throw IOException("${file.name}: incomplete (${part.length()} of ${file.size} bytes)")
        if (!verify(part, file)) {
            part.delete()
            throw ChecksumMismatch("${file.name}: checksum does not match the vetted file — deleted")
        }
        dest.delete()
        if (!part.renameTo(dest)) throw IOException("could not move ${file.name} into place")
    }

    fun verify(f: File, expected: ModelFile): Boolean {
        val d256 = MessageDigest.getInstance("SHA-256")
        val d512 = MessageDigest.getInstance("SHA-512")
        f.inputStream().use { s ->
            val buf = ByteArray(1 shl 20)
            while (true) { val n = s.read(buf); if (n < 0) break; d256.update(buf, 0, n); d512.update(buf, 0, n) }
        }
        fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
        return d256.digest().hex() == expected.sha256 && d512.digest().hex() == expected.sha512
    }
}
