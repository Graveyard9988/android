package desu.inugram.helpers.chat

import android.view.View
import android.view.ViewGroup
import desu.inugram.helpers.InuUtils
import me.vkryl.android.animator.FactorAnimator
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.Components.ChatAvatarContainer
import org.telegram.ui.Components.CubicBezierInterpolator
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

class ChatHeaderPill(private val bar: ActionBar) : FactorAnimator.Target {

    @JvmField var glassTitleLeft = 0
    @JvmField var glassTitleRight = 0
    @JvmField var glassTop = 0
    @JvmField var glassBottom = 0
    @JvmField var titlePillLeft = 0
    @JvmField var titlePillRight = 0
    @JvmField var textBandLeft = 0
    @JvmField var textBandRight = 0
    @JvmField var centered = false

    private var prevCentered = false
    private val widthAnimator = FactorAnimator(0, this, CubicBezierInterpolator.EASE_OUT_QUINT, 320L)

    override fun onFactorChanged(id: Int, factor: Float, fraction: Float, callee: FactorAnimator?) {
        bar.invalidate()
    }

    fun hasBand(): Boolean = titlePillRight > titlePillLeft

    fun staticAvatarLeft(): Int {
        val hasBack = bar.backButtonImageView != null && bar.backButtonImageView.visibility == View.VISIBLE
        return (if (hasBack) dp(46f) + dp(6f) + bar.inu_backPillExtra() else 0) + dp(6f) + dp(3f)
    }

    fun needsUpdate(container: ChatAvatarContainer?, stockAnimatorsRunning: Boolean): Boolean =
        glassTitleRight == 0 ||
            centered != computeCentered(container) ||
            widthAnimator.isAnimating() ||
            stockAnimatorsRunning ||
            bar.inu_backBadge?.isMoving() == true

    fun update(
        width: Int,
        height: Int,
        extraHeight: Int,
        menuWidthWithPadding: Int,
        hasAvatarFactor: Float,
        container: ChatAvatarContainer?,
    ) {
        // entiny: latch before consumers read it so ActionBar and ChatAvatarContainer agree on one pass
        centered = computeCentered(container)
        val p = dp(6f)
        val s = dp(46f)
        val hasBack = bar.backButtonImageView != null && bar.backButtonImageView.visibility == View.VISIBLE
        val backExtra = bar.inu_backPillExtra()

        val t = height - extraHeight - (ActionBar.getCurrentActionBarHeight() + s) / 2 - p
        val b = t + s + p * 2

        val rightOffset = max(menuWidthWithPadding, container?.let { ChatHeaderLayoutHelper.menuSlotAvatarReserve(it) } ?: 0)
        val baseLeft = if (hasBack) s + p + backExtra else 0
        val leftLimit = max(baseLeft, container?.let { ChatHeaderLayoutHelper.staticAvatarReserve(it, this) } ?: 0)

        val prevPillLeft = titlePillLeft
        val prevPillRight = titlePillRight
        val prevBandLeft = textBandLeft
        val prevBandRight = textBandRight

        val leftDefault: Int
        val rightDefault: Int

        if (centered && container != null) {
            if (container.translationX != 0f) {
                container.translationX = 0f
            }
            val compactPill = InuUtils.compactChatPill()
            val symmetricInset = max(baseLeft, rightOffset)
            val roomLeft = if (compactPill) symmetricInset else leftLimit
            val roomRight = if (compactPill) {
                max(roomLeft + dp(PILL_MIN_WIDTH_DP), width - symmetricInset)
            } else {
                max(roomLeft, width - rightOffset)
            }
            val centerX = (roomLeft + roomRight) / 2
            val textInsetLeft = pillTextInset(container, right = false)
            val textInsetRight = pillTextInset(container, right = true)
            val textWidth = ChatHeaderLayoutHelper.centeredTextWidth(container)

            var target = if (compactPill) {
                ceil(textWidth).toInt() + dp(PILL_TEXT_SLACK_DP) + textInsetLeft + textInsetRight
            } else {
                roomRight - roomLeft
            }
            target = max(target, dp(PILL_MIN_WIDTH_DP))
            target = min(target, roomRight - max(roomLeft, leftLimit))

            if (widthAnimator.getFactor() <= 0f) {
                widthAnimator.forceFactor(target.toFloat())
            } else if (widthAnimator.getToFactor() != target.toFloat()) {
                widthAnimator.animateTo(target.toFloat())
            }
            val drawn = max(0, widthAnimator.getFactor().toInt())
            val pillLeftLimit = max(roomLeft, leftLimit)

            titlePillLeft = placePill(centerX, target, pillLeftLimit, roomRight)
            titlePillRight = titlePillLeft + target
            leftDefault = placePill(centerX, drawn, pillLeftLimit, roomRight)
            rightDefault = leftDefault + drawn

            textBandLeft = titlePillLeft + textInsetLeft
            textBandRight = titlePillRight - textInsetRight
            val half = min(width / 2 - textBandLeft, textBandRight - width / 2)
            if (!compactPill && half * 2 >= ceil(textWidth).toInt()) {
                textBandLeft = width / 2 - half
                textBandRight = width / 2 + half
            }
        } else {
            val noAvatar = if (container == null) 0f else 1f - hasAvatarFactor
            val stockRightOffset = AndroidUtilities.lerp(menuWidthWithPadding, max(menuWidthWithPadding, p + s), noAvatar)
            val stockLeft = AndroidUtilities.lerp(if (hasBack) s + p + backExtra else 0, s + p + (if (hasBack) backExtra else 0), noAvatar)
            leftDefault = stockLeft
            rightDefault = width - stockRightOffset
            val lp = container?.layoutParams as? ViewGroup.MarginLayoutParams
            if (container != null && lp != null) {
                val tx = (leftDefault - lp.leftMargin - container.leftPadding + p + dp(3f)).toFloat()
                container.translationX = tx
                container.pivotX = container.measuredWidth / 2f - tx
            }
            titlePillLeft = leftDefault
            titlePillRight = rightDefault
            textBandLeft = leftDefault
            textBandRight = rightDefault
            widthAnimator.forceFactor(0f)
        }

        glassTitleLeft = leftDefault
        glassTitleRight = rightDefault
        glassTop = t
        glassBottom = b
        if (container != null && centered) {
            ChatHeaderLayoutHelper.followPillEdge(container, this)
        }

        val centeredChanged = centered != prevCentered
        prevCentered = centered
        if (centeredChanged || (centered && (titlePillLeft != prevPillLeft || titlePillRight != prevPillRight || textBandLeft != prevBandLeft || textBandRight != prevBandRight))) {
            requestContainerLayout(container)
        }
    }

