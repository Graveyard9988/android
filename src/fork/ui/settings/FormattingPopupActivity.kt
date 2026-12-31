package desu.inugram.ui.settings

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import desu.inugram.InuConfig
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.menu.MenuItemVisibilityHelper
import desu.inugram.ui.FormattingPopupConfig
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class FormattingPopupActivity : SettingsPageActivity() {
    private var entries = InuConfig.FORMATTING_POPUP_ITEMS.value.toMutableList()
    private val rows = HashMap<FormattingPopupConfig.Item, MenuOrderRow>()
    private var reorderSectionId = -1

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuFormattingPopup)

    override fun onResume() {
        super.onResume()
        val latest = InuConfig.FORMATTING_POPUP_ITEMS.value
        if (latest != entries) {
            entries = latest.toMutableList()
            listView?.adapter?.update(true)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun createView(context: Context): View {
        val view = super.createView(context)
        listView.setReorderLongPressEnabled(false)
        listView.listenReorder { id, items ->
            if (id != reorderSectionId) return@listenReorder
            val byItem = entries.associateBy { it.item }
            val newOrder = ArrayList<FormattingPopupConfig.Entry>(items.size)
            for (i in items) {
                val key = i.`object` as? FormattingPopupConfig.Item ?: continue
                val existing = byItem[key] ?: continue
                newOrder.add(existing)
            }
            if (newOrder.size == entries.size) {
                entries = newOrder
                InuConfig.FORMATTING_POPUP_ITEMS.value = entries
            }
        }
        listView.allowReorder(true)
        return view
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(
            UItem.asCheck(TOGGLE_TEXT, LocaleController.getString(R.string.InuFormattingPopupText))
                .setChecked(InuConfig.FORMATTING_POPUP_TEXT.value)
        )
        items.add(UItem.asShadow(null))
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuFormattingPopupItemsInfo)))
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuFormattingPopupItems)))
        reorderSectionId = adapter.reorderSectionStart()
        val ctx = context
        for (entry in entries) {
            val label = LocaleController.getString(entry.item.labelRes)
            val id = ITEM_BASE + entry.item.ordinal
            if (ctx != null) {
                val row = rows.getOrPut(entry.item) {
                    MenuOrderRow(ctx).apply {
                        bind(label, entry.item.iconRes, R.drawable.msg_list)
                        setOnReorderTouchListener { _, event ->
                            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                                val holder = listView.findContainingViewHolder(this) ?: return@setOnReorderTouchListener false
                                listView.itemTouchHelper.startDrag(holder)
                            }
                            false
                        }
                    }
                }
                row.setChecked(entry.enabled)
                items.add(UItem.asCustom(row, row.mainHeightDp).also {
                    it.id = id
                    it.`object` = entry.item
                })
            } else {
                items.add(UItem.asCheck(id, label).setChecked(entry.enabled).also { it.`object` = entry.item })
            }
        }
        adapter.reorderSectionEnd()
        items.add(UItem.asShadow(null))

        items.add(
            UItem.asButton(
                BUTTON_RESET,
                R.drawable.msg_reset,
                LocaleController.getString(R.string.InuFormattingPopupReset)
            )
        )
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            TOGGLE_TEXT -> {
                InuConfig.FORMATTING_POPUP_TEXT.toggle()
                listView.adapter.update(true)
            }

            BUTTON_RESET -> {
                InuConfig.FORMATTING_POPUP_ITEMS.resetToDefault()
                entries = FormattingPopupConfig.DEFAULT.toMutableList()
                listView.adapter.update(true)
            }

            else -> {
                val key = item.`object` as? FormattingPopupConfig.Item ?: return
                val idx = entries.indexOfFirst { it.item == key }
                if (idx < 0) return
                val enabled = !entries[idx].enabled
                entries[idx] = entries[idx].copy(enabled = enabled)
                MenuItemVisibilityHelper.setVisible("${InuConfig.FORMATTING_POPUP_ITEMS.key}:${key.key}", enabled)
                rows[key]?.setChecked(enabled)
            }
        }
    }

    companion object {
        private val BUTTON_RESET = InuUtils.generateId()
        private val TOGGLE_TEXT = InuUtils.generateId()
        private const val ITEM_BASE = 10000
    }
}
