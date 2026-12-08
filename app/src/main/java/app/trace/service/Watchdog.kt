package app.trace.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/**
 * Periodic check (every ~15 min, Android's minimum) that the speech engine is
 * bound and loaded. The accessibility service is the primary keep-alive; this
 * catches the case where MagicOS killed the engine process quietly.
 */
class Watchdog : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        DictationHost.connect()
        return false
    }
    override fun onStopJob(params: JobParameters?) = true

    companion object {
        fun schedule(c: Context) {
            val js = c.getSystemService(JobScheduler::class.java)
            if (js.getPendingJob(42) != null) return
            js.schedule(JobInfo.Builder(42, ComponentName(c, Watchdog::class.java))
                .setPeriodic(15 * 60 * 1000L).setPersisted(true).build())
        }
    }
}
