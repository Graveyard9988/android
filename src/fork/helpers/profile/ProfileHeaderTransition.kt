package desu.inugram.helpers.profile

import android.graphics.RectF
import android.view.View
import desu.inugram.helpers.theme.NonIslandHelper
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.SimpleTextView
import org.telegram.ui.Components.AnimatedTextView
import org.telegram.ui.Components.ChatAvatarContainer
import org.telegram.ui.Components.chat.ViewPositionWatcher
import kotlin.math.max
import kotlin.math.roundToInt

class ProfileHeaderTransition {

    private var prevTitleX = Float.NaN
    private var prevSubtitleX = Float.NaN
    private var rightAvatar = false

    @JvmField var startTitleWidth = 0
    @JvmField var startStatusWidth = 0

    fun reset() {
        prevTitleX = Float.NaN
        prevSubtitleX = Float.NaN
        startTitleWidth = 0
        startStatusWidth = 0
        rightAvatar = false
    }

    fun capture(header: ChatAvatarContainer?, root: View?, rectTmp: RectF): Float {
        if (header == null || root == null || !header.isLaidOut || header.visibility != View.VISIBLE) {
            return Float.NaN
        }
        val centered = header.inu_isCenteredCandidate()
        startTitleWidth = 0
        startStatusWidth = 0
        rightAvatar = centered && header.hasVisibleAvatar() && (header.inu_isIosMenuSlotAvatar() || header.isRightAvatar())

        val title = header.titleTextView
        if (title != null && ViewPositionWatcher.computeRectInParent(title, root, rectTmp)) {
            // entiny: match left-aligned titles by view edge so leading badges align across the transition
            prevTitleX = rectTmp.left + if (centered) title.textStartX - title.x else 0f
            if (centered) {
                startTitleWidth = (rectTmp.right - prevTitleX).roundToInt()
            }
        }
        val subtitle = if (centered) header.subtitleTextView else null
        if (subtitle != null && subtitle.visibility == View.VISIBLE && ViewPositionWatcher.computeRectInParent(subtitle, root, rectTmp)) {
            when (subtitle) {
                is SimpleTextView -> prevSubtitleX = rectTmp.left + subtitle.textStartX - subtitle.x
                is AnimatedTextView -> {
                    val textWidth = subtitle.drawable.currentWidth
                    prevSubtitleX = rectTmp.centerX() + (subtitle.paddingLeft - subtitle.paddingRight - textWidth) / 2f
                }
            }
            if (!prevSubtitleX.isNaN()) {
                startStatusWidth = (rectTmp.right - prevSubtitleX).roundToInt()
            }
        }
        return if (header.hasVisibleAvatar() && ViewPositionWatcher.computeRectInParent(header.avatarImageView, root, rectTmp)) {
            rectTmp.left
        } else {
            Float.NaN
        }
    }

    fun startTitleX(prevAvatarTranslation: Float): Float {
        if (!prevTitleX.isNaN()) {
            return prevTitleX - dp(109f)
        }
        return prevAvatarTranslation - dp(109f) + dp(if (NonIslandHelper.chatElements()) 54f else 48f)
    }

    fun startSubtitleX(prevAvatarTranslation: Float, photoOffset: Float): Float {
        if (!prevSubtitleX.isNaN()) {
            return prevSubtitleX - dp(109f)
        }
        return startTitleX(prevAvatarTranslation) + photoOffset
    }

    fun isFromPill(openAnimationInProgress: Boolean, playProfileAnimation: Int): Boolean =
        openAnimationInProgress && playProfileAnimation == 1 && startTitleWidth > 0

    fun avatarTravel(progress: Float, playProfileAnimation: Int): Float {
        if (!rightAvatar || playProfileAnimation != 1 || startTitleWidth <= 0) return progress
        return progress * progress * (3f - 2f * progress)
    }

    fun titleClearanceShift(progress: Float, playProfileAnimation: Int, avatarBottom: Float, nameY: Float): Float {
        if (!rightAvatar || playProfileAnimation != 1 || startTitleWidth <= 0) return 0f
        val t = Utilities.clamp01(progress / 0.28f)
        return max(0f, avatarBottom + dp(2f) - nameY) * t * t * (3f - 2f * t)
    }
}
