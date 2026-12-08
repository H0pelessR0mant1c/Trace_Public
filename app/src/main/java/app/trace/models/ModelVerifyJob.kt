package app.trace.models

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Process

/**
 * Weekly full re-check (SHA-256 + SHA-512 of every byte) of installed models, only while the phone is
 * charging and idle, so it never warms the phone in your hand. Loads use the cheap sealed check.
 */
class ModelVerifyJob : JobService() {
    @Volatile private var thread: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            ModelStore.verifyAllFull(this)
            jobFinished(params, false)
        }, "trace-verify").apply { start() }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        thread?.interrupt()
        return true  // conditions changed (unplugged / in use): try again later
    }

    companion object {
        private const val JOB_ID = 4711
        fun schedule(c: Context) {
            val js = c.getSystemService(JobScheduler::class.java) ?: return
            if (js.getPendingJob(JOB_ID) != null) return
            js.schedule(JobInfo.Builder(JOB_ID, ComponentName(c, ModelVerifyJob::class.java))
                .setRequiresCharging(true).setRequiresDeviceIdle(true)
                .setPeriodic(7L * 24 * 3600 * 1000)
                .setPersisted(false)
                .build())
        }
    }
}
