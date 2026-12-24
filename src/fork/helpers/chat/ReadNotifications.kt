package desu.inugram.helpers.chat

import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.core.app.NotificationCompat
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.helpers.dialogs.HiddenDialogsHelper
import org.telegram.messenger.*
import org.telegram.tgnet.ConnectionsManager
import org.telegram.ui.ChatActivity
import org.telegram.ui.LaunchActivity

object ReadNotifications {
    private const val CHANNEL = "inu_read_receipts"
    private val latest = LinkedHashMap<Pair<Int, Long>, Int>()
    private class Receipt(val generation: Long, val id: Int, val date: Int)
    private val pending = LinkedHashMap<Pair<Int, Long>, Receipt>()
    private fun key(dialog: Long) = "inu_receipt_pick_$dialog"
    private fun enabled(dialog: Long) = if (dialog > 0) InuConfig.READ_NOTIFICATIONS.value else InuConfig.GROUP_READ_NOTIFICATIONS.value

    fun canPick(account: Int, dialog: Long): Boolean {
        if (!enabled(dialog) || dialog == 0L || dialog == UserConfig.getInstance(account).clientUserId) return false
        val controller = MessagesController.getInstance(account)
        if (dialog > 0) {
            val user = controller.getUser(dialog) ?: return false
            return !user.bot && !UserObject.isDeleted(user)
        }
        val chat = controller.getChat(-dialog) ?: return false
        return !ChatObject.isChannel(chat) || chat.megagroup
    }

    fun picked(account: Int, dialog: Long) = MessagesController.getNotificationsSettings(account).getBoolean(key(dialog), false)

    fun toggle(account: Int, dialog: Long) {
        val selected = !picked(account, dialog)
        MessagesController.getNotificationsSettings(account).edit().putBoolean(key(dialog), selected).apply()
        if (!selected) {
            pending.remove(account to dialog)
            runCatching { manager()?.cancel("$CHANNEL:$account:$dialog", 1) }
        }
    }

    private fun manager() = ApplicationLoader.applicationContext.getSystemService(NotificationManager::class.java)

    fun preferencesChanged() {
        pending.clear()
        runCatching {
            val service = manager() ?: return@runCatching
            for (item in service.activeNotifications) {
                val tag = item.tag ?: continue
                if (!tag.startsWith("$CHANNEL:")) continue
                val account = tag.substringAfter(':').substringBefore(':').toIntOrNull() ?: continue
                val dialog = tag.substringAfterLast(':').toLongOrNull() ?: continue
                if (!enabled(dialog) || (InuConfig.READ_NOTIFICATIONS_PICKED.value && !picked(account, dialog))) {
                    service.cancel(tag, item.id)
                }
            }
        }.onFailure { FileLog.e(it) }
    }

    fun reset(account: Int) {
        AndroidUtilities.runOnUIThread {
            pending.keys.removeAll { it.first == account }
            latest.keys.removeAll { it.first == account }
            runCatching {
                val service = manager() ?: return@runCatching
                service.activeNotifications.filter { it.tag?.startsWith("$CHANNEL:$account:") == true }
                    .forEach { service.cancel(it.tag, it.id) }
            }
        }
    }

    private fun fresh(account: Int, date: Int) = date > 0 &&
        ConnectionsManager.getInstance(account).currentTime.toLong() - date in -5L..29L

    @JvmStatic
    fun onRead(account: Int, dialog: Long, maxId: Int, date: Int) {
        if (!enabled(dialog) || maxId <= 0 || !fresh(account, date)) return
        val generation = InuHooks.slotGeneration(account)
        val controller = MessagesController.getInstance(account)
        val previous = controller.dialogs_read_outbox_max[dialog]
            ?: MessagesStorage.getInstance(account).getDialogReadMax(true, dialog)
        if (maxId <= previous) return
        AndroidUtilities.runOnUIThread {
            if (!InuHooks.isCurrentSlot(account, generation) || !enabled(dialog)) return@runOnUIThread
            val key = account to dialog
            if (maxOf(latest[key] ?: 0, pending[key]?.id ?: 0) >= maxId) return@runOnUIThread
            val receipt = Receipt(generation, maxId, date)
            pending[key] = receipt
            if (pending.size > 128) pending.remove(pending.keys.first())
            deliver(key, receipt, 0)
        }
    }

    private fun deliver(key: Pair<Int, Long>, receipt: Receipt, attempt: Int) {
        if (pending[key] !== receipt) return
        val (account, dialog) = key
        pending.remove(key)
        if (!InuHooks.isCurrentSlot(account, receipt.generation) || !enabled(dialog) || !fresh(account, receipt.date)) return
        if (InuConfig.READ_NOTIFICATIONS_PICKED.value && !picked(account, dialog)) return
        val controller = MessagesController.getInstance(account)
        if (!InuHooks.isSlotReady(account) || !HiddenDialogsHelper.isLoaded(account) ||
            controller.allDialogs.none { it.id == dialog } ||
            (if (dialog > 0) controller.getUser(dialog) == null else controller.getChat(-dialog) == null)) {
            if (attempt < 10) {
                pending[key] = receipt
                AndroidUtilities.runOnUIThread({ deliver(key, receipt, attempt + 1) }, 250L shl minOf(attempt, 3))
            }
            return
        }
        if (!canPick(account, dialog) || desu.inugram.helpers.security.ParanoiaHelper.isHidden(account, dialog) ||
            controller.isDialogMuted(dialog, 0)) return
        val visible = LaunchActivity.getSafeLastFragment() as? ChatActivity
        if (!ApplicationLoader.mainInterfacePaused && visible?.currentAccount == account && visible.dialogId == dialog) return
        if (runCatching { post(account, dialog, controller) }.onFailure { FileLog.e(it) }.getOrDefault(false)) {
            latest.remove(key)
            latest[key] = receipt.id
            if (latest.size > 512) latest.remove(latest.keys.first())
        }
    }

    private fun post(account: Int, dialog: Long, controller: MessagesController): Boolean {
        val service = manager() ?: return false
        if (!service.areNotificationsEnabled()) return false
        val title = LocaleController.getString(R.string.InuNotifyOnRead)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            service.createNotificationChannel(NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
            })
            if (service.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return false
        }
        val tag = "$CHANNEL:$account:$dialog"
        val others = service.activeNotifications.filter { it.tag?.startsWith("$CHANNEL:") == true && it.tag != tag }
        others.sortedByDescending { it.postTime }.drop(7).forEach { service.cancel(it.tag, it.id) }
        val locked = SharedConfig.appLocked || SharedConfig.isWaitingForPasscodeEnter || AndroidUtilities.needShowPasscode() || SharedConfig.passcodeHash.isNotEmpty()
        val body = if (locked || dialog < 0) LocaleController.getString(R.string.InuMessageWasRead)
            else LocaleController.formatString(R.string.InuReadReceiptAlert, UserObject.getUserName(controller.getUser(dialog)))
        service.notify(tag, 1, NotificationCompat.Builder(ApplicationLoader.applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.notification).setContentTitle(title).setContentText(body)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET).setOnlyAlertOnce(true).setAutoCancel(true).build())
        return true
    }
}
