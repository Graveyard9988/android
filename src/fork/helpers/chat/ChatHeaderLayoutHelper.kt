package desu.inugram.helpers.chat

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import desu.inugram.InuConfig
import desu.inugram.helpers.InuUtils
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.UserObject
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.SimpleTextView
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.AnimatedTextView
import org.telegram.ui.Components.ChatAvatarContainer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object ChatHeaderLayoutHelper {

    @JvmStatic
    fun isRealChatHeader(parentFragment: ChatActivity?): Boolean =
        parentFragment != null &&
            !parentFragment.isReplyChatComment() &&
            parentFragment.dialogId != 0L &&
            parentFragment.dialogId != UserObject.REPLY_BOT

    @JvmStatic
    fun isCenteredCandidate(container: ChatAvatarContainer): Boolean =
        InuUtils.centerChatTitle() && container.inu_isRealChatHeader()

    @JvmStatic
    fun isCenteredTitle(container: ChatAvatarContainer, actionBar: ActionBar?, parentFragment: ChatActivity?): Boolean {
        val bar = resolveActionBar(container, actionBar, parentFragment)
        val pill = bar?.inu_pill
        if (pill == null || pill.glassTitleRight == 0) {
            return isCenteredCandidate(container)
        }
        return container.inu_isRealChatHeader() && pill.centered
    }

    @JvmStatic
    fun isRightAvatar(container: ChatAvatarContainer, actionBar: ActionBar?, parentFragment: ChatActivity?): Boolean =
        isCenteredTitle(container, actionBar, parentFragment) && InuUtils.chatAvatarOnRight()

    @JvmStatic
    fun isIosMenuSlotAvatar(container: ChatAvatarContainer, actionBar: ActionBar?, parentFragment: ChatActivity?): Boolean =
        isCenteredTitle(container, actionBar, parentFragment) &&
            InuUtils.chatAvatarInMenuSlot() &&
            container.hasVisibleAvatar() &&
            (parentFragment == null || parentFragment.inu_hasMenuSlotForAvatar())

    @JvmStatic
    fun isStaticAvatar(container: ChatAvatarContainer, actionBar: ActionBar?, parentFragment: ChatActivity?): Boolean =
        isCenteredTitle(container, actionBar, parentFragment) &&
            InuUtils.chatAvatarStatic() &&
            container.hasVisibleAvatar()

    @JvmStatic
    fun titleRightDrawableOutside(centered: Boolean, marquee: Boolean): Boolean =
        !centered && !marquee

    @JvmStatic
    fun shouldSwapTapAndHold(container: ChatAvatarContainer): Boolean =
        container.inu_isIosMenuSlotAvatar() && InuUtils.chatAvatarSwapTapAndHold()

    @JvmStatic
    fun pillAvatarRoom(container: ChatAvatarContainer): Int {
        if (!container.hasVisibleAvatar() || container.inu_isIosMenuSlotAvatar() || container.inu_isStaticAvatar()) {
            return 0
        }
        return dp(container.avatarSizeInDp.toFloat()) - 2 + dp(9f)
    }

    @JvmStatic
    fun staticAvatarReserve(container: ChatAvatarContainer, pill: ChatHeaderPill): Int {
        if (!container.inu_isStaticAvatar()) return 0
        return pill.staticAvatarLeft() + dp(container.avatarSizeInDp.toFloat()) - 2 + dp(6f)
    }

    @JvmStatic
    fun menuSlotAvatarReserve(container: ChatAvatarContainer): Int {
        if (!container.inu_isIosMenuSlotAvatar()) return 0
        return dp(29f) + (dp(container.avatarSizeInDp.toFloat()) - 2) / 2 + dp(6f)
    }

    @JvmStatic
    fun centeredTextWidth(container: ChatAvatarContainer): Float {
        var width = 0f
        val title = container.titleTextView
        if (title != null) {
            width = max(
                width,
                title.getExactWidthIncludeDrawables() +
                    title.paddingLeft + title.paddingRight +
                    title.getCenteringDrawableBias() * 2f,
            )
        }
        val subtitle = container.subtitleTextView
        if (subtitle != null && subtitle.visibility != View.GONE) {
            val subW = when (subtitle) {
                is SimpleTextView -> subtitle.getExactWidthIncludeDrawables() + subtitle.paddingLeft + subtitle.paddingRight
                // entiny: animateToWidth is the settled width; getCurrentWidth feeds back into the pill animator
                is AnimatedTextView -> subtitle.drawable.animateToWidth + subtitle.paddingLeft + subtitle.paddingRight
                else -> 0f
            }
            width = max(width, subW)
        }
        return width
    }

    @JvmStatic
    fun syncCenteredGravity(container: ChatAvatarContainer, centered: Boolean) {
        val gravity = if (centered) Gravity.CENTER_HORIZONTAL else Gravity.LEFT
        container.titleTextView?.setGravity(gravity)
        when (val subtitle = container.subtitleTextView) {
            is SimpleTextView -> subtitle.setGravity(gravity)
            is AnimatedTextView -> subtitle.setGravity(gravity)
        }
    }

    @JvmStatic
    fun computeAvailableWidth(
        container: ChatAvatarContainer,
        actionBar: ActionBar?,
        parentFragment: ChatActivity?,
        width: Int,
        centered: Boolean,
        glassMode: Boolean,
        rightAvatarPadding: Int,
    ): Int {
        val title = container.titleTextView
        if (title != null) {
            title.setEllipsizeByGradient(!InuConfig.CHAT_TITLE_MARQUEE.value && !centered, false)
            val baseSizePx = dp(if (glassMode) 17.5f else 18f).toFloat()
            if (abs(title.textPaint.textSize - baseSizePx) > 0.5f) {
                title.setTextSizePx(baseSizePx.toInt())
            }
        }
        syncCenteredGravity(container, centered)
        val bar = resolveActionBar(container, actionBar, parentFragment)
        val pill = bar?.inu_pill
        return when {
            centered && pill != null && pill.hasBand() -> {
                val cLeft = containerLeft(container)
                max(0, (pill.textBandRight - cLeft) - (pill.textBandLeft - cLeft) - rightAvatarPadding)
            }
            centered -> {
                val avatarW = if (container.hasVisibleAvatar()) dp(container.avatarSizeInDp.toFloat()) - 2 else 0
                val inset = if (avatarW > 0) 1 + container.leftPadding + avatarW + dp(4f) else dp(if (glassMode) 20f else 16f)
                max(0, width - 2 * inset - rightAvatarPadding)
            }
            else -> width - dp((if (container.hasVisibleAvatar()) 54 else 0) + (if (glassMode) 24 else 16).toFloat())
        }
    }

    @JvmStatic
    fun followPillEdge(container: ChatAvatarContainer, pill: ChatHeaderPill) {
        val avatar = container.avatarImageView ?: return
        val dx = if (container.hasVisibleAvatar() && pill.hasBand() && !container.inu_isIosMenuSlotAvatar() && !container.inu_isStaticAvatar()) {
            if (container.isRightAvatar()) (pill.glassTitleRight - pill.titlePillRight).toFloat()
            else (pill.glassTitleLeft - pill.titlePillLeft).toFloat()
        } else {
            0f
        }
        if (avatar.translationX != dx) {
            avatar.translationX = dx
        }
    }

    @JvmStatic
    fun layoutChildren(
        container: ChatAvatarContainer,
        actionBar: ActionBar?,
        parentFragment: ChatActivity?,
        left: Int,
        right: Int,
        centered: Boolean,
        glassMode: Boolean,
        occupyStatusBar: Boolean,
        rightAvatarPadding: Int,
        titleLargerCopy: SimpleTextView?,
        subtitleLargerCopy: SimpleTextView?,
        communityItem: View?,
        timeItem: View?,
        starBgItem: View?,
        starFgItem: View?,
    ) {
        val avatar = container.avatarImageView
        val title = container.titleTextView
        val subtitle = container.subtitleTextView
        val actionBarHeight = ActionBar.getCurrentActionBarHeight()
        val viewTop = (actionBarHeight - avatar.measuredHeight - 2) / 2 + if (occupyStatusBar) AndroidUtilities.statusBarHeight else 0
        val subtitleTop = viewTop + dp(if (glassMode) 23.66f else 24f)
        val avatarW = avatar.measuredWidth
        val avatarH = avatar.measuredHeight
        val leftPadding = container.leftPadding

        val bar = resolveActionBar(container, actionBar, parentFragment)
        val pill = bar?.inu_pill

        val textLeftBound: Int
        val textRightBound: Int

        if (centered && bar != null && pill != null && pill.hasBand()) {
            container.translationX = 0f
            avatar.translationX = 0f
            val cLeft = containerLeft(container)
            textLeftBound = pill.textBandLeft - cLeft + rightAvatarPadding
            textRightBound = max(textLeftBound, pill.textBandRight - cLeft)

            var avatarTop = 1 + viewTop
            val avatarLeft: Int
            when {
                container.inu_isIosMenuSlotAvatar() -> {
                    parentFragment?.inu_updateMenuSlotAvatar()
                    if (pill.glassBottom > pill.glassTop) {
                        avatarTop = (pill.glassTop + dp(6f) + dp(46f) / 2f - avatarH / 2f).roundToInt() - container.top
                    }
                    if (container.clipChildren) {
                        container.clipChildren = false
                    }
                    avatarLeft = (bar.width - cLeft) - dp(29f) - avatarW / 2
                }
                container.inu_isStaticAvatar() -> {
                    if (container.clipChildren) {
                        container.clipChildren = false
                    }
                    avatarLeft = pill.staticAvatarLeft() + 1 - cLeft
                }
                container.isRightAvatar() -> {
                    avatarLeft = pill.titlePillRight - cLeft - dp(9f) - avatarW
                }
                else -> {
                    avatarLeft = pill.titlePillLeft - cLeft + dp(9f)
                }
            }
            val topicInset = if (parentFragment != null && parentFragment.isTopic) dp(4f) else 0
            avatar.layout(avatarLeft + topicInset, avatarTop + topicInset, avatarLeft + avatarW - topicInset, avatarTop + avatarH - topicInset)
        } else {
            avatar.layout(1 + leftPadding, 1 + viewTop, 1 + leftPadding + avatarW, 1 + viewTop + avatarH)
            val inset = if (avatar.visibility == View.VISIBLE) 1 + leftPadding + avatarW + dp(4f) else dp(if (glassMode) 20f else 16f)
            textLeftBound = (if (centered) inset else if (container.hasVisibleAvatar()) 1 + leftPadding + avatarW + dp(8f) else dp(if (glassMode) 13f else 1f) + leftPadding) + rightAvatarPadding
            textRightBound = (right - left) - if (centered) inset else dp(if (glassMode) 20f else 16f)
        }

        val availableWidth = max(0, textRightBound - textLeftBound)
        val r = if (centered) textLeftBound + availableWidth else textLeftBound + title.measuredWidth
        val titleContentWidth = ceil(title.getExactWidthIncludeDrawables()).toInt()
        val titleDrawableBias = if (centered) min(title.getCenteringDrawableBias(), max(0, availableWidth - titleContentWidth)) else 0
        val titleL = textLeftBound + titleDrawableBias
        val titleR = min(r + titleDrawableBias, textRightBound)

        if (subtitle != null && subtitle.visibility != View.GONE) {
            title.layout(titleL, viewTop + dp(1.66f) - title.paddingTop, titleR, viewTop + title.textHeight + dp(1.66f) - title.paddingTop + title.paddingBottom)
            titleLargerCopy?.layout(titleL, viewTop + dp(1.66f), titleR, viewTop + titleLargerCopy.textHeight + dp(1.66f))
        } else {
            title.layout(titleL, viewTop + dp(11f) - title.paddingTop, titleR, viewTop + title.textHeight + dp(11f) - title.paddingTop + title.paddingBottom)
            titleLargerCopy?.layout(titleL, viewTop + dp(10f), titleR, viewTop + titleLargerCopy.textHeight + dp(10f))
        }

        val avatarLeftPos = avatar.left
        communityItem?.layout(avatarLeftPos + dp(28f), viewTop + dp(27.33f), avatarLeftPos + dp(28f) + communityItem.measuredWidth, viewTop + dp(27.33f) + communityItem.measuredHeight)
        timeItem?.layout(avatarLeftPos + dp(19.333f), viewTop - dp(8f), avatarLeftPos + dp(19.333f) + timeItem.measuredWidth, viewTop - dp(8f) + timeItem.measuredHeight)
        starBgItem?.layout(avatarLeftPos + dp(28f), viewTop + dp(24f), avatarLeftPos + dp(28f) + starBgItem.measuredWidth, viewTop + dp(24f) + starBgItem.measuredHeight)
        starFgItem?.layout(avatarLeftPos + dp(28f), viewTop + dp(24f), avatarLeftPos + dp(28f) + starFgItem.measuredWidth, viewTop + dp(24f) + starFgItem.measuredHeight)

        val subtitlePaddingBias = if (centered) centeredPaddingBias(subtitle, availableWidth) else 0
        val subL = textLeftBound + subtitlePaddingBias
        val subMeasuredW = subtitle?.measuredWidth ?: 0
        val subR = (if (centered) textLeftBound + availableWidth else textLeftBound + subMeasuredW) + subtitlePaddingBias
        if (subtitle != null) {
            val subHeight = when (subtitle) {
                is SimpleTextView -> subtitle.textHeight
                is AnimatedTextView -> subtitle.textHeight
                else -> subtitle.measuredHeight
            }
            subtitle.layout(subL, subtitleTop, subR, subtitleTop + subHeight)
        }
        subtitleLargerCopy?.layout(textLeftBound, subtitleTop, subR, subtitleTop + subtitleLargerCopy.textHeight)
    }

    private fun centeredPaddingBias(view: View?, availableWidth: Int): Int {
        if (view == null) return 0
        val bias = (view.paddingRight - view.paddingLeft) / 2
        if (bias <= 0) return 0
        val contentWidth = when (view) {
            is SimpleTextView -> ceil(view.getExactWidthIncludeDrawables()).toInt() + view.paddingLeft + view.paddingRight
            is AnimatedTextView -> ceil(view.drawable.animateToWidth).toInt() + view.paddingLeft + view.paddingRight
            else -> return 0
        }
        return min(bias, max(0, availableWidth - contentWidth))
    }

    private fun resolveActionBar(container: ChatAvatarContainer, actionBar: ActionBar?, parentFragment: ChatActivity?): ActionBar? {
        if (actionBar != null) return actionBar
        parentFragment?.actionBar?.let { return it }
        return container.parent as? ActionBar
    }

    private fun containerLeft(container: ChatAvatarContainer): Int {
        if (container.left != 0) return container.left
        return (container.layoutParams as? ViewGroup.MarginLayoutParams)?.leftMargin ?: 0
    }
}
