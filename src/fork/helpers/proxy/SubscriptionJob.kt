package desu.inugram.helpers.proxy

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog

class SubscriptionJob : JobService() {
    private var active: JobParameters? = null

    override fun onStartJob(params: JobParameters): Boolean {
        ApplicationLoader.postInitApplication()
        active = params
        ProxySubscriptionHelper.tick {
            AndroidUtilities.runOnUIThread {
                if (active === params) {
                    active = null
                    jobFinished(params, false)
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        if (active === params) active = null
        return true
    }

    companion object {
        private const val ID = 0x506f7859

        fun enable(enabled: Boolean) {
            runCatching {
                val context = ApplicationLoader.applicationContext
                val jobs = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
                if (!enabled) jobs.cancel(ID)
                else if (jobs.allPendingJobs.none { it.id == ID }) {
                    jobs.schedule(JobInfo.Builder(ID, ComponentName(context, SubscriptionJob::class.java))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setPeriodic(15 * 60000L)
                        .setPersisted(true)
                        .build())
                }
            }.onFailure { FileLog.e(it) }
        }
    }
}
