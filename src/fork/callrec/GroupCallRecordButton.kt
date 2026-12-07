package desu.inugram.callrec

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.voip.VoIPService

object GroupCallRecordButton {
    @JvmStatic
    fun attach(row: LinearLayout) {
        val context = row.context
        val capsule = CallRecordCapsule(context)
        capsule.visibility = View.GONE
        capsule.onToggle = Runnable { CallRecording.toggle(AndroidUtilities.findActivity(context)) }
        val sync = CallRecording.Listener { capsule.setAvailable(CallRecording.isAvailable(VoIPService.getSharedInstance())) }
        capsule.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                CallRecording.addListener(sync)
                sync.onCallRecordingChanged()
            }

            override fun onViewDetachedFromWindow(v: View) {
                CallRecording.removeListener(sync)
            }
        })
        val params = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28f))
        params.gravity = Gravity.CENTER_VERTICAL
        params.rightMargin = dp(4f)
        row.addView(capsule, 0, params)
    }
}
