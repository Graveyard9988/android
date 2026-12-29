package desu.inugram.helpers.media

import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.DownloadController
import org.telegram.messenger.ImageLoader
import org.telegram.messenger.ImageLocation
import org.telegram.messenger.ImageReceiver
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.messenger.Utilities
import org.telegram.tgnet.TLRPC
import java.util.WeakHashMap

object UltraLite {
    @JvmStatic fun enabled() = InuConfig.ULTRA_LITE.value

    private fun prefs(account: Int) = MessagesController.getMainSettings(account)
    private fun key(account: Int, name: String) = "ultra_lite_${name}_${UserConfig.getInstance(account).clientUserId}"
    private fun ids(account: Int, name: String) = prefs(account).getStringSet(key(account, name), emptySet()).orEmpty()

    fun chats(account: Int) = ids(account, "essential").mapNotNull { it.toLongOrNull() }.sorted()

    fun select(account: Int, dialog: Long, add: Boolean) {
        val old = ids(account, "essential")
        val id = dialog.toString()
        prefs(account).edit().putStringSet(key(account, "essential"), if (add) old + id else old - id).apply()
        if (add) resume(account)
    }

    @JvmStatic fun mute(account: Int, dialog: Long) = enabled() && dialog != 0L && dialog != 777000L &&
        dialog != UserObject.OAUTH && dialog != UserObject.VERIFY && dialog.toString() !in ids(account, "essential")

    @JvmStatic fun muteMessage(message: MessageObject): Boolean {
        if (!enabled() || message.isOauthPush) return false
        val action = message.messageOwner?.action
        return action !is TLRPC.TL_messageActionPhoneCall && action !is TLRPC.TL_messageActionConferenceCall &&
            action !is TLRPC.TL_messageActionGroupCall && mute(message.currentAccount, message.dialogId)
    }

    private val retry = BooleanArray(UserConfig.MAX_ACCOUNT_COUNT)
    private val draining = BooleanArray(UserConfig.MAX_ACCOUNT_COUNT)

    @JvmStatic fun hold(account: Int, channel: Long): Boolean {
        if (!mute(account, -channel)) return false
        val waiting = ids(account, "waiting")
        val id = channel.toString()
        if (id !in waiting) prefs(account).edit().putStringSet(key(account, "waiting"), waiting + id).apply()
        return true
    }

    @JvmStatic fun pending(account: Int, channel: Long) = channel.toString() in ids(account, "waiting")

    @JvmStatic fun received(account: Int, channel: Long) {
        val waiting = ids(account, "waiting")
        val id = channel.toString()
        if (id in waiting) prefs(account).edit().putStringSet(key(account, "waiting"), waiting - id).apply()
    }

    private fun resume(account: Int) {
        Utilities.stageQueue.postRunnable {
            if (!UserConfig.isValidAccount(account)) return@postRunnable
            if (draining[account]) {
                retry[account] = true
                return@postRunnable
            }
            val channels = ids(account, "waiting").mapNotNull { it.toLongOrNull() }.iterator()
            val user = UserConfig.getInstance(account).clientUserId
            val controller = MessagesController.getInstance(account)
            draining[account] = true
            fun next() {
                if (UserConfig.getInstance(account).clientUserId == user) {
                    while (channels.hasNext()) {
                        val channel = channels.next()
                        if (!pending(account, channel) || mute(account, -channel)) continue
                        controller.inu_resumeLiteChannel(channel, Runnable { next() })
                        return
                    }
                }
                draining[account] = false
                if (retry[account]) {
                    retry[account] = false
                    resume(account)
                }
            }
            next()
        }
    }

    @JvmStatic fun restore() {
        for (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            if (UserConfig.isValidAccount(account) && ids(account, "waiting").isNotEmpty()) resume(account)
        }
    }

    @JvmStatic fun changed() {
        for (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            if (UserConfig.isValidAccount(account)) DownloadController.getInstance(account).checkAutodownloadSettings()
        }
        if (!enabled()) {
            restore()
            val paused = held.keys.toList()
            presses.clear()
            held.clear()
            paused.forEach { if (it.parentView?.isShown == true) ImageLoader.getInstance().loadImageForImageReceiver(it) }
        }
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface)
    }

    private val held = WeakHashMap<ImageReceiver, MutableSet<String>>()
    private val presses = WeakHashMap<View, Pair<Float, Float>>()

    @JvmStatic fun picture(receiver: ImageReceiver, location: ImageLocation, key: String, parent: Any?): Boolean {
        if (!enabled() || receiver.isForceLoding || key.startsWith("q_")) return false
        val path = location.path
        if (path != null && !path.startsWith("http")) return false
        if (location.photoSize is TLRPC.TL_photoStrippedSize || location.photoSize is TLRPC.TL_photoPathSize) return false
        val view = receiver.parentView ?: return false
        if (view.rootView !== (AndroidUtilities.findActivity(view.context) ?: return false).window.decorView) return false
        return location.photoPeer != null || parent is MessageObject || parent is TLRPC.User ||
            parent is TLRPC.Chat || parent is TLRPC.Document
    }

    @JvmStatic fun defer(receiver: ImageReceiver, key: String) {
        AndroidUtilities.runOnUIThread {
            if (!matches(receiver, key)) return@runOnUIThread
            if (!enabled()) ImageLoader.getInstance().loadImageForImageReceiver(receiver)
            else {
                val keys = held.getOrPut(receiver) { mutableSetOf() }
                keys.removeAll { !matches(receiver, it) }
                keys.add(key)
            }
        }
    }

    private fun matches(receiver: ImageReceiver, key: String) =
        key == receiver.imageKey || key == receiver.thumbKey || key == receiver.mediaKey

    @JvmStatic fun touch(root: View, event: MotionEvent) {
        if (!enabled() || held.isEmpty()) return
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> presses[root] = event.rawX to event.rawY
            MotionEvent.ACTION_MOVE -> {
                val start = presses[root] ?: return
                val slop = ViewConfiguration.get(root.context).scaledTouchSlop
                if (kotlin.math.abs(start.first - event.rawX) > slop || kotlin.math.abs(start.second - event.rawY) > slop) presses.remove(root)
            }
            MotionEvent.ACTION_UP -> {
                if (presses.remove(root) == null || event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout()) return
                val pos = IntArray(2)
                val rect = Rect()
                val target = held.entries.firstOrNull { (receiver, keys) ->
                    val view = receiver.parentView ?: return@firstOrNull false
                    if (!view.isShown || view.rootView !== root.rootView || !view.getGlobalVisibleRect(rect)) return@firstOrNull false
                    view.rootView.getLocationOnScreen(pos)
                    if (!rect.contains(event.rawX.toInt() - pos[0], event.rawY.toInt() - pos[1])) return@firstOrNull false
                    view.getLocationOnScreen(pos)
                    receiver.isInsideImage(event.rawX - pos[0], event.rawY - pos[1]) && keys.any { matches(receiver, it) }
                }?.key ?: return
                held.remove(target)
                val forced = target.isForceLoding
                target.setForceLoading(true)
                try {
                    ImageLoader.getInstance().loadImageForImageReceiver(target)
                } finally {
                    target.setForceLoading(forced)
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> presses.remove(root)
        }
    }
}
