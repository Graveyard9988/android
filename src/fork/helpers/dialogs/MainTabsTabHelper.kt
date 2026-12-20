package desu.inugram.helpers.dialogs

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import desu.inugram.helpers.theme.M3MainTabsHelper
import desu.inugram.helpers.theme.MainTabsV2Helper
import me.vkryl.android.AnimatorUtils
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.messenger.SharedConfig
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.glass.GlassTabView
import kotlin.math.max

object MainTabsTabHelper {
    class Glint internal constructor(view: View) {
        private val drawable = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x80FFFFFF.toInt(), 0x18FFFFFF, Color.TRANSPARENT),
        ).apply {
            cornerRadius = dp(32f).toFloat()
            alpha = 0
        }

        private val animator = ValueAnimator.ofInt(140, 0).apply {
            duration = 140
            interpolator = AnimatorUtils.DECELERATE_INTERPOLATOR
            addUpdateListener { animation ->
                drawable.alpha = animation.animatedValue as Int
                view.invalidate()
            }
        }

        fun start() {
            animator.cancel()
            animator.start()
        }

        fun cancel() {
            animator.cancel()
            drawable.alpha = 0
        }

        fun draw(canvas: Canvas, viewWidth: Float, height: Int) {
            if (drawable.alpha <= 0) return
            val inset = dp(2f)
            drawable.setBounds(inset, inset, viewWidth.toInt() - inset, height - inset)
            drawable.draw(canvas)
        }
    }

    @JvmStatic
    fun flashGlint(tab: GlassTabView) {
        if (!SharedConfig.animationsEnabled() || (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled())) {
            return
        }
        val glint = tab.inu_glint ?: Glint(tab).also { tab.inu_glint = it }
        glint.start()
    }

    @JvmStatic
    fun setCompact(tab: GlassTabView, compact: Boolean, materialTabs: Boolean, v2: Boolean, colorSelected: Int) {
        val targetVisibility = if (compact) View.GONE else View.VISIBLE
        if (tab.textView.visibility == targetVisibility) return
        tab.textView.visibility = targetVisibility
        tab.contentDescription = if (compact) tab.textView.text else null

        if (v2) {
            MainTabsV2Helper.applyTab(tab)
            tab.requestLayout()
            tab.invalidate()
            return
        }
        if (materialTabs) {
            M3MainTabsHelper.applyTab(tab, colorSelected)
            tab.requestLayout()
            tab.invalidate()
            return
        }

        val avatar = tab.backupImageView
        if (avatar != null) {
            avatar.layoutParams = if (compact) {
                LayoutHelper.createFrame(22, 22, Gravity.CENTER)
            } else {
                LayoutHelper.createFrame(22, 22f, Gravity.CENTER_HORIZONTAL or Gravity.TOP, 0f, 5f, 0f, 0f)
            }
        } else {
            tab.imageView.layoutParams = if (compact) {
                LayoutHelper.createFrame(24, 24, Gravity.CENTER)
            } else {
                LayoutHelper.createFrame(24, 24f, Gravity.CENTER_HORIZONTAL or Gravity.TOP, 0f, 4f, 0f, 0f)
            }
        }
        tab.requestLayout()
        tab.invalidate()
    }

    private val badgeCenter = FloatArray(2)

    @JvmStatic
    fun computeBadgeCenter(
        tab: GlassTabView,
        viewWidth: Float,
        height: Float,
        selectedFactor: Float,
        badgeWidth: Float,
        gap: Float,
        materialTabs: Boolean,
        v2: Boolean,
    ): FloatArray {
        var cx: Float
        var cy: Float
        if (v2) {
            val labelWidth = MainTabsV2Helper.labelWidth(tab)
            cx = MainTabsV2Helper.badgeCenterX(viewWidth, selectedFactor, labelWidth)
            cy = MainTabsV2Helper.badgeCenterY(height)
            if (tab.textView.visibility == View.VISIBLE && tab.textView.alpha > 0f) {
                val overflow = cx + badgeWidth / 2f + gap + dpf2(3f) - tab.textView.x
                cx -= max(0f, overflow) * tab.textView.alpha
                cy -= dpf2(3f) * tab.textView.alpha
            }
        } else {
            cx = viewWidth / 2f + dpf2(if (materialTabs) M3MainTabsHelper.BADGE_CENTER_X_OFFSET else 11f)
            cy = dpf2(if (materialTabs) M3MainTabsHelper.badgeCenterY else 10f)
        }
        badgeCenter[0] = cx
        badgeCenter[1] = cy
        return badgeCenter
    }
}
