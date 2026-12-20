package desu.inugram.helpers.theme

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Region
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.ShapeDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import desu.inugram.InuConfig
import desu.inugram.helpers.dialogs.MainTabsHelper
import me.vkryl.android.AnimatorUtils
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.messenger.AndroidUtilities.lerp
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl
import org.telegram.ui.Components.glass.GlassTabView
import org.telegram.ui.MainTabsLayout
import kotlin.math.max

object M3MainTabsHelper {
    const val BAR_HEIGHT: Int = 60
    const val COMPACT_BAR_HEIGHT: Int = 48
    const val VERTICAL_PADDING = 6f
    const val INDICATOR_WIDTH = 56f
    const val INDICATOR_HEIGHT = 32f
    const val ICON_SIZE = 24f
    const val ICON_LABEL_SPACE = 4f
    const val LABEL_HEIGHT = 16f
    const val LABEL_TOP_MARGIN = VERTICAL_PADDING + INDICATOR_HEIGHT + ICON_LABEL_SPACE
    const val BADGE_SIZE = 16f
    const val BADGE_HORIZONTAL_OFFSET = 12f
    const val BADGE_VERTICAL_OFFSET = 14f
    const val BADGE_CENTER_X_OFFSET = ICON_SIZE / 2f - (BADGE_HORIZONTAL_OFFSET - BADGE_SIZE / 2f)
    const val SCRIM_RADIUS = 16
    const val DIVIDER_HEIGHT_PX = 1

    private const val INDICATOR_ALPHA = 0.2f
    private const val INDICATOR_APPEAR_SCALE_X = 0.92f
    private const val SCRIM_INSET = 4f
    private const val RIPPLE_ALPHA = 0.1f

    @JvmStatic
    val isEnabled: Boolean
        get() = MainTabsHelper.isMaterial

    @JvmStatic
    val barHeight: Int
        get() = if (MainTabsHelper.isCompact) COMPACT_BAR_HEIGHT else BAR_HEIGHT

    private val indicatorCenterY: Float
        get() = if (MainTabsHelper.isCompact) barHeight / 2f else VERTICAL_PADDING + INDICATOR_HEIGHT / 2f

    @JvmStatic
    val iconTopMargin: Float
        get() = indicatorCenterY - ICON_SIZE / 2f

    @JvmStatic
    val badgeCenterY: Float
        get() = iconTopMargin + (BADGE_VERTICAL_OFFSET - BADGE_SIZE / 2f)

    private val indicatorRect = RectF()

    class Indicator(view: View, initial: Float) {
        internal val size = SpringFloat(initial) { view.invalidate() }
        internal val opacity = SpringFloat(initial, SpringTokens.EFFECT_STIFFNESS, SpringTokens.EFFECT_DAMPING) { view.invalidate() }

        fun select(selected: Boolean, animated: Boolean) {
            val target = if (selected) 1f else 0f
            if (animated && SpringMotion.animationsAllowed()) {
                size.animateTo(target)
                opacity.animateTo(target)
            } else {
                size.snapTo(target)
                opacity.snapTo(target)
            }
        }
    }

    @JvmStatic
    fun updateIndicator(view: View, current: Indicator?, initial: Float, selected: Boolean, animated: Boolean): Indicator? {
        if (!InuConfig.SPRING_ANIMATIONS.value) {
            current?.select(selected, false)
            return null
        }
        return (current ?: Indicator(view, initial)).also { it.select(selected, animated && view.isAttachedToWindow) }
    }

    @JvmStatic
    @JvmOverloads
    fun drawIndicator(canvas: Canvas, paint: Paint, viewWidth: Float, color: Int, selectedFactor: Float, indicator: Indicator? = null) {
        val alpha = indicator?.opacity?.value?.coerceIn(0f, 1f) ?: AnimatorUtils.DECELERATE_INTERPOLATOR.getInterpolation(selectedFactor)
        if (alpha <= 0f) return
        val size = indicator?.size?.value ?: selectedFactor
        val width = dpf2(INDICATOR_WIDTH)
        val height = dpf2(INDICATOR_HEIGHT)
        val cx = viewWidth / 2f
        val cy = dpf2(indicatorCenterY)
        indicatorRect.set(cx - width / 2f, cy - height / 2f, cx + width / 2f, cy + height / 2f)
        paint.color = Theme.multAlpha(color, INDICATOR_ALPHA * alpha)
        canvas.save()
        canvas.scale(lerp(INDICATOR_APPEAR_SCALE_X, 1f, size), 1f, cx, cy)
        canvas.drawRoundRect(indicatorRect, height / 2f, height / 2f, paint)
        canvas.restore()
    }

    @JvmStatic
    fun applyTab(tab: GlassTabView, colorSelected: Int) {
        val iconSize = ICON_SIZE.toInt()
        val compact = tab.textView.visibility == View.GONE
        val iconTop = iconTopMargin
        val lp = if (compact) {
            LayoutHelper.createFrame(iconSize, iconSize, Gravity.CENTER)
        } else {
            LayoutHelper.createFrame(iconSize, iconSize.toFloat(), Gravity.CENTER_HORIZONTAL or Gravity.TOP, 0f, iconTop, 0f, 0f)
        }
        val avatar = tab.backupImageView
        if (avatar != null) {
            avatar.setRoundRadius(dp(iconSize / 2f))
            avatar.layoutParams = lp
        } else {
            tab.imageView.layoutParams = lp
        }
        tab.textView.layoutParams = LayoutHelper.createFrame(
            LayoutHelper.MATCH_PARENT,
            LABEL_HEIGHT,
            Gravity.CENTER_HORIZONTAL or Gravity.TOP,
            0f,
            LABEL_TOP_MARGIN,
            0f,
            0f,
        )
        applyTabRipple(tab, colorSelected)
    }