    private fun computeCentered(container: ChatAvatarContainer?): Boolean =
        container != null &&
            container.inu_isCenteredCandidate() &&
            (container.visibility == View.VISIBLE || (!bar.isSearchFieldVisible() && !bar.isActionModeShowed()))

    private fun pillTextInset(container: ChatAvatarContainer, right: Boolean): Int {
        val room = ChatHeaderLayoutHelper.pillAvatarRoom(container)
        if (room == 0 || container.isRightAvatar() != right) {
            return dp(PILL_TEXT_PADDING_DP)
        }
        return room + dp(if (InuUtils.compactChatPill()) COMPACT_AVATAR_TEXT_PADDING_DP else PILL_TEXT_PADDING_DP)
    }

    private fun placePill(centerX: Int, pillWidth: Int, leftLimit: Int, rightLimit: Int): Int {
        var left = centerX - pillWidth / 2
        if (left + pillWidth > rightLimit) {
            left = rightLimit - pillWidth
        }
        if (left < leftLimit) {
            left = leftLimit
        }
        return left
    }

    private fun requestContainerLayout(container: ChatAvatarContainer?) {
        if (container == null || container.isLayoutRequested || bar.isLayoutRequested) return
        if (bar.isInLayout || container.isInLayout) {
            AndroidUtilities.runOnUIThread { container.requestLayout() }
        } else {
            container.requestLayout()
        }
    }

    private companion object {
        const val PILL_TEXT_PADDING_DP = 22f
        const val COMPACT_AVATAR_TEXT_PADDING_DP = 8f
        const val PILL_MIN_WIDTH_DP = 120f
        // entiny: absorbs Paint#measureText vs StaticLayout#getLineWidth gap so subtitles do not false-fade
        const val PILL_TEXT_SLACK_DP = 4f
    }
}
