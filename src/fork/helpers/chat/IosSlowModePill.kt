package desu.inugram.helpers.chat

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.ui.ActionBar.SimpleTextView
import kotlin.math.roundToInt

class IosSlowModePill {
    private var shader: LinearGradient? = null
    private var shaderLeft = 0f
    private var shaderRight = 0f
    private var savedTextColor = 0

    private fun isIosPill(): Boolean =
        IosInputHelper.isAppearance() || IosInputHelper.isButtonPlacement()

    fun pillWidth(isPremiumMode: Boolean, textView: SimpleTextView?): Int {
        if (isPremiumMode) return dp(65f)
        val textWidth = textView?.textWidth ?: 0
        if (textWidth <= 0) return dp(50f)
        return (textWidth * 0.8f + dp(22f)).roundToInt()
    }

    fun onDraw(
        canvas: Canvas,
        view: View,
        textView: SimpleTextView?,
        isPremiumMode: Boolean,
        bgRect: RectF,
        gradientPaint: Paint,
        closeDrawable: Drawable,
    ): Boolean {
        if (!isIosPill()) return false
        canvas.save()
        val heightRect = dp(26f)
        canvas.translate(dp(5f).toFloat(), (view.measuredHeight - heightRect) / 2f)
        val contentRight = (view.measuredWidth - view.paddingEnd).toFloat()
        bgRect.set(contentRight - pillWidth(isPremiumMode, textView), 0f, contentRight, heightRect.toFloat())
        if (shader == null || gradientPaint.shader !== shader || shaderLeft != bgRect.left || shaderRight != bgRect.right) {
            shaderLeft = bgRect.left
            shaderRight = bgRect.right
            shader = LinearGradient(
                bgRect.left,
                0f,
                bgRect.right,
                0f,
                GRADIENT_COLORS,
                GRADIENT_STOPS,
                Shader.TileMode.CLAMP,
            )
            gradientPaint.shader = shader
        }
        canvas.drawRoundRect(bgRect, heightRect / 2f, heightRect / 2f, gradientPaint)
        if (isPremiumMode) {
            canvas.translate(contentRight - dp(6f) - closeDrawable.intrinsicWidth, dp(5f).toFloat())
            closeDrawable.draw(canvas)
        }
        canvas.restore()
        return true
    }

    fun prepareDrawChild(
        canvas: Canvas,
        view: View,
        simpleTextView: SimpleTextView,
        isPremiumMode: Boolean,
    ): Boolean {
        if (!isIosPill()) return false
        canvas.save()
        canvas.scale(0.8f, 0.8f)
        if (isPremiumMode) {
            canvas.translate(-dp(12f).toFloat(), dp(6f).toFloat())
        } else {
            val contentRight = (view.measuredWidth - view.paddingEnd).toFloat()
            val width = pillWidth(false, simpleTextView).toFloat()
            val pillCenter = dp(5f) + (contentRight * 2f - width) / 2f
            val textCenter = contentRight - simpleTextView.textWidth / 2f
            val dx = (pillCenter / 0.8f) - textCenter
            canvas.translate(dx, dp(6f).toFloat())
        }
        savedTextColor = simpleTextView.textPaint.color
        simpleTextView.textPaint.color = Color.WHITE
        return true
    }

    fun finishDrawChild(canvas: Canvas, simpleTextView: SimpleTextView) {
        simpleTextView.textPaint.color = savedTextColor
        canvas.restore()
    }

    private companion object {
        val GRADIENT_COLORS = intArrayOf(0xff7593ff.toInt(), 0xffa472ff.toInt())
        val GRADIENT_STOPS = floatArrayOf(0f, 1f)
    }
}
