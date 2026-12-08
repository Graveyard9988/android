package desu.inugram.helpers.chat

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper
import org.telegram.utils.recorder.round.RoundVideoSession
import kotlin.math.abs
import kotlin.math.pow

class RoundCameraControls(
    private val host: FrameLayout,
    circle: View,
    resourcesProvider: Theme.ResourcesProvider?,
    private val sessionSource: RoundRecorderHelper.RoundSessionProvider,
) {
    private var lens: RoundVideoSession.CameraCapabilities? = null
    private var settleTries = 0
    private var pinchAnchor = 0f
    private var pinchEngaged = false

    private val arc: RoundZoomArc? = if (InuConfig.ROUND_RECORDER_ZOOM_SLIDER.value) {
        RoundZoomArc(host.context, circle, resourcesProvider).also { view ->
            view.sink = { ratio -> sessionSource.get()?.setZoomRatio(ratio) }
            host.addView(view, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.FILL))
        }
    } else null

    private val settleRetry = Runnable { trySettle() }

    fun onCapabilities(capabilities: RoundVideoSession.CameraCapabilities?) {
        val old = lens
        lens = capabilities
        if (!controllable()) return
        val moved = old == null || capabilities == null
            || old.activeFacing != capabilities.activeFacing
            || old.minimumZoomRatio != capabilities.minimumZoomRatio
            || old.maximumZoomRatio != capabilities.maximumZoomRatio
        if (moved || arc?.isAttachedToLens == false) settle()
    }

    fun onState(info: RoundVideoSession.StateInfo, previous: RoundVideoSession.State?) {
        val recording = info.state == RoundVideoSession.State.RECORDING
        if (recording && previous != RoundVideoSession.State.RECORDING) {
            settle()
        } else if (!recording && previous == RoundVideoSession.State.RECORDING) {
            hide()
        }
    }

    fun onSwitchStarted() = hide()

    fun onSwitchCompleted() = settle()

    fun pinchStart(distance: Float) {
        pinchAnchor = distance
        pinchEngaged = false
    }

    fun pinchMove(distance: Float) {
        if (pinchAnchor <= 0f || distance <= 0f) return
        if (!pinchEngaged) {
            if (abs(distance - pinchAnchor) < AndroidUtilities.getPixelsInCM(PINCH_DEAD_CM, false)) return
            pinchEngaged = true
            pinchAnchor = distance
            return
        }
        val factor = (distance / pinchAnchor).pow(PINCH_GAIN)
        pinchAnchor = distance
        val view = arc
        if (view != null && view.isAttachedToLens) {
            view.scaleBy(factor)
        } else {
            val session = sessionSource.get() ?: return
            session.setZoomRatio(session.zoomRatio * factor)
        }
    }

    fun pinchEnd() {
        pinchAnchor = 0f
        pinchEngaged = false
    }

    fun release() {
        lens = null
        hide()
    }

    private fun hide() {
        host.removeCallbacks(settleRetry)
        arc?.show(false)
        arc?.release()
    }

    private fun controllable(): Boolean {
        val session = sessionSource.get() ?: return false
        return lens?.activeFacing != null && session.stateInfo.canControlCamera()
    }

    private fun settle() {
        if (arc == null) return
        host.removeCallbacks(settleRetry)
        settleTries = 0
        trySettle()
    }

    private fun trySettle() {
        val view = arc ?: return
        val session = sessionSource.get()
        val caps = lens
        if (session == null || caps == null || !controllable()) {
            view.show(false)
            if (++settleTries <= SETTLE_ATTEMPTS) host.postDelayed(settleRetry, SETTLE_RETRY_MS)
            return
        }
        view.attach(
            caps.minimumZoomRatio,
            caps.maximumZoomRatio,
            caps.activeFacing == RoundVideoSession.CameraFacing.FRONT,
            session.zoomRatio,
        )
        view.show(true)
    }

    private companion object {
        const val PINCH_DEAD_CM = 0.3f
        const val PINCH_GAIN = 2.2f
        const val SETTLE_ATTEMPTS = 10
        const val SETTLE_RETRY_MS = 140L
    }
}
