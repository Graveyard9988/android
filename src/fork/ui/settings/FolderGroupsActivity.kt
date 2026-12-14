package desu.inugram.ui.settings

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.dialogs.FolderGroups
import desu.inugram.helpers.dialogs.FolderHelper
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessagesController.DialogFilter
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.FiltersSetupActivity
import org.telegram.ui.Stories.recorder.ButtonWithCounterView

class FolderGroupsActivity : SettingsPageActivity() {
    private val create = InuUtils.generateId()
    private val editFolders = InuUtils.generateId()
    private val rowIds = HashMap<Int, Int>()

    override fun getTitle(): CharSequence = getString(R.string.InuFolderGroupsManage)

    override fun onResume() {
        super.onResume()
        listView?.adapter?.update(false)
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        val byId = messagesController.dialogFilters.associateBy { it.id }
        val canCreate = FolderGroups.available(currentAccount, null).size >= 2
        items.add(UItem.asButton(create, R.drawable.msg_add, getString(R.string.InuFolderGroupCreate)).setEnabled(canCreate))
        items.add(UItem.asButton(editFolders, R.drawable.msg_edit, getString(R.string.FilterEditAll)))
        items.add(UItem.asShadow(getString(if (canCreate) R.string.InuFolderGroupsInfo else R.string.InuFolderGroupNeedFolders)))
        for (group in FolderGroups.read(currentAccount)) {
            val names = group.children.mapNotNull { byId[it] }.joinToString(", ") { FolderHelper.getTabInfo(it).first }
            val id = rowIds.getOrPut(group.id) { InuUtils.generateId() }
            items.add(mkTwoLineEntry(id, R.drawable.settings_folders, group.name, names, true).also { it.`object` = group })
        }
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            create -> showInputDialog(this, getString(R.string.InuFolderGroupCreate), hint = getString(R.string.GroupName)) { name ->
                if (name.isBlank()) return@showInputDialog false
                presentFragment(FolderGroupEditor(currentAccount, null, name))
                true
            }
            editFolders -> presentFragment(FiltersSetupActivity().also { it.setCurrentAccount(currentAccount) })
            else -> {
                val group = item.`object` as? FolderGroups.Group ?: return
                presentFragment(FolderGroupEditor(currentAccount, group, group.name))
            }
        }
    }
}

class FolderGroupEditor(account: Int, private val original: FolderGroups.Group?, private var name: String) : SettingsPageActivity() {
    init {
        setCurrentAccount(account)
    }

    private val owner = userConfig.clientUserId
    private val rename = InuUtils.generateId()
    private val delete = InuUtils.generateId()
    private val folders = FolderGroups.available(account, original).associateBy { it.id }
    private val selected = original?.children.orEmpty().filterTo(HashSet()) { it in folders }
    private var order = (original?.children.orEmpty() + folders.keys).distinct().filter { it in folders }
    private val rows = HashMap<Int, MenuOrderRow>()
    private val rowIds = HashMap<Int, Int>()
    private var section = -1
    private lateinit var saveButton: ButtonWithCounterView

    override fun getTitle(): CharSequence = name

    override fun createView(context: Context): View {
        rows.clear()
        val view = super.createView(context)
        saveButton = ButtonWithCounterView(context, true, resourceProvider).setRound().apply {
            setText(getString(R.string.Save), false)
            setOnClickListener { saveGroup() }
        }
        attachStickyButton(view, saveButton)
        updateSaveButton(false)
        listView.setReorderLongPressEnabled(false)
        listView.listenReorder { id, items ->
            if (id != section) return@listenReorder
            val reordered = items.mapNotNull { it.`object` as? Int }
            if (reordered.size == order.size) order = reordered
        }
        listView.allowReorder(true)
        return view
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(UItem.asButton(rename, getString(R.string.GroupName), name))
        items.add(UItem.asShadow(getString(R.string.InuFolderGroupChoose)))
        section = adapter.reorderSectionStart()
        for (id in order) items.add(folderRow(folders.getValue(id)))
        adapter.reorderSectionEnd()
        if (original != null) {
            items.add(UItem.asShadow(null))
            items.add(UItem.asButton(delete, R.drawable.msg_delete, getString(R.string.InuFolderGroupDelete)).red())
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun folderRow(filter: DialogFilter): UItem {
        val row = rows.getOrPut(filter.id) {
            MenuOrderRow(context).apply {
                val info = FolderHelper.getTabInfo(filter)
                bind(info.first, FolderHelper.getTabIcon(info.second))
                setOnReorderTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        val holder = listView.findContainingViewHolder(this) ?: return@setOnReorderTouchListener false
                        listView.itemTouchHelper.startDrag(holder)
                    }
                    false
                }
            }
        }
        row.setChecked(filter.id in selected)
        return UItem.asCustom(row, row.mainHeightDp).also {
            it.id = rowIds.getOrPut(filter.id) { InuUtils.generateId() }
            it.`object` = filter.id
        }
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            rename -> showInputDialog(this, getString(R.string.GroupName), initialText = name, selectAll = true) { value ->
                if (value.isBlank()) return@showInputDialog false
                name = value
                simpleActionBar.setTitle(name)
                listView.adapter.update(true)
                true
            }
            delete -> confirmDelete()
            else -> {
                val id = item.`object` as? Int ?: return
                if (!selected.add(id)) selected.remove(id)
                rows[id]?.setChecked(id in selected)
                updateSaveButton(true)
            }
        }
    }

    private fun updateSaveButton(animated: Boolean) {
        saveButton.setCount(selected.size, animated)
        saveButton.isEnabled = selected.size >= 2
    }

    private fun saveGroup() {
        if (FolderGroups.save(currentAccount, owner, original, name, order.filter { it in selected })) {
            finishFragment()
        } else {
            BulletinFactory.of(this).createErrorBulletin(getString(R.string.InuFolderGroupChanged)).show()
        }
    }

    private fun confirmDelete() {
        val group = original ?: return
        showDialog(AlertDialog.Builder(context, resourceProvider)
            .setTitle(group.name)
            .setMessage(getString(R.string.InuFolderGroupDeleteInfo))
            .setNegativeButton(getString(R.string.Cancel), null)
            .setPositiveButton(getString(R.string.Delete)) { _, _ ->
                FolderGroups.delete(currentAccount, owner, group)
                finishFragment()
            }.create())
    }
}
