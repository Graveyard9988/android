package desu.inugram.ui.settings

import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.ui.ChipsRow
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

sealed class Row {
    val id: Int = InuUtils.generateId()
    var visible: (() -> Boolean)? = null

    class Toggle(
        val item: InuConfig.BoolItem,
        val titleRes: Int,
        val infoRes: Int,
        val experimental: Boolean,
        val onChange: ((SchemaPageActivity, Boolean) -> Unit)?,
    ) : Row()

    class Choice(
        val item: InuConfig.Item<Int>,
        val titleRes: Int,
        val optionRes: List<Int>,
        val values: IntArray?,
        val onChange: ((SchemaPageActivity) -> Unit)?,
    ) : Row()

    class Link(
        val slug: String,
        val titleRes: Int,
        val icon: Int,
        val value: (() -> CharSequence?)?,
        val badge: (() -> CharSequence?)?,
        val chevron: Boolean,
        val create: () -> SettingsPageActivity,
    ) : Row()

    class Group(
        val slug: String,
        val titleRes: Int,
        val create: (Int) -> ExpandableBoolGroup,
        val infoRes: Int = 0,
        val onChange: ((SchemaPageActivity, List<InuConfig.BoolItem>) -> Unit)? = null,
    ) : Row() {
        val infoId: Int = InuUtils.generateId()
    }

    class Custom(
        val slug: String?,
        val titleRes: Int,
        val build: (SchemaPageActivity, Int) -> UItem,
        val click: (SchemaPageActivity, View) -> Unit,
        val clickAt: ((SchemaPageActivity, View, Float) -> Unit)? = null,
    ) : Row()

    class Reorder(
        val slug: String,
        val titleRes: Int,
        val build: (SchemaPageActivity) -> List<UItem>,
        val save: (SchemaPageActivity, List<UItem>) -> Unit,
    ) : Row()

    class Slider(
        val item: InuConfig.Item<Int>,
        val titleRes: Int,
        val min: Float,
        val max: Float,
        val step: Float,
        val format: (Float) -> String,
        val onReleased: ((SchemaPageActivity) -> Unit)?,
        val onChanged: ((SchemaPageActivity) -> Unit)? = null,
    ) : Row()
}

class Section(
    val headerRes: Int,
    val footerRes: Int,
    val rows: List<Row>,
    val visible: (() -> Boolean)? = null,
    val notice: Boolean = false,
    val tab: Int = 0,
) {
    val id: Int = InuUtils.generateId()
}

class SchemaPreview(
    val heightDp: Int,
    val visible: () -> Boolean,
    val view: (SchemaPageActivity) -> View,
)

class Schema(
    val slug: String,
    val titleRes: Int,
    val iconRes: Int,
    val sections: List<Section>,
    val parentTitleRes: Int = 0,
    val tabs: List<Int> = emptyList(),
    val preview: SchemaPreview? = null,
) {
    val rows: List<Row> = sections.flatMap { it.rows }
    internal val groupRows: List<Row.Group> = rows.filterIsInstance<Row.Group>()
    internal val rowsById: Map<Int, Row> = rows.associateBy { it.id }
    internal val hasReorder: Boolean = rows.any { it is Row.Reorder }

    private fun entry(slug: String, titleRes: Int, id: Int, visible: (() -> Boolean)? = null) =
        SearchRegistry.Entry(slug, titleRes, id, Schemas.LEGACY_ENTRY_SLUGS[slug].orEmpty(), visible)

    val page: SearchRegistry.Page by lazy {
        SearchRegistry.Page(
            slug = slug,
            titleRes = titleRes,
            iconRes = iconRes,
            factory = { SchemaPageActivity(this) },
            aliases = Schemas.LEGACY_PAGE_SLUGS[slug].orEmpty(),
            autoCollect = false,
            parentTitleRes = parentTitleRes,
            entries = rows.mapNotNull { r ->
                when (r) {
                    is Row.Toggle -> entry(r.item.key.replace('_', '-'), r.titleRes, r.id)
                    is Row.Choice -> entry(r.item.key.replace('_', '-'), r.titleRes, r.id)
                    is Row.Group -> entry(r.slug, r.titleRes, r.id)
                    is Row.Custom -> r.slug?.let { entry(it, r.titleRes, r.id) }
                    is Row.Reorder -> entry(r.slug, r.titleRes, r.id)
                    is Row.Slider -> entry(r.item.key.replace('_', '-'), r.titleRes, r.id)
                    is Row.Link -> entry(r.slug, r.titleRes, r.id, r.visible)
                }
            },
        )
    }
}

