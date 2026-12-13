package desu.inugram.helpers.theme

import android.animation.ValueAnimator
import android.os.Build
import android.view.animation.Interpolator
import desu.inugram.InuConfig
import org.telegram.messenger.SharedConfig
import kotlin.math.exp

object SpringMotion {
    private const val FREQUENCY = 7.0
    private const val INITIAL_SLOPE = 4.0
    private val end = displacement(1.0)

    private fun displacement(time: Double): Double =
        (1.0 + (FREQUENCY - INITIAL_SLOPE) * time) * exp(-FREQUENCY * time)

    @JvmField
    val CURVE = Interpolator { progress ->
        ((1.0 - displacement(progress.toDouble())) / (1.0 - end)).toFloat()
    }

    @JvmStatic
    fun enabled(): Boolean =
        InuConfig.SPRING_ANIMATIONS.value && SharedConfig.animationsEnabled() &&
            (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())

    @JvmStatic
    fun select(fallback: Interpolator): Interpolator = if (enabled()) CURVE else fallback
}
