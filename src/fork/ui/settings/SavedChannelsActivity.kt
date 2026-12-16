package desu.inugram.ui.settings

import android.content.Context
import android.os.Bundle
import android.view.View
import desu.inugram.helpers.dialogs.SavedChannels
import desu.inugram.helpers.dialogs.SavedChannels.Entry
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class SavedChannelsActivity : SettingsPageActivity() {
    private var query = ""
    private var busy = false
    private var owner = 0L
    private val rows = mutableMapOf<Int, Entry>()

    override fun onFragmentCreate(): Boolean {
        owner = SavedChannels.owner(currentAccount)
        return owner > 0 && super.onFragmentCreate()
    }

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuSavedChannels)

    override fun createView(context: Context): View = super.createView(context).also {
        addSearch {
            query = it.trim().removePrefix("@")
            refreshRows()
        }
    }

    private fun available() = !isFinished && owner > 0 && owner == SavedChannels.owner(currentAccount)

    private fun refreshRows() {
        listView?.adapter?.update(true)
    }

    override fun onResume() {
        super.onResume()
        if (available()) refreshRows() else finishFragment()
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        rows.clear()
        if (!available()) return
        items.add(UItem.asButton(1, LocaleController.getString(if (busy) R.string.Loading else R.string.Add)).setEnabled(!busy))
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuSavedChannelsInfo)))
        val channels = SavedChannels.entries(currentAccount).filter {
            it.username.contains(query, true) || messagesController.getChat(it.id)?.title.orEmpty().contains(query, true)
        }.sortedWith(compareByDescending<Entry> { it.pinned }
            .thenByDescending { messagesController.getDialog(-it.id)?.last_message_date ?: 0 }
            .thenBy { it.username.lowercase() })
        for (channel in channels) {
            val id = rows.size + 2
            rows[id] = channel
            val title = messagesController.getChat(channel.id)?.title.orEmpty()
            val prefix = if (channel.pinned) "★ " else ""
            items.add(UItem.asButton(id, prefix + title.ifBlank { "@${channel.username}" },
                if (title.isBlank()) "" else "@${channel.username}"))
        }
        if (channels.isEmpty() && query.isNotBlank()) items.add(UItem.asCenterShadow(LocaleController.getString(R.string.NoResult)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (!available() || busy) return
        if (item.id == 1) {
            showInputDialog(this, LocaleController.getString(R.string.InuSaveChannel), hint = "@channel · https://t.me/channel") { input ->
                val name = SavedChannels.username(input)
                if (name == null) {
                    error()
                    false
                } else {
                    resolve(name, null)
                    true
                }
            }
            return
        }
        val entry = rows[item.id] ?: return
        val labels = arrayOf<CharSequence>(
            LocaleController.getString(R.string.Open),
            LocaleController.getString(if (entry.pinned) R.string.UnpinFromTop else R.string.PinToTop),
            LocaleController.getString(R.string.Remove),
        )
        showDialog(AlertDialog.Builder(parentActivity ?: return)
            .setTitle("@${entry.username}")
            .setItems(labels) { _, action ->
                if (available()) {
                    when (action) {
                        0 -> resolve(entry.username, entry.id)
                        1 -> SavedChannels.update(currentAccount, entry.id, entry.copy(pinned = !entry.pinned))
                        2 -> SavedChannels.update(currentAccount, entry.id, null)
                    }
                    refreshRows()
                }
            }.create())
    }

    private fun error() {
        BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.InuChannelUnavailable)).show()
    }

    private fun resolve(name: String, expected: Long?) {
        if (!available() || busy) return
        busy = true
        refreshRows()
        messagesController.userNameResolver.resolve(name, null, true) resolved@{ peer ->
            busy = false
            if (!available()) return@resolved
            refreshRows()
            if (isPaused) return@resolved
            val chat = if (peer != null && peer < 0) messagesController.getChat(-peer) else null
            val entry = SavedChannels.entry(chat)
            if (entry == null || (expected != null && entry.id != expected)) {
                error()
            } else if (expected == null) {
                SavedChannels.save(currentAccount, entry)
                refreshRows()
            } else {
                val args = Bundle().apply { putLong("chat_id", entry.id) }
                if (messagesController.checkCanOpenChat(args, this)) presentFragment(ChatActivity(args))
            }
        }
    }

    companion object {
        @JvmStatic
        fun saveFrom(page: ChatActivity) {
            if (!SavedChannels.canShow(page)) return
            val entry = SavedChannels.entry(page.currentChat) ?: return
            SavedChannels.save(page.currentAccount, entry)
            page.presentFragment(SavedChannelsActivity().apply { setCurrentAccount(page.currentAccount) })
        }
    }
}
