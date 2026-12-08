package desu.inugram.helpers.dialogs

import android.view.HapticFeedbackConstants
import desu.inugram.InuConfig
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessageObject
import org.telegram.ui.Cells.DialogCell
import org.telegram.ui.DialogsActivity

object ChatPreviewSheetHelper {
    @Volatile
    private var activeAccount = -1

    @Volatile
    private var activeDialogId = 0L

    @JvmStatic
    fun handleAvatarLongPress(cell: DialogCell, fragment: DialogsActivity?, currentAccount: Int): Boolean {
        if (!InuConfig.CHAT_PREVIEW_SHEET.value) return false
        if (fragment == null) return false
        // entiny: a screen on its way out has no activity
        val activity = fragment.parentActivity ?: return false
        val dialogId = cell.dialogId
        if (dialogId == 0L || cell.isDialogFolder || cell.isDialogCommunity) return false
        if (DialogObject.isEncryptedDialog(dialogId) || ChatObject.isForum(currentAccount, dialogId)) return false
        cell.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val sheet = ChatPreviewSheet(activity, fragment, currentAccount, dialogId)
        if (fragment.showDialog(sheet) != null) sheet.start()
        return true
    }

    fun setActive(account: Int, dialogId: Long) {
        activeAccount = account
        activeDialogId = dialogId
    }

    fun clear(account: Int, dialogId: Long) {
        if (activeAccount == account && activeDialogId == dialogId) {
            activeAccount = -1
            activeDialogId = 0L
        }
    }

    @JvmStatic
    fun shouldSkipContentRead(message: MessageObject): Boolean {
        val dialogId = activeDialogId
        return dialogId != 0L && message.currentAccount == activeAccount && message.dialogId == dialogId
    }
}
