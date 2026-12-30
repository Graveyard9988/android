package desu.inugram.helpers.media

import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.helpers.archive.ArchiveScope
import org.telegram.tgnet.ConnectionsManager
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
import java.lang.ref.WeakReference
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
        if (add && dialog < 0 && pending(account, -dialog)) resume(account)
    }

    @JvmStatic fun mute(account: Int, dialog: Long) = enabled() && dialog != 0L && dialog != 777000L &&
        dialog != UserObject.OAUTH && dialog != UserObject.VERIFY && dialog.toString() !in ids(account, "essential")

    @JvmStatic fun muteMessage(message: MessageObject): Boolean {
        if (!enabled() || message.isOauthPush) return false
        val action = message.messageOwner?.action
        return action !is org.telegram.tlgen.TLGen_MessageAction_messageActionPhoneCall && action !is org.telegram.tlgen.TLGen_MessageAction_messageActionConferenceCall &&
            action !is org.telegram.tlgen.TLGen_MessageAction_messageActionGroupCall && mute(message.currentAccount, message.dialogId)
    }

    // A logout can cancel a channel request without invoking its completion callback.
    private class Drain(val generation: Long, val user: Long) {
        var retry = false
    }

    private val draining = arrayOfNulls<Drain>(UserConfig.MAX_ACCOUNT_COUNT)

    private fun shouldHold(account: Int, channel: Long) =
        mute(account, -channel) && !ArchiveScope.needsChannelUpdates(account, channel)

    @JvmStatic fun hold(account: Int, channel: Long): Boolean {
        if (channel <= 0L || !enabled() || !UserConfig.isValidAccount(account) || !shouldHold(account, channel)) return false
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
            val generation = InuHooks.slotGeneration(account)
            val user = UserConfig.getInstance(account).clientUserId
            if (user == 0L) return@postRunnable
            val active = draining[account]
            if (active != null && active.generation == generation && active.user == user) {
                active.retry = true
                return@postRunnable
            }
            val drain = Drain(generation, user)
            val channels = ids(account, "waiting").mapNotNull { it.toLongOrNull() }.iterator()
            val controller = MessagesController.getInstance(account)
            draining[account] = drain
            fun next() {
                if (draining[account] !== drain) return
                if (InuHooks.isCurrentSlot(account, generation) && UserConfig.getInstance(account).clientUserId == user &&
                    ConnectionsManager.getInstance(account).connectionState == ConnectionsManager.ConnectionStateConnected
                ) {
                    while (channels.hasNext()) {
                        val channel = channels.next()
                        if (!pending(account, channel) || shouldHold(account, channel)) continue
                        controller.inu_resumeLiteChannel(channel, Runnable { next() })
                        return
                    }
                }
                draining[account] = null
                if (drain.retry) resume(account)
            }
            next()
        }
    }

    internal fun onConnected(account: Int) {
        if (UserConfig.isValidAccount(account) && ids(account, "waiting").isNotEmpty()) resume(account)
    }

    @JvmStatic fun restore() {
        for (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) onConnected(account)
    }

    @JvmStatic fun changed() {
        for (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            if (UserConfig.isValidAccount(account)) DownloadController.getInstance(account).checkAutodownloadSettings()
        }
        if (!enabled()) {
            restore()
            val paused = held.mapNotNull { (receiver, keys) ->
                receiver.takeIf { keys.any { key -> matches(receiver, key) } }
            }
            presses.clear()
            held.clear()
            paused.forEach { if (it.parentView?.isShown == true) ImageLoader.getInstance().loadImageForImageReceiver(it) }
        }
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface)
    }

    private val held = WeakHashMap<ImageReceiver, MutableSet<String>>()
    private class Press(receiver: ImageReceiver, val key: String, val x: Float, val y: Float) {
        val target = WeakReference(receiver)
    }

    private val presses = WeakHashMap<View, Press>()

    @JvmStatic fun picture(receiver: ImageReceiver, location: ImageLocation, key: String, parent: Any?): Boolean {
        if (!enabled() || receiver.isForceLoding || key.startsWith("q_")) return false
        val path = location.path
        if (path != null && !path.startsWith("http")) return false
        if (location.photoSize is TLRPC.TL_photoStrippedSize || location.photoSize is TLRPC.TL_photoPathSize) return false
        val view = receiver.parentView ?: return false
        if (view.rootView !== (AndroidUtilities.findActivity(view.context) ?: return false).window.decorView) return false
        return location.photoPeer != null || parent is MessageObject || parent is org.telegram.tlgen.TLGen_User ||
            parent is org.telegram.tlgen.TLGen_Chat || parent is TLRPC.Document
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

    private fun hit(root: View, receiver: ImageReceiver, event: MotionEvent, pos: IntArray, rect: Rect): Boolean {
        val view = receiver.parentView ?: return false
        if (!view.isShown || view.rootView !== root.rootView || !view.getGlobalVisibleRect(rect)) return false
        view.rootView.getLocationOnScreen(pos)
        if (!rect.contains(event.rawX.toInt() - pos[0], event.rawY.toInt() - pos[1])) return false
        view.getLocationOnScreen(pos)
        return receiver.isInsideImage(event.rawX - pos[0], event.rawY - pos[1])
    }

    @JvmStatic fun touch(root: View, event: MotionEvent) {
        if (!enabled() || held.isEmpty()) return
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                presses.remove(root)
                val pos = IntArray(2)
                val rect = Rect()
                for ((receiver, keys) in held) {
                    val key = keys.firstOrNull { matches(receiver, it) } ?: continue
                    if (!hit(root, receiver, event, pos, rect)) continue
                    presses[root] = Press(receiver, key, event.rawX, event.rawY)
                    break
                }
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                val press = presses[root] ?: return
                val slop = ViewConfiguration.get(root.context).scaledTouchSlop
                val dx = press.x - event.rawX
                val dy = press.y - event.rawY
                if (dx * dx + dy * dy > slop * slop || event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout()) {
                    presses.remove(root)
                    return
                }
                if (event.actionMasked != MotionEvent.ACTION_UP) return
                presses.remove(root)
                val target = press.target.get() ?: return
                if (held[target]?.contains(press.key) != true || !matches(target, press.key)) return
                if (!hit(root, target, event, IntArray(2), Rect())) return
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
