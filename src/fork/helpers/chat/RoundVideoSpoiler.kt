package desu.inugram.helpers.chat

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import desu.inugram.InuConfig
import org.telegram.messenger.ChatObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.InstantCameraViewBase
import org.telegram.ui.Components.LayoutHelper

class RoundVideoSpoiler(private val bar: LinearLayout, delegate: InstantCameraViewBase.Delegate) {
    private val chat = delegate as? ChatActivity
    private var button: ImageView? = null
    var selected = false
        private set

    fun reset() {
        val allowed = InuConfig.VIDEO_MESSAGES_SPOILER.value && chat != null && !chat.isSecretChat &&
            !chat.isForumInViewAsMessagesMode && ChatObject.canSendVideo(chat.currentChat)
        selected = false
        button?.visibility = if (allowed) View.VISIBLE else View.GONE
        if (!allowed) return
        if (button == null) {
            button = ImageView(bar.context).apply {
                scaleType = ImageView.ScaleType.CENTER
                setOnClickListener {
                    if (chat?.chatActivityEnterView?.isVoiceOnce == true) {
                        Toast.makeText(context, LocaleController.getString(R.string.VideoSetOnceHintEnabled), Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    select(!this@RoundVideoSpoiler.selected)
                    if (this@RoundVideoSpoiler.selected) Toast.makeText(context, LocaleController.getString(R.string.InuVideoMessagesSpoilerHint), Toast.LENGTH_LONG).show()
                }
                bar.addView(this, LayoutHelper.createLinear(44, 44))
            }
        }
        select(false)
    }

    private fun select(on: Boolean) {
        selected = on
        button?.apply {
            isSelected = on
            setImageResource(if (on) R.drawable.msg_spoiler_off else R.drawable.msg_spoiler)
            setColorFilter(if (on) Color.BLACK else Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (on) Color.WHITE else 0x66000000)
            }
            contentDescription = LocaleController.getString(if (on) R.string.DisablePhotoSpoiler else R.string.EnablePhotoSpoiler)
        }
    }
}
