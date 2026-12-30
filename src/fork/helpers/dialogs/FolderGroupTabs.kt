package desu.inugram.helpers.dialogs

import desu.inugram.InuConfig
import desu.inugram.helpers.security.ParanoiaHelper
import desu.inugram.ui.settings.FolderGroupEditor
import org.telegram.messenger.AccountInstance
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesController.DialogFilter
import org.telegram.messenger.R
import org.telegram.tlgen.*
import org.telegram.ui.Components.FilterTabsView
import org.telegram.ui.DialogsActivity

class FolderGroupFilter(val group: FolderGroups.Group, val children: List<DialogFilter>) : DialogFilter() {
    var selected: DialogFilter = this
        private set
    private val explicit = HashMap<Long, DialogFilter>()
    private val rules = ArrayList<DialogFilter>()
    private var indexedAccount = -1

    init {
        id = group.id
        localId = Int.MAX_VALUE + id
        name = group.name
        inu_emoticon = "📁"
        updateFlags()
    }

    private fun updateFlags() {
        flags = children.fold(0) { result, child -> result or child.flags } and
            (MessagesController.DIALOG_FILTER_FLAG_EXCLUDE_READ or MessagesController.DIALOG_FILTER_FLAG_EXCLUDE_MUTED)
        if (children.all { it.flags and MessagesController.DIALOG_FILTER_FLAG_EXCLUDE_ARCHIVED != 0 }) {
            flags = flags or MessagesController.DIALOG_FILTER_FLAG_EXCLUDE_ARCHIVED
        }
    }

    fun select(filterId: Int) {
        selected = children.firstOrNull { it.id == filterId && !it.locked } ?: this
    }

    fun prepare(account: Int) {
        updateFlags()
        explicit.clear()
        rules.clear()
        for (child in children) {
            if (child.locked) continue
            if (child.flags and MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS != 0 || SystemFoldersHelper.isAdministratorFolder(child.id)) {
                rules.add(child)
                continue
            }
            for (id in child.alwaysShow) if (id !in child.neverShow) explicit[id] = child
            if (InuConfig.UNLIMITED_FOLDER_CHATS.value) {
                for (id in FolderMembershipHelper.getLocal(account, child.id)) if (id !in child.neverShow) explicit[id] = child
            }
        }
        indexedAccount = account
    }

    override fun includesDialog(accountInstance: AccountInstance, dialogId: Long, d: TLGen_Dialog, ignoreRead: Boolean): Boolean {
        val indexed = indexedAccount == accountInstance.currentAccount
        val match = if (indexed) explicit[dialogId] else null
        if (match != null && !match.locked && match.includesDialog(accountInstance, dialogId, d, ignoreRead)) return true
        val filters = if (indexed) rules else children
        for (i in filters.indices) {
            val filter = filters[i]
            if (!filter.locked && filter.includesDialog(accountInstance, dialogId, d, ignoreRead)) return true
        }
        return false
    }

    override fun alwaysShow(currentAccount: Int, dialog: TLGen_Dialog?): Boolean {
        if (dialog == null) return false
        val account = AccountInstance.getInstance(currentAccount)
        val did = account.messagesController.getUnreadListDialogId(dialog)
        return children.any { !it.locked && (it.alwaysShow(currentAccount, dialog) ||
            FolderMembershipHelper.isLocallyIncluded(currentAccount, it.id, did) ||
            it.flags and MessagesController.DIALOG_FILTER_FLAG_EXCLUDE_READ == 0 && it.includesDialog(account, did, dialog)) }
    }
}