    @JvmStatic
    fun fillEqualWidths(layout: MainTabsLayout, widths: FloatArray, maxTotalWidth: Int, visibleChildCount: Int) {
        val count = max(1, visibleChildCount)
        val equalWidth = maxTotalWidth / count
        var remainder = maxTotalWidth - equalWidth * visibleChildCount
        for (a in 0 until layout.childCount) {
            if (!layout.isViewVisible(layout.getChildAt(a))) {
                widths[a] = 0f
                continue
            }
            widths[a] = (equalWidth + if (remainder-- > 0) 1 else 0).toFloat()
        }
    }

    @JvmStatic
    fun applyTabsLayout(tabsView: MainTabsLayout) {
        if (!isEnabled) return
        tabsView.inu_materialTabs = true
        tabsView.setMaxWidth(0)
        tabsView.setPadding(0, 0, 0, 0)
    }

    @JvmStatic
    fun applyTabsBar(bar: LinearLayout) {
        if (!isEnabled) return
        bar.setPadding(0, 0, 0, 0)
    }

    @JvmStatic
    fun tabsLayoutParams(default: LinearLayout.LayoutParams): LinearLayout.LayoutParams =
        if (isEnabled) LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f) else default

    private class IndicatorMaskDrawable : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()

        override fun draw(canvas: Canvas) {
            val width = dpf2(INDICATOR_WIDTH)
            val height = dpf2(INDICATOR_HEIGHT)
            val cx = bounds.centerX().toFloat()
            val cy = bounds.top + dpf2(indicatorCenterY)
            rect.set(cx - width / 2f, cy - height / 2f, cx + width / 2f, cy + height / 2f)
            canvas.drawRoundRect(rect, height / 2f, height / 2f, paint)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    @JvmStatic
    fun applyTabRipple(tab: View, color: Int) {
        if (!isEnabled) return
        tab.foreground = RippleDrawable(rippleColor(color), null, IndicatorMaskDrawable())
    }

    @JvmStatic
    fun updateTabRipple(tab: View, color: Int) {
        (tab.foreground as? RippleDrawable)?.setColor(rippleColor(color))
    }

    private fun rippleColor(color: Int): ColorStateList =
        ColorStateList.valueOf(Theme.multAlpha(color, RIPPLE_ALPHA))

    private class TopDividerDrawable : Drawable() {
        private var dividerAlpha = 255

        override fun draw(canvas: Canvas) {
            if (dividerAlpha == 0 || BlurredBackgroundProviderImpl.checkBlurEnabled(null)) return
            val top = bounds.top.toFloat()
            val paint = Theme.dividerPaint
            val paintAlpha = paint.alpha
            paint.alpha = paintAlpha * dividerAlpha / 255
            canvas.drawRect(bounds.left.toFloat(), top, bounds.right.toFloat(), top + DIVIDER_HEIGHT_PX, paint)
            paint.alpha = paintAlpha
        }

        override fun setAlpha(alpha: Int) {
            if (dividerAlpha == alpha) return
            dividerAlpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {}

        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    @JvmStatic
    fun applyTabsWrapper(wrapper: FrameLayout) {
        if (!isEnabled) return
        wrapper.background = TopDividerDrawable()
    }

    @JvmStatic
    fun setTabsDividerAlpha(wrapper: FrameLayout, alpha: Float) {
        (wrapper.background as? TopDividerDrawable)?.alpha = (alpha * 255).toInt()
    }

    @JvmStatic
    fun applyTabsBackground(background: BlurredBackgroundDrawable) {
        if (!isEnabled) return
        background.setRadius(0f)
        background.setPadding(0)
    }

    // a page may draw the tabs' background over its own span, as one surface with its bars
    @JvmStatic
    fun wrapTabsBackground(background: Drawable, getOwnSpan: (RectF) -> Boolean): Drawable {
        if (!isEnabled) return background
        return object : DrawableWrapper(background) {
            private val span = RectF()

            override fun draw(canvas: Canvas) {
                if (!getOwnSpan(span)) {
                    super.draw(canvas)
                    return
                }
                canvas.save()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    canvas.clipOutRect(span.left, -Float.MAX_VALUE / 2, span.right, Float.MAX_VALUE / 2)
                } else {
                    @Suppress("DEPRECATION")
                    canvas.clipRect(span.left, -Float.MAX_VALUE / 2, span.right, Float.MAX_VALUE / 2, Region.Op.DIFFERENCE)
                }
                super.draw(canvas)
                canvas.restore()
            }
        }
    }

    @JvmStatic
    fun applyTabsInsets(wrapper: FrameLayout, tabsView: MainTabsLayout, left: Int, right: Int, bottom: Int): Boolean {
        if (!isEnabled) return false
        wrapper.setPadding(left, DIVIDER_HEIGHT_PX, right, 0)
        tabsView.setPadding(0, 0, 0, bottom)
        val lp = tabsView.layoutParams
        val height = dp(barHeight.toFloat()) + bottom
        if (lp.height != height) {
            lp.height = height
            tabsView.layoutParams = lp
        }
        return true
    }

    @JvmStatic
    fun sizeScrimBackground(background: ShapeDrawable, anchor: View) {
        if (!isEnabled) return
        if (MainTabsHelper.isCompact) {
            background.intrinsicWidth = dp(INDICATOR_WIDTH)
            background.intrinsicHeight = dp(INDICATOR_HEIGHT)
            return
        }
        val inset = dp(SCRIM_INSET) * 2
        background.intrinsicWidth = anchor.width - inset
        background.intrinsicHeight = anchor.height - inset
    }
}
