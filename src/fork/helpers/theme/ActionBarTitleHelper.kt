package desu.inugram.helpers.theme

import android.view.Gravity
import desu.inugram.InuConfig
import desu.inugram.helpers.InuUtils
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.SimpleTextView
import kotlin.math.max
import kotlin.math.min

object ActionBarTitleHelper {

    @JvmStatic
    fun shouldCenter(fragment: BaseFragment?, forceDisable: Boolean): Boolean =
        !forceDisable && InuUtils.shouldCenterTitle(fragment)

    @JvmStatic
    fun applyMarquee(view: SimpleTextView?) {
        if (view == null || !InuConfig.CHAT_TITLE_MARQUEE.value) return
        view.setScrollNonFitText(true)
        view.setEllipsizeByGradient(false, false)
    }

    @JvmStatic
    fun syncGravities(
        centered: Boolean,
        titles: Array<SimpleTextView?>?,
        subtitle: SimpleTextView?,
        additionalSubtitle: SimpleTextView?,
    ) {
        val titleGravity = if (centered) Gravity.CENTER else Gravity.LEFT or Gravity.CENTER_VERTICAL
        if (titles != null) {
            for (view in titles) {
                view?.setGravity(titleGravity)
            }
        }
        val subGravity = if (centered) Gravity.CENTER else Gravity.LEFT
        subtitle?.setGravity(subGravity)
        additionalSubtitle?.setGravity(subGravity)
    }

    @JvmStatic
    fun layoutCenteredTitle(
        view: SimpleTextView,
        textLeft: Int,
        centerRightBound: Int,
        centerX: Int,
        additionalTop: Int,
        textTop: Int,
    ) {
        val halfWidth = view.measuredWidth / 2
        val textHalfWidth = clampedTextHalfWidth(view)
        val cx = max(textLeft + textHalfWidth, min(centerRightBound - textHalfWidth, centerX + view.getCenteringDrawableBias()))
        val top = additionalTop + textTop - view.paddingTop
        view.layout(cx - halfWidth, top, cx + halfWidth, top + view.textHeight + view.paddingBottom)
    }

    @JvmStatic
    fun layoutCenteredSubtitle(
        view: SimpleTextView,
        textLeft: Int,
        centerRightBound: Int,
        centerX: Int,
        additionalTop: Int,
        textTop: Int,
    ) {
        val halfWidth = view.measuredWidth / 2
        val textHalfWidth = clampedTextHalfWidth(view)
        val cx = max(textLeft + textHalfWidth, min(centerRightBound - textHalfWidth, centerX))
        val top = additionalTop + textTop
        view.layout(cx - halfWidth, top, cx + halfWidth, top + view.textHeight)
    }

    // entiny: clamp to measured width because marquee measures into a dp(2000) layout
    private fun clampedTextHalfWidth(view: SimpleTextView): Int =
        min(view.textWidth, view.measuredWidth) / 2
}
