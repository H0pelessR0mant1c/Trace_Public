package app.trace.models.download

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Network self-test (lives in the only package allowed to touch the network).
 * Offline build: no INTERNET permission, so the kernel refuses to create an
 * internet socket (EACCES). Full build: shows whether the phone's per-app
 * network toggle (or the downloads switch being off) blocks Trace.
 * It never sends a packet; at most a TCP connect is attempted.
 */
object NetworkProbe {
    fun hasInternetPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.INTERNET) == PackageManager.PERMISSION_GRANTED

    /** Returns a human-readable verdict. "BLOCKED" is the expected, good outcome. */
    fun selfTest(context: Context): String {
        val perm = if (hasInternetPermission(context)) "INTERNET permission PRESENT (unexpected!)" else "no INTERNET permission"
        val socket = try {
            Socket().use { it.connect(InetSocketAddress("1.1.1.1", 443), 1000) }
            "socket CONNECTED — network is reachable (FAIL)"
        } catch (e: SecurityException) {
            "socket BLOCKED by OS (${e.javaClass.simpleName})"
        } catch (e: java.io.IOException) {
            val m = e.message.orEmpty()
            if ("EACCES" in m || "EPERM" in m || "Permission denied" in m) "socket BLOCKED by OS ($m)"
            else "socket failed for another reason: $m (check manually)"
        }
        return "$perm · $socket"
    }
}
