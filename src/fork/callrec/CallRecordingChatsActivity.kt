package desu.inugram.callrec

import android.view.View
import desu.inugram.helpers.DialogPicker
import desu.inugram.helpers.InuUtils
import desu.inugram.ui.settings.SettingsPageActivity
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class CallRecordingChatsActivity : SettingsPageActivity() {
    private var shown: List<Long> = emptyList()

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuCallRecChats)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        shown = CallRecordingChats.list(currentAccount)
        if (shown.isNotEmpty()) {
            items.add(UItem.asHeader(getTitle().toString()))
            shown.forEachIndexed { index, dialogId ->
                items.add(UItem.asButton(ROW_BASE + index, dialogName(dialogId), ""))
            }
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuCallRecChatsInfo)))
        } else {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuCallRecChatsEmpty)))
        }
        items.add(UItem.asButton(BUTTON_ADD, LocaleController.getString(R.string.InuCallRecChatsAdd)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when {
            item.id == BUTTON_ADD -> DialogPicker.pick(this) { dialogId ->
                CallRecordingChats.add(currentAccount, dialogId)
                listView?.adapter?.update(true)
            }

            item.id >= ROW_BASE -> {
                val dialogId = shown.getOrNull(item.id - ROW_BASE) ?: return
                val options = ItemOptions.makeOptions(this, view)
                options.add(R.drawable.msg_delete, LocaleController.getString(R.string.Delete)) {
                    CallRecordingChats.remove(currentAccount, dialogId)
                    listView?.adapter?.update(true)
                    BulletinFactory.of(this)
                        .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.InuCallRecChatsRemoved))
                        .show()
                }
                options.show()
            }
        }
    }

    private fun dialogName(dialogId: Long): String {
        val controller = MessagesController.getInstance(currentAccount)
        if (dialogId > 0) controller.getUser(dialogId)?.let { return UserObject.getUserName(it) }
        if (dialogId < 0) controller.getChat(-dialogId)?.let { return it.title ?: "ID $dialogId" }
        return "ID $dialogId"
    }

    companion object {
        private val BUTTON_ADD = InuUtils.generateId()
        private const val ROW_BASE = 29500
    }
}
