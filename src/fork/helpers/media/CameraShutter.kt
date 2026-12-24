package desu.inugram.helpers.media

import android.hardware.Camera
import desu.inugram.InuConfig
import java.util.WeakHashMap

@Suppress("DEPRECATION")
object CameraShutter {
    private val muted = WeakHashMap<Camera, Boolean>()

    @JvmStatic
    @Synchronized
    fun apply(camera: Camera) {
        val mute = InuConfig.MUTE_CAMERA_SHUTTER.value
        if (!mute && camera !in muted) return
        try {
            if (camera.enableShutterSound(!mute)) {
                if (mute) muted[camera] = true else muted.remove(camera)
            }
        } catch (_: RuntimeException) {
            if (mute) muted[camera] = true
        }
    }
}
