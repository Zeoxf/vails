package com.vails.core.downloader

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.Calendar
import com.vails.core.recovery.Recovery

/** Membangunkan antrean pada awal jendela jadwal, walau proses aplikasi sudah mati. Tidak bertahan setelah reboot. */
class StartJobService : JobService() {
    private val handler = Handler(Looper.getMainLooper())

    override fun onStartJob(params: JobParameters): Boolean {
        if (Recovery.blocked("downloader")) return false
        var created: DownloadEngine? = null
        Recovery.guard("downloader", "jadwal unduhan") { created = DownloadEngine.get(this).also { it.scheduler.wake() } }
        val engine = created ?: return false
        handler.postDelayed(object : Runnable {
            override fun run() {
                val running = engine.store.list().any {
                    it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.VERIFYING
                }
                if (running) {
                    handler.postDelayed(this, 5000L)
                } else {
                    jobFinished(params, false)
                    schedule(this@StartJobService, engine.startRules.window) // besok
                }
            }
        }, 5000L)
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        handler.removeCallbacksAndMessages(null)
        return true // sistem menghentikan job: jadwalkan ulang
    }

    companion object {
        private const val JOB_ID = 4114

        fun schedule(context: Context, window: String) {
            val jobs = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            val from = StartRules.parseWindow(window)?.first
            if (from == null) {
                jobs.cancel(JOB_ID)
                return
            }
            val now = Calendar.getInstance()
            val next = (now.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, from)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                if (!after(now)) add(Calendar.DAY_OF_MONTH, 1)
            }
            jobs.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(context, StartJobService::class.java))
                    .setMinimumLatency(next.timeInMillis - now.timeInMillis)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .build(),
            )
        }
    }
}
