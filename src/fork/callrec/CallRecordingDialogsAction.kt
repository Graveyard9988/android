package desu.inugram.callrec

import android.view.View
import desu.inugram.InuConfig
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.ActionBarMenuSubItem
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory

// entiny: "Record calls here" in the more menu of the chat list selection, the quick way to fill CallRecordingChats
object CallRecordingDialogsAction {
    // entiny: secret chats, folders and Saved Messages never carry a call
    private fun callable(account: Int, selected: List<Long>): List<Long> {
        val self = UserConfig.getInstance(account).clientUserId
        return selected.filter { it != 0L && it != self && !DialogObject.isEncryptedDialog(it) && !DialogObject.isFolderDialogId(it) }
    }

    @JvmStatic
    fun update(item: ActionBarMenuSubItem, account: Int, selected: List<Long>) {
        val dialogs = callable(account, selected)
        if (!InuConfig.CALL_REC_ENABLED.value || dialogs.isEmpty()) {
            item.visibility = View.GONE
            return
        }
        item.visibility = View.VISIBLE
        val allChosen = dialogs.all { CallRecordingChats.contains(account, it) }
        item.setText(LocaleController.getString(if (allChosen) R.string.InuCallRecHereStop else R.string.InuCallRecHere))
    }

    @JvmStatic
    fun toggle(fragment: BaseFragment, account: Int, selected: List<Long>) {
        val dialogs = callable(account, selected)
        if (dialogs.isEmpty()) return
        val remove = dialogs.all { CallRecordingChats.contains(account, it) }
        for (dialogId in dialogs) {
            if (remove) CallRecordingChats.remove(account, dialogId) else CallRecordingChats.add(account, dialogId)
        }
        val appliesNow = InuConfig.CALL_REC_AUTO.value && InuConfig.CALL_REC_AUTO_SCOPE.value == "chats"
        val text = when {
            remove -> R.string.InuCallRecHereRemoved
            appliesNow -> R.string.InuCallRecHereAdded
            else -> R.string.InuCallRecHereScopeHint
        }
        BulletinFactory.of(fragment).createSimpleBulletin(R.raw.info, LocaleController.getString(text)).show()
    }
}
