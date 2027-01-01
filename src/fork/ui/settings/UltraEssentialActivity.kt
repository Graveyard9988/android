package desu.inugram.ui.settings

import android.view.View
import desu.inugram.helpers.DialogPicker
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.media.UltraLite
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class UltraEssentialActivity : SettingsPageActivity() {
    private val add = InuUtils.generateId()
    private var dialogs = emptyList<Long>()

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuUltraEssential)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        dialogs = UltraLite.chats(currentAccount)
        items.add(UItem.asButton(add, LocaleController.getString(R.string.Add)))
        dialogs.forEachIndexed { index, id ->
            items.add(UItem.asButton(25000 + index, dialogName(id)))
        }
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        val account = currentAccount
        val user = UserConfig.getInstance(account).clientUserId
        fun valid() = user != 0L && currentAccount == account && UserConfig.getInstance(account).clientUserId == user
        if (item.id == add) {
            DialogPicker.pick(this) { id ->
                if (!valid()) return@pick
                UltraLite.select(account, id, true)
                listView?.adapter?.update(true)
            }
            return
        }
        val id = dialogs.getOrNull(item.id - 25000) ?: return
        val options = ItemOptions.makeOptions(this, view)
        options.add(R.drawable.msg_delete, LocaleController.getString(R.string.Remove)) {
            if (valid()) {
                UltraLite.select(account, id, false)
                listView?.adapter?.update(true)
            }
        }
        options.show()
    }

    private fun dialogName(dialogId: Long): String {
        val controller = MessagesController.getInstance(currentAccount)
        if (dialogId > 0) controller.getUser(dialogId)?.let { return UserObject.getUserName(it) }
        if (dialogId < 0) controller.getChat(-dialogId)?.let { return it.title ?: "ID $dialogId" }
        return "ID $dialogId"
    }
}