class FolderGroupTabs private constructor(
    private val account: Int,
    @JvmField val tabs: ArrayList<DialogFilter>,
    private val groups: List<FolderGroupFilter>,
) {
    private var shown: FolderGroupFilter? = null
    private var childTabs: FilterTabsView? = null
    private val lastCounts = IntArray(groups.sumOf { it.children.size })
    private var lastSize = -1

    fun releaseInactive(active: DialogFilter?) {
        val controller = MessagesController.getInstance(account)
        val slots = controller.selectedDialogFilter
        for (i in slots.indices) {
            val filter = slots[i]
            if (filter !== active && filter is FolderGroupFilter && filter in groups) {
                controller.selectDialogFilter(null, i)
            }
        }
    }

    fun selectFolder(id: Int): Int {
        for ((index, tab) in tabs.withIndex()) {
            if (tab is FolderGroupFilter && (tab.id == id || tab.children.any { it.id == id })) {
                tab.select(id)
                return index
            }
            if (tab.id == id) return index
        }
        return -1
    }

    fun editGroup(host: DialogsActivity, index: Int): Boolean {
        val tab = tabs.getOrNull(index) as? FolderGroupFilter ?: return false
        host.presentFragment(FolderGroupEditor(account, tab.group, tab.name))
        return true
    }

    fun updateCounters(force: Boolean) {
        if (InuConfig.FOLDERS_UNREAD_COUNTER_MODE.value == InuConfig.FoldersUnreadCounterModeItem.HIDE) return
        val instance = AccountInstance.getInstance(account)
        val controller = instance.messagesController
        val dialogs = controller.allDialogs
        var changed = force || lastSize != dialogs.size
        lastSize = dialogs.size
        var index = 0
        for (group in groups) {
            for (child in group.children) {
                if (lastCounts[index] != child.unreadCount) changed = true
                lastCounts[index++] = child.unreadCount
            }
        }
        if (!changed) return
        for (group in groups) {
            group.prepare(account)
            group.unreadCount = 0
        }
        for (i in dialogs.indices) {
            val dialog = dialogs[i]
            if (dialog !is TLGen_Dialog_dialog && dialog !is TLGen_Dialog_dialogCommunity) continue
            if (!controller.isDialogUnreadForList(dialog)) continue
            if (dialog is TLGen_Dialog_dialogCommunity && controller.getChat(-dialog.id)?.collapsed_in_dialogs == false) continue
            val did = controller.getUnreadListDialogId(dialog)
            if (FolderHelper.shouldExcludeFromCounter(account, dialog.id, if (did > 0) controller.getUser(did) else null)) continue
            for (j in groups.indices) {
                val group = groups[j]
                if (group.includesDialog(instance, did, dialog, false)) group.unreadCount++
            }
        }
        childTabs?.checkTabsCounter()
    }

    fun childBar(host: DialogsActivity, parent: FilterTabsView, index: Int, onSelect: Runnable): FilterTabsView? {
        val group = tabs.getOrNull(index) as? FolderGroupFilter
        if (group == null) {
            shown = null
            childTabs = null
            return null
        }
        val selected = group.children.indexOf(group.selected) + 1
        if (shown === group) {
            if (childTabs?.currentTabId != selected) childTabs?.selectTabWithId(selected, 1f)
            return childTabs
        }
        shown = group
        val bar = FilterTabsView(parent.context, host.resourceProvider, false, true)
        bar.inu_setTabsHeight(CHILD_HEIGHT)
        bar.setDelegate(object : FilterTabsView.FilterTabsViewDelegate {
            override fun canPerformActions() = shown === group && parent.delegate.canPerformActions() && parent.isEnabled && !parent.isAnimatingIndicator &&
                !parent.isEditing && !host.actionBar.isActionModeShowed && !host.actionBar.isSearchFieldVisible
            override fun isTabMenuVisible() = parent.delegate.isTabMenuVisible
            override fun onDeletePressed(id: Int) {}
            override fun onPageReorder(fromId: Int, toId: Int) {}
            override fun onPageScrolled(progress: Float) {}
            override fun onSamePageSelected() = host.scrollToTop(true, false)
            override fun getTabCounter(tabId: Int): Int {
                if (InuConfig.FOLDERS_UNREAD_COUNTER_MODE.value == InuConfig.FoldersUnreadCounterModeItem.HIDE) return 0
                return group.children.getOrNull(tabId - 1)?.unreadCount ?: 0
            }
            override fun onPageSelected(tab: FilterTabsView.Tab, forward: Boolean) {
                if (shown !== group) return
                group.select(group.children.getOrNull(tab.id - 1)?.id ?: group.id)
                onSelect.run()
            }
            override fun didSelectTab(tabView: FilterTabsView.TabView, selected: Boolean): Boolean {
                val child = group.children.getOrNull(tabView.id - 1) ?: return editGroup(host, index)
                return !child.locked && parent.delegate.inu_showFolderMenu(tabView, child)
            }
        })
        bar.addTab(0, group.localId, getString(R.string.FilterAllChatsShort), false, false, false)
        for ((position, child) in group.children.withIndex()) {
            bar.addTab(position + 1, child.localId, FolderHelper.getTabInfo(child).first,
                child.entities, child.title_noanimate, false, false)
        }
        bar.finishAddingTabs(false)
        bar.selectTabWithId(selected, 1f)
        childTabs = bar
        return bar
    }

    companion object {
        const val CHILD_HEIGHT = 40

        @JvmStatic
        fun page(filter: DialogFilter): DialogFilter = (filter as? FolderGroupFilter)?.selected ?: filter

        fun forDisplay(account: Int, filters: List<DialogFilter>): List<DialogFilter> =
            create(account, filters, null)?.tabs ?: filters

        @JvmStatic
        fun restoreIndex(account: Int, tabs: List<DialogFilter>, grouped: FolderGroupTabs?, old: DialogFilter?, initial: Boolean): Int {
            val saved = if (initial) FolderHelper.getSavedFolder(account) else null
            fun find(id: Int): Int = grouped?.selectFolder(id) ?: tabs.indexOfFirst { it.id == id }
            val index = find(saved ?: old?.id ?: 0)
            if (index >= 0 && !tabs[index].locked) return index
            if (old is FolderGroupFilter) {
                for (child in old.children) {
                    val fallback = find(child.id)
                    if (fallback >= 0 && !tabs[fallback].locked) return fallback
                }
            }
            return tabs.indexOfFirst { it.isDefault }.coerceAtLeast(0)
        }

        @JvmStatic
        fun create(account: Int, filters: List<DialogFilter>, previous: FolderGroupTabs?): FolderGroupTabs? {
            if (!InuConfig.FOLDER_GROUPS.value || ParanoiaHelper.shouldHideFolders()) return null
            val definitions = FolderGroups.read(account)
            if (definitions.isEmpty()) return null
            val byId = filters.filter { !it.isDefault && !it.locked }.associateBy { it.id }
            val byChild = HashMap<Int, FolderGroupFilter>()
            val groups = ArrayList<FolderGroupFilter>()
            for (definition in definitions) {
                val children = definition.children.mapNotNull { byId[it] }
                if (children.size < 2) continue
                val group = FolderGroupFilter(definition, children)
                previous?.groups?.find { it.id == group.id }?.let { group.select(it.selected.id) }
                groups.add(group)
                for (child in children) byChild[child.id] = group
            }
            if (groups.isEmpty()) return null
            val tabs = ArrayList<DialogFilter>()
            val added = HashSet<Int>()
            for (filter in filters) {
                val tab = byChild[filter.id] ?: filter
                if (added.add(tab.id)) tabs.add(tab)
            }
            return FolderGroupTabs(account, tabs, groups)
        }
    }
}