class SectionBuilder {
    val rows = ArrayList<Row>()

    fun toggle(
        item: InuConfig.BoolItem,
        titleRes: Int,
        infoRes: Int = 0,
        experimental: Boolean = false,
        visible: (() -> Boolean)? = null,
        onChange: ((SchemaPageActivity, Boolean) -> Unit)? = null,
    ) {
        rows.add(Row.Toggle(item, titleRes, infoRes, experimental, onChange).also { it.visible = visible })
    }

    fun choice(
        item: InuConfig.Item<Int>,
        titleRes: Int,
        options: List<Int>,
        values: IntArray? = null,
        visible: (() -> Boolean)? = null,
        onChange: ((SchemaPageActivity) -> Unit)? = null,
    ) {
        rows.add(Row.Choice(item, titleRes, options, values, onChange).also { it.visible = visible })
    }

    fun link(
        titleRes: Int,
        icon: Int = 0,
        value: (() -> CharSequence?)? = null,
        badge: (() -> CharSequence?)? = null,
        visible: (() -> Boolean)? = null,
        slug: String,
        chevron: Boolean = false,
        create: () -> SettingsPageActivity,
    ) {
        rows.add(Row.Link(slug, titleRes, icon, value, badge, chevron, create).also { it.visible = visible })
    }

    fun group(
        slug: String,
        titleRes: Int,
        infoRes: Int = 0,
        onChange: ((SchemaPageActivity, List<InuConfig.BoolItem>) -> Unit)? = null,
        create: (Int) -> ExpandableBoolGroup,
    ) {
        rows.add(Row.Group(slug, titleRes, create, infoRes, onChange))
    }

    fun boolGroup(
        slug: String,
        titleRes: Int,
        vararg options: Pair<Int, InuConfig.BoolItem>,
        infoRes: Int = 0,
        expanded: Boolean = false,
        onChange: ((SchemaPageActivity, List<InuConfig.BoolItem>) -> Unit)? = null,
    ) {
        val opts = options.map { (res, item) -> ExpandableBoolGroup.Option(res, item) }
        group(slug, titleRes, infoRes, onChange) { id ->
            ExpandableBoolGroup(LocaleController.getString(titleRes), opts, sectionId = id).apply {
                if (expanded) this.expanded = true
            }
        }
    }

    fun button(
        slug: String?,
        titleRes: Int,
        icon: Int = 0,
        visible: (() -> Boolean)? = null,
        red: Boolean = false,
        enabled: Boolean = true,
        value: (SchemaPageActivity) -> CharSequence? = { null },
        click: (SchemaPageActivity, View) -> Unit = { _, _ -> },
    ) {
        custom(
            slug = slug,
            titleRes = titleRes,
            visible = visible,
            build = { page, id ->
                val title = LocaleController.getString(titleRes)
                val v = value(page)
                val item = when {
                    icon != 0 && v != null -> UItem.asButton(id, icon, title, v)
                    icon != 0 -> UItem.asButton(id, icon, title)
                    v != null -> UItem.asButton(id, title, v)
                    else -> UItem.asButton(id, title)
                }
                if (red) item.red = true
                if (!enabled) item.setEnabled(false)
                item
            },
            click = click,
        )
    }

    fun splitCheck(
        slug: String,
        titleRes: Int,
        infoRes: Int,
        item: InuConfig.BoolItem,
        open: () -> SettingsPageActivity,
    ) {
        custom(
            slug = slug,
            titleRes = titleRes,
            build = { page, id -> page.splitCheck(id, titleRes, infoRes, item.value) },
            clickAt = { page, view, x ->
                if (view.isSettingsSwitchClick(x)) view.updateSettingsCheck(item.toggle())
                else page.presentFragment(open())
            },
        )
    }

