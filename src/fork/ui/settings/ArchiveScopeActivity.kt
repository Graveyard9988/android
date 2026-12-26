package desu.inugram.ui.settings

import android.view.View
import desu.inugram.InuHooks
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.archive.ArchiveScope
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.UsersSelectActivity

// entiny: exceptions of one archive; the picker is the one of chat folders, idea from AyuGram's exceptions screen
class ArchiveScopeActivity(private val kind: ArchiveScope.Kind) : SettingsPageActivity() {

    private val never: Boolean get() = ArchiveScope.mode(currentAccount, kind) == ArchiveScope.MODE_ALL

    override fun getTitle(): CharSequence = LocaleController.getString(titleRes(kind))

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        val mode = ArchiveScope.mode(currentAccount, kind)
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuArchiveScopeMode)))
        items.add(UItem.asRadio(RADIO_ALL[kind.ordinal], LocaleController.getString(R.string.InuArchiveScopeModeAll)).setChecked(mode == ArchiveScope.MODE_ALL))
        items.add(UItem.asRadio(RADIO_ONLY[kind.ordinal], LocaleController.getString(R.string.InuArchiveScopeModeOnly)).setChecked(mode == ArchiveScope.MODE_ONLY))
        items.add(UItem.asShadow(LocaleController.getString(if (never) R.string.InuArchiveScopeInfoAll else R.string.InuArchiveScopeInfoOnly)))

        val entry = ArchiveScope.entry(currentAccount, kind, never)
        items.add(UItem.asHeader(LocaleController.getString(if (never) R.string.InuArchiveScopeNever else R.string.InuArchiveScopeAlways)))
        items.add(UItem.asButton(BUTTON_ADD[kind.ordinal], R.drawable.msg2_chats_add, LocaleController.getString(R.string.InuArchiveScopeAdd)))
        for ((flag, type, label) in typeRows()) {
            if (entry.flags and flag != 0) items.add(UItem.asFilterChat(true, label, type, flag))
        }
        for (id in entry.ids) items.add(UItem.asFilterChat(true, id))
        items.add(UItem.asCheck(CHECK_SECRET[kind.ordinal], LocaleController.getString(R.string.InuArchiveScopeSecret)).setChecked(entry.flags and ArchiveScope.FLAG_SECRET != 0))
        items.add(UItem.asCheck(CHECK_BOTS_IN_GROUPS[kind.ordinal], LocaleController.getString(R.string.InuArchiveScopeBotsInGroups)).setChecked(entry.flags and ArchiveScope.FLAG_BOT_IN_GROUP != 0))
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuArchiveScopeUserNote)))

        val opposite = ArchiveScope.entry(currentAccount, kind, !never)
        if (opposite.ids.isNotEmpty()) {
            items.add(UItem.asHeader(LocaleController.getString(if (never) R.string.InuArchiveScopeAlways else R.string.InuArchiveScopeNever)))
            for (id in opposite.ids) items.add(UItem.asFilterChat(true, id))
            items.add(UItem.asShadow(null))
        }
    }

    private fun typeRows(): List<Triple<Int, String, String>> = listOf(
        Triple(MessagesController.DIALOG_FILTER_FLAG_CONTACTS, "contacts", LocaleController.getString(R.string.FilterContacts)),
        Triple(MessagesController.DIALOG_FILTER_FLAG_NON_CONTACTS, "non_contacts", LocaleController.getString(R.string.FilterNonContacts)),
        Triple(MessagesController.DIALOG_FILTER_FLAG_GROUPS, "groups", LocaleController.getString(R.string.FilterGroups)),
        Triple(MessagesController.DIALOG_FILTER_FLAG_CHANNELS, "channels", LocaleController.getString(R.string.FilterChannels)),
        Triple(MessagesController.DIALOG_FILTER_FLAG_BOTS, "bots", LocaleController.getString(R.string.FilterBots)),
    )

    private fun update(change: (ArchiveScope.Entry) -> ArchiveScope.Entry) {
        ArchiveScope.save(currentAccount, kind, never, change(ArchiveScope.entry(currentAccount, kind, never)))
        listView?.adapter?.update(true)
    }

    private fun addChats() {
        val entry = ArchiveScope.entry(currentAccount, kind, never)
        val account = currentAccount
        val generation = InuHooks.slotGeneration(account)
        val editingNever = never
        val picker = UsersSelectActivity(true, ArrayList(entry.ids), entry.flags and STOCK_FLAGS)
        picker.setDelegate { ids, flags ->
            if (currentAccount != account || !InuHooks.isCurrentSlot(account, generation) || editingNever != never) return@setDelegate
            update { ArchiveScope.Entry((it.flags and STOCK_FLAGS.inv()) or (flags and STOCK_FLAGS), ids) }
        }
        presentFragment(picker)
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.viewType == UniversalAdapter.VIEW_TYPE_FILTER_CHAT) {
            if (item.dialogId != 0L) {
                ArchiveScope.setOverride(currentAccount, kind, item.dialogId, ArchiveScope.Override.DEFAULT)
                listView?.adapter?.update(true)
            } else {
                update { ArchiveScope.Entry(it.flags and item.flags.inv(), it.ids) }
            }
            return
        }
        when (item.id) {
            RADIO_ALL[kind.ordinal] -> setMode(ArchiveScope.MODE_ALL)
            RADIO_ONLY[kind.ordinal] -> setMode(ArchiveScope.MODE_ONLY)
            BUTTON_ADD[kind.ordinal] -> addChats()
            CHECK_SECRET[kind.ordinal] -> toggleExtra(ArchiveScope.FLAG_SECRET)
            CHECK_BOTS_IN_GROUPS[kind.ordinal] -> toggleExtra(ArchiveScope.FLAG_BOT_IN_GROUP)
        }
    }

    private fun setMode(mode: Int) {
        if (ArchiveScope.mode(currentAccount, kind) == mode) return
        ArchiveScope.setMode(currentAccount, kind, mode)
        listView?.adapter?.update(true)
    }

    private fun toggleExtra(flag: Int) {
        update { ArchiveScope.Entry(it.flags xor flag, it.ids) }
    }

    companion object {
        private val STOCK_FLAGS = MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS
        private val RADIO_ALL = IntArray(ArchiveScope.Kind.entries.size) { InuUtils.generateId() }
        private val RADIO_ONLY = IntArray(ArchiveScope.Kind.entries.size) { InuUtils.generateId() }
        private val BUTTON_ADD = IntArray(ArchiveScope.Kind.entries.size) { InuUtils.generateId() }
        private val CHECK_SECRET = IntArray(ArchiveScope.Kind.entries.size) { InuUtils.generateId() }
        private val CHECK_BOTS_IN_GROUPS = IntArray(ArchiveScope.Kind.entries.size) { InuUtils.generateId() }

        fun page(kind: ArchiveScope.Kind): SearchRegistry.Page {
            val name = if (kind == ArchiveScope.Kind.DELETED) "deleted" else "edits"
            return SearchRegistry.Page(
                slug = "archive-scope-$name",
                titleRes = titleRes(kind),
                iconRes = R.drawable.entiny_saved_messages,
                factory = { ArchiveScopeActivity(kind) },
                parentTitleRes = R.string.InuRootPrivacy,
                autoCollect = false,
                entries = listOf(
                    SearchRegistry.Entry("archive-scope-$name-all", R.string.InuArchiveScopeModeAll, RADIO_ALL[kind.ordinal]),
                    SearchRegistry.Entry("archive-scope-$name-only", R.string.InuArchiveScopeModeOnly, RADIO_ONLY[kind.ordinal]),
                    SearchRegistry.Entry("archive-scope-$name-add", R.string.InuArchiveScopeAdd, BUTTON_ADD[kind.ordinal]),
                    SearchRegistry.Entry("archive-scope-$name-secret", R.string.InuArchiveScopeSecret, CHECK_SECRET[kind.ordinal]),
                    SearchRegistry.Entry("archive-scope-$name-bots", R.string.InuArchiveScopeBotsInGroups, CHECK_BOTS_IN_GROUPS[kind.ordinal]),
                ),
            )
        }

        private fun titleRes(kind: ArchiveScope.Kind): Int = when (kind) {
            ArchiveScope.Kind.DELETED -> R.string.InuSaveDeletedMessages
            ArchiveScope.Kind.EDITED -> R.string.InuEditHistory
        }

        @JvmStatic
        fun summary(account: Int, kind: ArchiveScope.Kind): String {
            val (mode, count) = ArchiveScope.summary(account, kind)
            return when {
                mode == ArchiveScope.MODE_ONLY -> LocaleController.formatString(R.string.InuArchiveScopeOnly, count)
                count == 0 -> LocaleController.getString(R.string.InuArchiveScopeAll)
                else -> LocaleController.formatString(R.string.InuArchiveScopeExcept, count)
            }
        }
    }
}
