package desu.inugram.helpers.chat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.helpers.dialogs.HiddenDialogsHelper
import org.telegram.messenger.*
import org.telegram.ui.ChatActivity
import org.telegram.ui.LaunchActivity

object ReadNotifications {
    private const val CHANNEL = "inu_read_receipts"
    private val latest = HashMap<Pair<Int, Long>, Int>()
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
        MessagesController.getNotificationsSettings(account).edit().putBoolean(key(dialog), !picked(account, dialog)).apply()
    }

    private fun manager() = ApplicationLoader.applicationContext.getSystemService(NotificationManager::class.java)

    fun reset(account: Int) {
        AndroidUtilities.runOnUIThread {
            latest.keys.removeAll { it.first == account }
            runCatching {
                val service = manager() ?: return@runCatching
                service.activeNotifications.filter { it.tag?.startsWith("$CHANNEL:$account:") == true }
                    .forEach { service.cancel(it.tag, it.id) }
            }
        }
    }

    @JvmStatic
    fun onRead(account: Int, dialog: Long, maxId: Int) {
        if (!enabled(dialog) || maxId <= 0 || !InuHooks.isSlotReady(account)) return
        val generation = InuHooks.slotGeneration(account)
        val controller = MessagesController.getInstance(account)
        val previous = controller.dialogs_read_outbox_max[dialog]
            ?: MessagesStorage.getInstance(account).getDialogReadMax(true, dialog)
        if (maxId <= previous) return
        AndroidUtilities.runOnUIThread {
            if (!InuHooks.isCurrentSlot(account, generation) || !canPick(account, dialog)) return@runOnUIThread
            val key = account to dialog
            if ((latest[key] ?: 0) >= maxId) return@runOnUIThread
            latest[key] = maxId
            if (InuConfig.READ_NOTIFICATIONS_PICKED.value && !picked(account, dialog)) return@runOnUIThread
            if (desu.inugram.helpers.security.ParanoiaHelper.isHidden(account, dialog) || !HiddenDialogsHelper.isLoaded(account) || controller.isDialogMuted(dialog, 0) ||
                controller.allDialogs.none { it.id == dialog }) return@runOnUIThread
            val visible = LaunchActivity.getSafeLastFragment() as? ChatActivity
            if (!ApplicationLoader.mainInterfacePaused && visible?.currentAccount == account && visible.dialogId == dialog) return@runOnUIThread
            runCatching { post(account, dialog, controller) }.onFailure { FileLog.e(it) }
        }
    }

    private fun post(account: Int, dialog: Long, controller: MessagesController) {
        val service = manager() ?: return
        if (!service.areNotificationsEnabled()) return
        val title = LocaleController.getString(R.string.InuNotifyOnRead)
        service.createNotificationChannel(NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_LOW).apply {
            setSound(null, null)
            enableVibration(false)
        })
        val tag = "$CHANNEL:$account:$dialog"
        val others = service.activeNotifications.filter { it.tag?.startsWith("$CHANNEL:") == true && it.tag != tag }
        others.sortedByDescending { it.postTime }.drop(7).forEach { service.cancel(it.tag, it.id) }
        val locked = SharedConfig.appLocked || SharedConfig.isWaitingForPasscodeEnter || AndroidUtilities.needShowPasscode() || SharedConfig.passcodeHash.isNotEmpty()
        val body = if (locked || dialog < 0) LocaleController.getString(R.string.InuMessageWasRead)
            else LocaleController.formatString(R.string.InuReadReceiptAlert, UserObject.getUserName(controller.getUser(dialog)))
        service.notify(tag, 1, Notification.Builder(ApplicationLoader.applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.notification).setContentTitle(title).setContentText(body)
            .setVisibility(Notification.VISIBILITY_SECRET).setOnlyAlertOnce(true).setAutoCancel(true).build())
    }
}
