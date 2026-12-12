package desu.inugram.helpers.theme

import android.animation.ValueAnimator
import android.os.Build
import android.view.animation.Interpolator
import desu.inugram.InuConfig
import org.telegram.messenger.SharedConfig
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

object SpringMotion {
    private const val DECAY = 6.0
    private const val FREQUENCY = 2.0 * PI
    private val peak = response(0.5)
    private val end = response(1.0)

    private fun response(time: Double): Double {
        val phase = FREQUENCY * time
        return 1.0 - exp(-DECAY * time) * (cos(phase) + DECAY / FREQUENCY * sin(phase))
    }

    @JvmField
    val CURVE = Interpolator { progress ->
        (response(progress.coerceIn(0f, 1f) * 0.5) / peak).toFloat()
    }

    @JvmField
    val SPATIAL = Interpolator { progress ->
        (response(progress.coerceIn(0f, 1f).toDouble()) / end).toFloat()
    }

    @JvmStatic
    fun animationsAllowed(): Boolean =
        SharedConfig.animationsEnabled() &&
            (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())

    @JvmStatic
    fun enabled(): Boolean = InuConfig.SPRING_ANIMATIONS.value && animationsAllowed()

    @JvmStatic
    fun menuEnabled(): Boolean = !InuConfig.REDUCE_MENU_MOTION.value && enabled()

    @JvmStatic
    fun selectMenu(fallback: Interpolator): Interpolator = if (menuEnabled()) CURVE else fallback

    @JvmStatic
    fun select(fallback: Interpolator): Interpolator = if (enabled()) CURVE else fallback
}
