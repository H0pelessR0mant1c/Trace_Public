package app.trace.models.download

import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * HTTPS with TLS 1.3 only, system trust store only (no user-added CAs: see
 * network_security_config), no automatic redirects: every hop is checked
 * against [HostPolicy] before it is followed.
 */
class HttpsTransport : Transport {
    private val tls13: SSLSocketFactory = Tls13Only(SSLContext.getInstance("TLSv1.3").apply { init(null, null, null) }.socketFactory)

    override fun open(url: String, offset: Long): Transport.Response {
        var current = url
        repeat(MAX_HOPS) {
            if (!HostPolicy.allowed(current)) throw DownloadBlocked("Refusing to connect to ${URL(current).host}")
            val c = URL(current).openConnection() as HttpsURLConnection
            c.sslSocketFactory = tls13
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.useCaches = false
            c.setRequestProperty("User-Agent", "Trace-model-downloader")
            c.setRequestProperty("Accept-Encoding", "identity")
            if (offset > 0) c.setRequestProperty("Range", "bytes=$offset-")
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw IOException("redirect without location")
                current = URL(URL(current), loc).toString()
                c.disconnect()
                return@repeat
            }
            if (code != 200 && code != 206) { c.disconnect(); throw IOException("HTTP $code") }
            val len = c.contentLengthLong
            return Transport.Response(code, len, c.inputStream, if (code == 206) offset + len else len)
        }
        throw IOException("too many redirects")
    }

    private class Tls13Only(private val d: SSLSocketFactory) : SSLSocketFactory() {
        private fun Socket.only13(): Socket = apply { (this as? SSLSocket)?.enabledProtocols = arrayOf("TLSv1.3") }
        override fun getDefaultCipherSuites(): Array<String> = d.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = d.supportedCipherSuites
        override fun createSocket(s: Socket?, host: String?, port: Int, autoClose: Boolean): Socket = d.createSocket(s, host, port, autoClose).only13()
        override fun createSocket(host: String?, port: Int): Socket = d.createSocket(host, port).only13()
        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket = d.createSocket(host, port, localHost, localPort).only13()
        override fun createSocket(host: InetAddress?, port: Int): Socket = d.createSocket(host, port).only13()
        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket = d.createSocket(address, port, localAddress, localPort).only13()
    }

    companion object { private const val MAX_HOPS = 5 }
}
