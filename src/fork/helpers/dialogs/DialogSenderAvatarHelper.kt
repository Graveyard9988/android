package desu.inugram.helpers.dialogs

import android.graphics.Canvas
import android.graphics.Paint
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ReplacementSpan
import android.view.View
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.ImageReceiver
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.tgnet.TLRPC
import org.telegram.ui.Components.AvatarDrawable

object DialogSenderAvatarHelper {
    private const val SIZE_DP = 16f
    private const val GAP_DP = 4f

    @JvmStatic
    fun reserve(): Int = dp(SIZE_DP + GAP_DP)

    @JvmStatic
    fun senderUser(account: Int, message: MessageObject?, chat: TLRPC.Chat?, blocked: Boolean): TLRPC.User? {
        if (blocked || !InuConfig.CHAT_LIST_SENDER_AVATAR.value || LocaleController.isRTL) return null
        if (message == null || chat == null || message.isOutOwner) return null
        if (ChatObject.isChannelAndNotMegaGroup(chat)) return null
        val fromId = message.fromChatId
        if (!DialogObject.isUserDialog(fromId)) return null
        return MessagesController.getInstance(account).getUser(fromId)
    }

    private class Space(private val width: Int) : ReplacementSpan() {
        override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?) = width
        override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) = Unit
    }

    class Holder(view: View) {
        private val image = ImageReceiver(view).apply { setRoundRadius(dp(SIZE_DP / 2)) }
        private val drawable = AvatarDrawable()
        @JvmField var active = false
        @JvmField var separate = false

        fun update(account: Int, user: TLRPC.User?, separateName: Boolean) {
            active = user != null
            separate = active && separateName
            if (user == null) return
            drawable.setInfo(account, user)
            image.setForUserOrChat(user, drawable)
        }

        fun inline(text: CharSequence): CharSequence {
            if (!active || separate) return text
            val out = SpannableStringBuilder(text)
            out.insert(0, " ")
            out.setSpan(Space(reserve()), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            return out
        }

        fun draw(canvas: Canvas, lineHeight: Int, alpha: Float) {
            if (!active || alpha <= 0f) return
            val size = dp(SIZE_DP)
            val y = (lineHeight - size) / 2
            image.setAlpha(alpha)
            image.setImageCoords(0f, y.toFloat(), size.toFloat(), size.toFloat())
            image.draw(canvas)
        }

        fun attach() = image.onAttachedToWindow()
        fun detach() = image.onDetachedFromWindow()
    }
}