    fun custom(
        slug: String?,
        titleRes: Int,
        visible: (() -> Boolean)? = null,
        build: (SchemaPageActivity, Int) -> UItem,
        click: (SchemaPageActivity, View) -> Unit = { _, _ -> },
        clickAt: ((SchemaPageActivity, View, Float) -> Unit)? = null,
    ) {
        rows.add(Row.Custom(slug, titleRes, build, click, clickAt).also { it.visible = visible })
    }

    fun slider(
        item: InuConfig.Item<Int>,
        titleRes: Int,
        min: Float,
        max: Float,
        step: Float = 1f,
        format: (Float) -> String = { it.toInt().toString() },
        visible: (() -> Boolean)? = null,
        onReleased: ((SchemaPageActivity) -> Unit)? = null,
        onChanged: ((SchemaPageActivity) -> Unit)? = null,
    ) {
        rows.add(Row.Slider(item, titleRes, min, max, step, format, onReleased, onChanged).also { it.visible = visible })
    }

    fun reorder(
        slug: String,
        titleRes: Int,
        build: (SchemaPageActivity) -> List<UItem>,
        save: (SchemaPageActivity, List<UItem>) -> Unit,
    ) {
        rows.add(Row.Reorder(slug, titleRes, build, save))
    }
}

class SchemaBuilder {
    val sections = ArrayList<Section>()
    val tabs = ArrayList<Int>()
    var preview: SchemaPreview? = null
    private var tab = 0

    fun preview(heightDp: Int, visible: () -> Boolean = { true }, view: (SchemaPageActivity) -> View) {
        preview = SchemaPreview(heightDp, visible, view)
    }

    fun tab(titleRes: Int, build: SchemaBuilder.() -> Unit) {
        tab = tabs.size
        tabs.add(titleRes)
        build()
    }

    fun section(
        headerRes: Int = 0,
        footerRes: Int = 0,
        visible: (() -> Boolean)? = null,
        build: SectionBuilder.() -> Unit,
    ) {
        sections.add(Section(headerRes, footerRes, SectionBuilder().apply(build).rows, visible, tab = tab))
    }

    fun notice(textRes: Int, visible: (() -> Boolean)? = null) {
        sections.add(Section(0, textRes, emptyList(), visible, notice = true, tab = tab))
    }
}

private const val TABS_HEIGHT_DP = 52

fun schema(slug: String, titleRes: Int, iconRes: Int, parentTitleRes: Int = 0, build: SchemaBuilder.() -> Unit): Schema {
    val builder = SchemaBuilder().apply(build)
    return Schema(slug, titleRes, iconRes, builder.sections, parentTitleRes, builder.tabs, builder.preview)
}

class SchemaPageActivity(val schema: Schema = Schemas.CHATS) : SettingsPageActivity() {
    private val reorderSections = mutableListOf<Row.Reorder>()
    private val groups = HashMap<Int, ExpandableBoolGroup>().also { map ->
        schema.groupRows.forEach { map[it.id] = it.create(it.id) }
    }

    fun notifyAllAccounts(id: Int) = postNotificationForAllAccounts(id)

    override val expandableGroups: List<ExpandableBoolGroup> get() = groups.values.toList()

    private var currentTab = 0
    private var header: LinearLayout? = null
    private var tabsRow: ChipsRow? = null
    private var restartPending = false

    override fun withHighlight(itemId: Int): SettingsPageActivity {
        schema.sections.firstOrNull { section -> section.rows.any { it.id == itemId } }?.let { currentTab = it.tab }
        return super.withHighlight(itemId)
    }

    override fun getTitle(): CharSequence = LocaleController.getString(schema.titleRes)

    override fun createView(context: Context): View = super.createView(context).also {
        if (schema.hasReorder) {
            listView.allowReorder(true)
            listView.setReorderLongPressEnabled(true)
            listView.listenReorder { index, items -> reorderSections.getOrNull(index)?.save?.invoke(this, items) }
        }
        if (schema.preview != null || schema.tabs.isNotEmpty()) attachHeader(it as FrameLayout)
    }

