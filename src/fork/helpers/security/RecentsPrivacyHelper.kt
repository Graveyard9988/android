package desu.inugram.helpers.security

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import desu.inugram.InuConfig

object RecentsPrivacyHelper {
    private var applied = false

    @JvmStatic
    fun init(app: Application) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                sync(activity)
            }

            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    @JvmStatic
    fun sync(activity: Activity?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || activity == null) return
        val hide = InuConfig.HIDE_RECENTS_PREVIEW.value
        if (!hide && !applied) return
        applied = hide
        activity.setRecentsScreenshotEnabled(!hide)
    }
}
