package app.trace.models.download

import app.trace.models.ModelFile
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloaderTest {
    @get:Rule val tmp = TemporaryFolder()

    private val payload = ByteArray(300_000) { (it * 31 % 251).toByte() }
    private fun hex(algo: String, b: ByteArray) = MessageDigest.getInstance(algo).digest(b).joinToString("") { "%02x".format(it) }
    private val good = ModelFile("model.bin", "https://huggingface.co/x/y/resolve/abc/model.bin", payload.size.toLong(),
        hex("SHA-256", payload), hex("SHA-512", payload))

    /** Fake server: serves [data], supports Range, can cut the connection after [cutAfter] bytes. */
    private class FakeTransport(val data: ByteArray, var cutAfter: Long = Long.MAX_VALUE, val honourRange: Boolean = true) : Transport {
        var requests = mutableListOf<Long>()
        override fun open(url: String, offset: Long): Transport.Response {
            requests += offset
            val start = if (honourRange) offset.toInt() else 0
            val body = data.copyOfRange(start, data.size)
            val limit = cutAfter
            val stream = object : InputStream() {
                val inner = ByteArrayInputStream(body); var sent = 0L
                override fun read(): Int = if (sent >= limit) throw IOException("connection reset") else inner.read().also { if (it >= 0) sent++ }
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (sent >= limit) throw IOException("connection reset")
                    val n = inner.read(b, off, minOf(len.toLong(), limit - sent).toInt())
                    if (n > 0) sent += n
                    return n
                }
            }
            return Transport.Response(if (honourRange && offset > 0) 206 else 200, body.size.toLong(), stream, data.size.toLong())
        }
    }

    @Test fun correctFileIsAccepted() {
        val dest = File(tmp.root, "m/model.bin")
        Downloader.download(good, dest, FakeTransport(payload), { true })
        assertTrue(dest.exists()); assertEquals(payload.size.toLong(), dest.length())
        assertFalse(File(dest.path + ".part").exists())
    }

    @Test fun corruptedFileIsRejectedAndDeleted() {
        val bad = payload.copyOf().also { it[1234] = (it[1234] + 1).toByte() }
        val dest = File(tmp.root, "m/model.bin")
        try { Downloader.download(good, dest, FakeTransport(bad), { true }); fail("accepted a corrupted file") }
        catch (e: ChecksumMismatch) { /* expected */ }
        assertFalse(dest.exists()); assertFalse(File(dest.path + ".part").exists())
    }

    @Test fun interruptedDownloadResumes() {
        val dest = File(tmp.root, "m/model.bin")
        val t = FakeTransport(payload, cutAfter = 100_000)
        try { Downloader.download(good, dest, t, { true }); fail("should have been interrupted") } catch (e: IOException) { }
        assertEquals(100_000L, File(dest.path + ".part").length())
        t.cutAfter = Long.MAX_VALUE
        Downloader.download(good, dest, t, { true })
        assertEquals(listOf(0L, 100_000L), t.requests)  // second request used Range
        assertTrue(dest.exists())
    }

    @Test fun serverIgnoringRangeRestartsCleanly() {
        val dest = File(tmp.root, "m/model.bin")
        File(dest.path + ".part").apply { parentFile.mkdirs(); writeBytes(payload.copyOf(50_000)) }
        Downloader.download(good, dest, FakeTransport(payload, honourRange = false), { true })
        assertTrue(Downloader.verify(dest, good))
    }

    @Test fun switchOffBlocksBeforeAnyConnection() {
        val t = FakeTransport(payload)
        try { Downloader.download(good, File(tmp.root, "x.bin"), t, { false }); fail() } catch (e: DownloadBlocked) { }
        assertTrue(t.requests.isEmpty())
    }

    @Test fun switchingOffMidDownloadStops() {
        var reads = 0
        try { Downloader.download(good, File(tmp.root, "x.bin"), FakeTransport(payload), { reads++ < 2 }); fail() } catch (e: DownloadBlocked) { }
    }

    @Test fun hostPolicy() {
        assertTrue(HostPolicy.allowed("https://huggingface.co/a/b/resolve/c/d"))
        assertTrue(HostPolicy.allowed("https://us.aws.cdn.hf.co/xet/abc"))
        assertTrue(HostPolicy.allowed("https://cas-bridge.xethub.hf.co/x"))
        assertFalse(HostPolicy.allowed("http://huggingface.co/a"))            // not HTTPS
        assertFalse(HostPolicy.allowed("https://huggingface.co.evil.com/a"))  // look-alike
        assertFalse(HostPolicy.allowed("https://evilhf.co/a"))
        assertFalse(HostPolicy.allowed("https://hf.co.attacker.net/a"))
        assertFalse(HostPolicy.allowed("https://user@huggingface.co/a"))     // credentials in URL
        assertFalse(HostPolicy.allowed("https://huggingface.co:8443/a"))      // odd port
        assertFalse(HostPolicy.allowed("https://github.com/x"))
    }

    @Test fun nonAllowlistedUrlNeverConnects() {
        val t = FakeTransport(payload)
        val evil = good.copy(url = "https://example.com/model.bin")
        try { Downloader.download(evil, File(tmp.root, "x.bin"), t, { true }); fail() } catch (e: DownloadBlocked) { }
        assertTrue(t.requests.isEmpty())
    }
}