    private fun attachHeader(root: FrameLayout) {
        val context = root.context
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray))
            isClickable = true
        }
        schema.preview?.let { preview ->
            val view = preview.view(this)
            (view.parent as? ViewGroup)?.removeView(view)
            FrameLayout(context).apply {
                background = Theme.createRoundRectDrawable(AndroidUtilities.dp(16f), Theme.getColor(Theme.key_windowBackgroundWhite))
                addView(view, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT))
                column.addView(this, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, preview.heightDp, 12f, 8f, 12f, 0f))
            }
        }
        tabsRow = if (schema.tabs.isEmpty()) null else ChipsRow(context).also { row ->
            row.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray))
            column.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, TABS_HEIGHT_DP))
            bindTabs(row)
        }
        header = column
        root.addView(column, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP))
        updateHeader()
        updateListPadding()
    }

    private fun bindTabs(row: ChipsRow) {
        row.bind(schema.tabs.map { LocaleController.getString(it) }, currentTab) { which ->
            if (which == currentTab) return@bind
            currentTab = which
            bindTabs(row)
            refresh()
            listView.layoutManager.scrollToPositionWithOffset(0, 0)
        }
    }

    private val headerVisible: Boolean get() = schema.preview?.visible?.invoke() != false

    private fun updateHeader() {
        val column = header ?: return
        val visibility = if (headerVisible) View.VISIBLE else View.GONE
        if (!headerVisible && currentTab != 0) {
            currentTab = 0
            tabsRow?.let { bindTabs(it) }
        }
        if (column.visibility != visibility) {
            column.visibility = visibility
            updateListPadding()
        }
        schema.preview?.view?.invoke(this)
    }

    override fun getListExtraTopPadding(): Int {
        if (header == null || !headerVisible) return 0
        val preview = schema.preview?.let { AndroidUtilities.dp(it.heightDp + 8f) } ?: 0
        return preview + if (schema.tabs.isEmpty()) 0 else AndroidUtilities.dp(TABS_HEIGHT_DP.toFloat())
    }

    override fun onHeaderTopChanged(top: Int) {
        val column = header ?: return
        val params = column.layoutParams as FrameLayout.LayoutParams
        if (params.topMargin == top) return
        params.topMargin = top
        column.layoutParams = params
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    fun refresh() {
        listView?.adapter?.update(true)
    }

    // entiny: tabbed pages ask for a restart once, on the way out, instead of after every tap
    fun showRestart() {
        if (schema.tabs.isEmpty()) showRestartBulletin() else restartPending = true
    }

    override fun onFragmentDestroy() {
        super.onFragmentDestroy()
        if (restartPending) showRestartBulletinOnExit()
        restartPending = false
    }

    fun rebuildSoft() = softRebuild()

    private fun groupInfo(row: Row.Group): UItem {
        val view = remember(row.infoId) {
            TextView(context).apply {
                text = LocaleController.getString(row.infoRes)
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
                setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
                setPadding(AndroidUtilities.dp(22f), AndroidUtilities.dp(6f), AndroidUtilities.dp(22f), AndroidUtilities.dp(12f))
                layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT)
            }
        }
        return UItem.asCustom(row.infoId, view)
    }

    fun twoLineCheck(id: Int, titleRes: Int, infoRes: Int, checked: Boolean, experimental: Boolean): UItem =
        mkTwoLineCheckItem(id, titleRes, infoRes, checked, experimental)

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> peek(key: Int): T? = remembered[key] as T?

    fun splitCheck(id: Int, titleRes: Int, infoRes: Int, checked: Boolean): UItem = mkSplitCheckItem(id, titleRes, infoRes, checked)

    private val sliders = HashMap<Int, SliderCell>()
    private val remembered = HashMap<Int, Any>()

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> remember(key: Int, create: () -> T): T = remembered.getOrPut(key, create) as T

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        reorderSections.clear()
        updateHeader()
        for (section in schema.sections) {
            if (schema.tabs.isNotEmpty() && section.tab != currentTab) continue
            if (section.visible?.invoke() == false) continue
            val rows = section.rows.filter { it.visible?.invoke() != false }
            if (rows.isEmpty() && !section.notice) continue
            if (section.headerRes != 0) {
                items.add(UItem.asHeader(section.id, LocaleController.getString(section.headerRes)))
            }
            for (row in rows) addRow(items, adapter, row)
            val footer = if (section.footerRes != 0) LocaleController.getString(section.footerRes) else null
            items.add(UItem.asShadow(footer))
        }
    }

    private fun addRow(items: ArrayList<UItem>, adapter: UniversalAdapter, row: Row) {
        when (row) {
            is Row.Toggle -> items.add(
                mkTwoLineCheckItem(row.id, row.titleRes, row.infoRes, row.item.value, row.experimental, slug = row.item.key.replace('_', '-'))
            )

            is Row.Choice -> items.add(
                ButtonCellFactory.setting(
                    row.id,
                    LocaleController.getString(row.titleRes),
                    LocaleController.getString(row.optionRes[choiceIndex(row)]),
                )
            )

            is Row.Link -> items.add(
                when {
                    row.icon != 0 -> {
                        val title = SettingsBadge.title(LocaleController.getString(row.titleRes), slug = row.slug)
                        val value = row.value?.invoke()
                        if (value != null) mkTwoLineEntry(row.id, row.icon, title, value, chevron = row.chevron) else mkSubPageButton(row.id, row.icon, title)
                    }
                    else -> {
                        val title = SettingsBadge.title(LocaleController.getString(row.titleRes), slug = row.slug, detail = row.badge?.invoke())
                        mkSubPageButton(
                            row.id,
                            title,
                            row.value?.invoke(),
                        )
                    }
                }
            )

            is Row.Group -> groups[row.id]?.addTo(items, if (row.infoRes != 0) groupInfo(row) else null) { changed ->
                row.onChange?.invoke(this, changed.map { it.config })
                refresh()
            }
            is Row.Custom -> items.add(row.build(this, row.id))
            is Row.Reorder -> {
                items.add(UItem.asHeader(row.id, LocaleController.getString(row.titleRes)))
                val entries = row.build(this)
                if (entries.isNotEmpty()) {
                    reorderSections.add(row)
                    adapter.reorderSectionStart()
                    items.addAll(entries)
                    adapter.reorderSectionEnd()
                }
            }
            is Row.Slider -> {
                val cell = sliders.getOrPut(row.id) {
                    SliderCell(
                        context,
                        min = row.min,
                        max = row.max,
                        defaultValue = row.item.default.toFloat(),
                        initialValue = row.item.value.toFloat(),
                        step = row.step,
                        title = SettingsBadge.title(LocaleController.getString(row.titleRes), slug = row.item.key.replace('_', '-')),
                        format = row.format,
                        onChanged = {
                            row.item.value = it.toInt()
                            row.onChanged?.invoke(this)
                        },
                        onReleased = row.onReleased?.let { f -> { _: Float -> f(this) } },
                    )
                }
                cell.updateColors()
                items.add(UItem.asCustom(row.id, cell))
            }
        }
    }

    private fun choiceIndex(row: Row.Choice): Int {
        val raw = row.values?.indexOf(row.item.value) ?: row.item.value
        return raw.coerceIn(0, row.optionRes.size - 1)
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        for (row in schema.groupRows) {
            val group = groups[row.id] ?: continue
            if (group.handleClick(item, view) { opt ->
                    if (opt != null) row.onChange?.invoke(this, listOf(opt.config))
                    refresh()
                }) return
        }
        val row = schema.rowsById[item.id] ?: return
        when (row) {
            is Row.Toggle -> {
                val new = row.item.toggle()
                item.checked = new
                view.updateSettingsCheck(new)
                row.onChange?.invoke(this, new)
            }

            is Row.Choice -> RadioItemOptions.show(
                this, view,
                row.optionRes.map { LocaleController.getString(it) },
                choiceIndex(row),
            ) { which ->
                row.item.value = row.values?.get(which) ?: which
                row.onChange?.invoke(this)
            }

            is Row.Link -> presentFragment(row.create())
            is Row.Custom -> if (row.clickAt != null) row.clickAt.invoke(this, view, x) else row.click(this, view)
            is Row.Slider -> Unit
            is Row.Group -> Unit
            is Row.Reorder -> Unit
        }
    }
}
