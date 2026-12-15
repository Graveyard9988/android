package desu.inugram.helpers.theme

import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce

internal class SpringFloat(
    initialValue: Float,
    private val stiffness: Float = SpringTokens.DEFAULT_STIFFNESS,
    private val dampingRatio: Float = SpringTokens.DEFAULT_DAMPING,
    private val minimumVisibleChange: Float = 0.002f,
    private val onUpdate: (Float) -> Unit,
) {
    private val holder = FloatValueHolder(initialValue)
    private var animation: SpringAnimation? = null
    private var target = initialValue
    val value: Float get() = holder.value

    fun animateTo(value: Float) {
        if (target == value) return
        target = value
        val motion = animation ?: SpringAnimation(holder).apply {
            setMinimumVisibleChange(this@SpringFloat.minimumVisibleChange)
            setSpring(SpringForce(value).setStiffness(stiffness).setDampingRatio(dampingRatio))
            addUpdateListener { _, position, _ -> onUpdate(position) }
        }.also { animation = it }
        motion.animateToFinalPosition(value)
    }

    fun snapTo(value: Float) {
        cancel()
        target = value
        if (holder.value == value) return
        holder.value = value
        onUpdate(value)
    }

    fun cancel() {
        if (animation?.isRunning != true) return
        animation?.cancel()
        // entiny: AndroidX 1.0 keeps a pending retarget across cancellation.
        animation = null
        target = holder.value
    }
}

internal object SpringTokens {
    const val FAST_DAMPING = 0.6f
    const val FAST_STIFFNESS = 800f
    const val DEFAULT_DAMPING = 0.8f
    const val DEFAULT_STIFFNESS = 380f
    const val STANDARD_DAMPING = 0.9f
    const val STANDARD_STIFFNESS = 700f
    const val EFFECT_DAMPING = 1f
    const val EFFECT_STIFFNESS = 1600f
}
