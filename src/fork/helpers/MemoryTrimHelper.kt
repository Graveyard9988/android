package desu.inugram.helpers

import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ImageLoader

object MemoryTrimHelper {
    private const val BACKGROUND_DELAY_MS = 45_000L
    private const val MIN_INTERVAL_MS = 10_000L

    private var started = 0
    private var lastFullPurge: Long? = null
    private val delayedPurge = Runnable {
        if (started == 0) {
            when (InuConfig.MEMORY_TRIM_MODE.value) {
                1 -> ImageLoader.inu_trimCaches(false)
                2 -> purge()
            }
        }
    }

    @JvmStatic
    fun isEnabled() = InuConfig.MEMORY_TRIM_MODE.value in 1..2

    @JvmStatic
    fun init(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                started++
                AndroidUtilities.cancelRunOnUIThread(delayedPurge)
            }

            override fun onActivityStopped(activity: Activity) {
                started = (started - 1).coerceAtLeast(0)
                if (started == 0 && !activity.isChangingConfigurations && isEnabled()) {
                    AndroidUtilities.cancelRunOnUIThread(delayedPurge)
                    val delay = if (InuConfig.MEMORY_TRIM_MODE.value == 2) 5_000L else BACKGROUND_DELAY_MS
                    AndroidUtilities.runOnUIThread(delayedPurge, delay)
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                    level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                    level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
                ) purge()
            }

            override fun onConfigurationChanged(newConfig: Configuration) {}
            override fun onLowMemory() = purge()
        })
    }

    private fun purge() {
        if (!isEnabled()) return
        val now = SystemClock.elapsedRealtime()
        lastFullPurge?.let { if (now - it < MIN_INTERVAL_MS) return }
        lastFullPurge = now
        ImageLoader.inu_trimCaches(true)
    }
}
