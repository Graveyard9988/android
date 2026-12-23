package desu.inugram.ui.settings

import android.view.View
import androidx.core.content.edit
import desu.inugram.InuConfig
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.dialogs.MainTabsHelper
import desu.inugram.helpers.menu.MainTabsMenuConfig.Item
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import desu.inugram.ui.ChipsRow

internal object BottomTabsSettings {
    private enum class Style(val label: Int) {
        TELEGRAM(R.string.InuBottomTabsStyleTelegram),
        FLOATING(R.string.InuBottomTabsV2),
        MATERIAL(R.string.InuMaterial3),
        IOS(R.string.InuBottomTabsStyleIos),
        NONE(R.string.InuBottomTabsStyleNone),
    }

    private enum class SearchPlace(val label: Int, val separate: Boolean, val hideTop: Boolean) {
        TOP(R.string.InuBottomTabsSearchTop, false, false),
        SIDE(R.string.InuBottomTabsSearchSide, true, true),
        BOTH(R.string.InuBottomTabsSearchBoth, true, false),
        NOWHERE(R.string.InuBottomTabsSearchNone, false, true),
    }

    private val previewId = InuUtils.generateId()
    private val orderRowsId = InuUtils.generateId()
    private val styleChipsId = InuUtils.generateId()
    private val searchChipsId = InuUtils.generateId()

    fun orderRows(page: SchemaPageActivity): BottomTabsOrderRows =
        page.remember(orderRowsId) { BottomTabsOrderRows(page) }

    private val style: Style
        get() = when {
            MainTabsHelper.isV2 -> Style.FLOATING
            MainTabsHelper.isMaterial -> Style.MATERIAL
            MainTabsHelper.isIos -> Style.IOS
            else -> Style.TELEGRAM
        }

    private fun chips(page: SchemaPageActivity, id: Int, key: Int, labels: List<Int>, selected: Int, onSelect: (Int) -> Unit): UItem {
        val row = page.remember(key) { ChipsRow(page.context!!) }
        row.bind(labels.map { getString(it) }, selected, onSelect)
        return UItem(UniversalAdapter.VIEW_TYPE_CUSTOM, true).also {
            it.id = id
            it.view = row
            it.intValue = 52
        }
    }

    fun styleItem(page: SchemaPageActivity, id: Int): UItem {
        val current = if (InuConfig.BOTTOM_TABS_HIDE.value) Style.NONE else style
        return chips(page, id, styleChipsId, Style.entries.map { it.label }, current.ordinal) { selectStyle(page, Style.entries[it]) }
    }

    private fun selectStyle(page: SchemaPageActivity, next: Style) {
        val wasHidden = InuConfig.BOTTOM_TABS_HIDE.value
        if (next == Style.NONE) {
            if (wasHidden) return
            InuConfig.BOTTOM_TABS_HIDE.value = true
        } else {
            val restyled = next != style
            if (!wasHidden && !restyled) return
            InuConfig.prefs.edit {
                InuConfig.BOTTOM_TABS_HIDE.unsafeSet(false, this)
                InuConfig.BOTTOM_TABS_V2.unsafeSet(next == Style.FLOATING, this)
                InuConfig.M3_BOTTOM_TABS.unsafeSet(next == Style.MATERIAL, this)
                InuConfig.IOS_BOTTOM_NAVIGATION_BAR.unsafeSet(next == Style.IOS, this)
            }
            if (restyled) page.showRestart()
        }
        page.refresh()
        if (wasHidden != InuConfig.BOTTOM_TABS_HIDE.value) page.rebuildAll()
    }

    private val searchPlaces: List<SearchPlace>
        get() = if (MainTabsHelper.isMaterial) listOf(SearchPlace.TOP, SearchPlace.NOWHERE) else SearchPlace.entries

    fun searchItem(page: SchemaPageActivity, id: Int): UItem {
        val places = searchPlaces
        val separate = InuConfig.BOTTOM_TABS_SEARCH_SEPARATE.value && !MainTabsHelper.isMaterial
        val hideTop = InuConfig.BOTTOM_TABS_HIDE_TOP_SEARCH.value
        val selected = places.indexOfFirst { it.separate == separate && it.hideTop == hideTop }
        return chips(page, id, searchChipsId, places.map { it.label }, selected) { selectSearch(page, places[it]) }
    }

    private fun selectSearch(page: SchemaPageActivity, next: SearchPlace) {
        val material = MainTabsHelper.isMaterial
        val separateChanges = !material && next.separate != InuConfig.BOTTOM_TABS_SEARCH_SEPARATE.value
        if (!separateChanges && next.hideTop == InuConfig.BOTTOM_TABS_HIDE_TOP_SEARCH.value) return
        InuConfig.prefs.edit {
            if (!material) InuConfig.BOTTOM_TABS_SEARCH_SEPARATE.unsafeSet(next.separate, this)
            InuConfig.BOTTOM_TABS_HIDE_TOP_SEARCH.unsafeSet(next.hideTop, this)
        }
        if (separateChanges && next.separate) MainTabsHelper.setEnabled(Item.SEARCH.index, true)
        changed(page)
    }

    fun tapStyle(page: SchemaPageActivity, x: Float) {
        page.peek<ChipsRow>(styleChipsId)?.tap(x)
    }

    fun tapSearch(page: SchemaPageActivity, x: Float) {
        page.peek<ChipsRow>(searchChipsId)?.tap(x)
    }

    fun previewView(page: SchemaPageActivity): View {
        val preview = page.remember(previewId) {
            MainTabsPreviewCell(page.context!!, page.currentAccount, page.resourceProvider)
        }
        preview.refresh()
        return preview
    }

    fun refreshPreview(page: SchemaPageActivity) {
        page.peek<MainTabsPreviewCell>(previewId)?.refresh()
    }

    fun changed(page: SchemaPageActivity) {
        page.refresh()
        page.showRestart()
    }

    fun resetMainTabs(page: SchemaPageActivity) {
        InuConfig.prefs.edit {
            InuConfig.BOTTOM_TABS_ORDER.unsafeSet(InuConfig.BOTTOM_TABS_ORDER.default, this)
            InuConfig.BOTTOM_TABS_SEARCH_SEPARATE.unsafeSet(false, this)
        }
        changed(page)
    }

    private fun startTabItems() = MainTabsHelper.configuredOrder().filterNot { it.isShortcut }

    fun startTabLabel(): String =
        getString((startTabItems().firstOrNull { it.index == InuConfig.START_TAB.value } ?: Item.CHATS).labelRes)

    fun showStartTab(page: SchemaPageActivity) {
        val context = page.context ?: return
        val items = startTabItems()
        val selected = items.indexOfFirst { it.index == InuConfig.START_TAB.value }
            .takeIf { it >= 0 } ?: items.indexOf(Item.CHATS)
        page.showDialog(
            RadioDialogBuilder(context, page.resourceProvider)
                .setTitle(getString(R.string.InuStartTab))
                .setItems(items.map { RadioDialogBuilder.Item(getString(it.labelRes)) }, selected) { _, which ->
                    InuConfig.START_TAB.value = items[which].index
                    changed(page)
                }.create()
        )
    }
}
