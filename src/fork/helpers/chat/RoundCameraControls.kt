package desu.inugram.helpers.chat

import org.telegram.messenger.AndroidUtilities
import kotlin.math.abs
import kotlin.math.pow

class RoundCameraControls(
    private val sessionSource: RoundRecorderHelper.RoundSessionProvider,
) {
    private var pinchAnchor = 0f
    private var pinchEngaged = false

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
        val session = sessionSource.get() ?: return
        session.setZoomRatio(session.zoomRatio * factor)
    }

    fun pinchEnd() {
        pinchAnchor = 0f
        pinchEngaged = false
    }

    private companion object {
        const val PINCH_DEAD_CM = 0.3f
        const val PINCH_GAIN = 2.2f
    }
}
