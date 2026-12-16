package desu.inugram.ui.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import desu.inugram.helpers.pillstack.PillRegistry
import desu.inugram.helpers.pillstack.PluginPills
import desu.inugram.helpers.pillstack.custom.CustomPills
import desu.inugram.helpers.pillstack.custom.PillSpec
import desu.inugram.helpers.pillstack.custom.PillStyle
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.messenger.LocaleController.getString
import android.view.View
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.pillstack.PillStackLayout
import desu.inugram.helpers.pillstack.PillType
import desu.inugram.helpers.pillstack.RateInstances
import desu.inugram.helpers.pillstack.WeatherLocationHelper
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.TextCell
import org.telegram.ui.Cells.TextCheckCell
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.IconBackgroundColors
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

// entiny: top-level Pill Stack settings -- master toggle, infinite scroll, visible-at-once, active/hidden pills, weather location.
class PillStackSettingsActivity : SettingsPageActivity() {

    private var preview: PillStackPreview? = null
    private var groups = emptyList<List<Int>>()
    private val reload: () -> Unit = { listView?.adapter?.update(true) }

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuPillStack)

    override fun createView(context: Context): View {
        preview = PillStackPreview(context, resourceProvider)
        val view = super.createView(context)
        listView.setReorderLongPressEnabled(true)
        listView.listenReorder { _, items -> applyReorder(items) }
        listView.allowReorder(true)
        return view
    }

    private fun applyReorder(items: List<UItem>) {
        val newOrder = items.mapNotNull { (it.`object` as? PillMeta)?.id }
        val currentActive = PillStackLayout.getActivePills()
        val visible = currentActive.filter(PillRegistry::available)
        if (visible.size == newOrder.size && visible.containsAll(newOrder)) {
            val next = newOrder.iterator()
            val order = currentActive.map { if (PillRegistry.available(it)) next.next() else it }
            PillStackLayout.saveLayout(order, PillStackLayout.getHiddenPills())
            listView?.post { reload() }
        }
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(
            UItem.asRippleCheck(TOGGLE_MASTER, LocaleController.getString(R.string.Enable))
                .setChecked(InuConfig.PILL_STACK_ENABLED.value)
        )
        items.add(UItem.asShadow(null))
        if (!InuConfig.PILL_STACK_ENABLED.value) {
            return
        }

        groups = PillStackLayout.buckets()
        if (groups.any { it.isNotEmpty() }) preview?.let {
            it.update(groups)
            items.add(UItem.asCustom(it, 72))
        }
        items.add(UItem.asButton(BUTTON_CREATE, R.drawable.msg_add, getString(R.string.InuPillCreate)).apply { accent = true })
        items.add(UItem.asButton(BUTTON_GALLERY, R.drawable.msg2_folder, getString(R.string.InuPillGallery)))
        items.add(UItem.asButton(BUTTON_IMPORT, R.drawable.msg_download, getString(R.string.InuPillImport)))
        items.add(UItem.asButton(BUTTON_LIVE, R.drawable.entiny_activity, getString(R.string.InuPillLive)))
        items.add(UItem.asShadow(null))
        val rotation = InuConfig.PILL_STACK_ROTATE.value
        items.add(UItem.asButton(BUTTON_ROTATE, getString(R.string.InuPillRotate), rotateLabel(rotation)))
        items.add(UItem.asButton(BUTTON_COMPACT, getString(R.string.InuPillCompact),
            getString(MODES[InuConfig.PILL_STACK_COMPACT.value.coerceIn(0, 2)])))
        items.add(UItem.asCheck(TOGGLE_OVERVIEW, getString(R.string.InuPillOverview))
            .setChecked(InuConfig.PILL_STACK_OVERVIEW.value))
        items.add(
            UItem.asCheck(
                TOGGLE_INFINITE_SCROLL,
                LocaleController.getString(R.string.InuPillStackInfiniteScrolling)
            ).setChecked(InuConfig.PILL_STACK_INFINITE_SCROLL.value)
        )
        items.add(mkTwoLineCheckItem(TOGGLE_PROXY_COUNTRY, R.string.InuPillStackProxyCountry, R.string.InuPillStackProxyCountryInfo, InuConfig.PILL_STACK_PROXY_COUNTRY.value))

        items.add(
            mkTwoLineCheckItem(
                TOGGLE_IN_HEADER,
                R.string.InuPillStackInHeader,
                R.string.InuPillStackInHeaderInfo,
                InuConfig.PILL_STACK_IN_HEADER.value,
            )
        )
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuPillStackVisibleCount)))
        items.add(
            UItem.asSlideView(
                arrayOf("1", "2", "3"),
                (InuConfig.PILL_STACK_VISIBLE_COUNT.value - 1).coerceIn(0, 2)
            ) { which ->
                if (InuConfig.PILL_STACK_VISIBLE_COUNT.value != which + 1) {
                    InuConfig.PILL_STACK_VISIBLE_COUNT.value = which + 1
                    listView?.post { reload() }
                }
            }
        )
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuPillStackActivePills)))
        val active = PillRegistry.activePillIds()
        if (active.isEmpty()) {
            items.add(createEmptyItem(ID_ACTIVE_EMPTY))
        } else {
            adapter.reorderSectionStart()
            for (i in active.indices) {
                items.add(buildPillRow(active[i], isActive = true, divider = i != active.size - 1))
            }
            adapter.reorderSectionEnd()
        }
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuPillStackHiddenPills)))
        val hidden = PillStackLayout.getHiddenPills().filter(PillRegistry::available)
        val canAddRate = RateInstances.canAddMore()
        if (hidden.isEmpty() && !canAddRate) {
            items.add(createEmptyItem(ID_HIDDEN_EMPTY))
        } else {
            for (i in hidden.indices) {
                items.add(buildPillRow(hidden[i], isActive = false, divider = i != hidden.size - 1 || canAddRate))
            }
            if (canAddRate) {
                val addRateItem = UItem.asButton(
                    BUTTON_ADD_RATE,
                    R.drawable.msg_add,
                    LocaleController.getString(R.string.InuPillStackAddRate)
                )
                addRateItem.accent = true
                items.add(addRateItem)
            }
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuPillStackPillsSettingsInfo)))

        if (active.contains(PillType.WEATHER.id)) {
            val weatherItem = UItem.asButton(
                BUTTON_WEATHER_LOCATION,
                R.drawable.entiny_cloud,
                LocaleController.getString(R.string.InuPillStackWeather),
                WeatherLocationHelper.label()
            )
            weatherItem.bind = Utilities.Callback { view ->
                val cell = view as? TextCell ?: return@Callback
                cell.imageLeft = 16
                cell.offsetFromImage = 65
                cell.setColors(Theme.key_windowBackgroundWhiteBlueIcon, Theme.key_windowBackgroundWhiteBlackText)
            }
            items.add(weatherItem)
            items.add(UItem.asShadow(null))
        }

        val resetItem = UItem.asButton(
            BUTTON_RESET,
            R.drawable.msg_reset,
            LocaleController.getString(R.string.InuPillStackReset)
        )
        resetItem.red = true
        items.add(resetItem)
        items.add(UItem.asShadow(SHADOW_END, null))
    }

    private fun createEmptyItem(id: Int): UItem {
        val item = UItem.asButton(id, LocaleController.getString(R.string.InuPillStackListEmpty))
        item.enabled = false
        item.bind = Utilities.Callback { view ->
            val cell = view as? TextCell ?: return@Callback
            cell.setText(LocaleController.getString(R.string.InuPillStackListEmpty), false)
            cell.setColors(Theme.key_windowBackgroundWhiteGrayText, Theme.key_windowBackgroundWhiteGrayText)
        }
        return item
    }

    private fun buildPillRow(pillId: Int, isActive: Boolean, divider: Boolean): UItem {
        val meta = getPillMeta(pillId) ?: return UItem.asButton(0, "")
        val rowId = if (isActive) ACTIVE_ITEM_BASE + pillId else HIDDEN_ITEM_BASE + pillId
        val slot = groups.indexOfFirst { pillId in it }
        val value = if (slot < 0) "" else {
            val name = if (groups.size > 1) slotLabel(slot) else ""
            if (PillStackLayout.pinned(groups[slot]) == pillId) "📌 $name" else name
        }
        val item = UItem.asButton(rowId, meta.name, value)
        item.`object` = meta
        item.bind = Utilities.Callback { view ->
            val cell = view as? TextCell ?: return@Callback
            cell.setTextAndValueAndColorfulIcon(
                meta.name,
                value,
                false,
                meta.iconRes,
                meta.colorTop,
                meta.colorBottom,
                divider,
            )
            cell.imageLeft = 16
            cell.offsetFromImage = 65
        }
        return item
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when {
            item.id == TOGGLE_MASTER -> {
                val new = InuConfig.PILL_STACK_ENABLED.toggle()
                if (!new) desu.inugram.helpers.pillstack.custom.PillRequest.clear()
                (view as? TextCheckCell)?.apply {
                    setChecked(new)
                    setBackgroundColorAnimated(
                        new,
                        Theme.getColor(if (new) Theme.key_windowBackgroundChecked else Theme.key_windowBackgroundUnchecked),
                    )
                }
                listView?.adapter?.update(true)
            }

            item.id == BUTTON_CREATE || item.id == BUTTON_GALLERY || item.id == BUTTON_IMPORT -> {
                if (!CustomPills.canAdd()) {
                    BulletinFactory.of(this).createErrorBulletin(getString(R.string.InuPillLimit)).show()
                } else when (item.id) {
                    BUTTON_CREATE -> presentFragment(PillEditorActivity(PillSpec()))
                    BUTTON_GALLERY -> presentFragment(PillGalleryActivity())
                    else -> PillFiles.open(this)
                }
            }
            item.id == BUTTON_LIVE -> presentFragment(PillLiveSettingsActivity())
            item.id == BUTTON_ROTATE -> choose(R.string.InuPillRotate, ROTATIONS.map(::rotateLabel)) {
                InuConfig.PILL_STACK_ROTATE.value = ROTATIONS[it]
            }
            item.id == BUTTON_COMPACT -> choose(R.string.InuPillCompact, MODES.map { getString(it) }) {
                InuConfig.PILL_STACK_COMPACT.value = it
            }
            item.id == TOGGLE_OVERVIEW -> setCellChecked(view, InuConfig.PILL_STACK_OVERVIEW.toggle())
            item.id == TOGGLE_IN_HEADER -> {
                val new = InuConfig.PILL_STACK_IN_HEADER.toggle()
                view.updateSettingsCheck(new)
            }

            item.id == TOGGLE_INFINITE_SCROLL -> {
                val new = InuConfig.PILL_STACK_INFINITE_SCROLL.toggle()
                setCellChecked(view, new)
            }

            item.id == TOGGLE_PROXY_COUNTRY -> {
                val new = InuConfig.PILL_STACK_PROXY_COUNTRY.toggle()
                setCellChecked(view, new)
            }

            item.`object` is PillMeta && item.id < HIDDEN_ITEM_BASE -> {
                val meta = item.`object` as PillMeta
                showOptions(meta, view, true)
            }

            item.`object` is PillMeta -> {
                val pillId = (item.`object` as PillMeta).id
                PillStackLayout.setPillActive(pillId, true)
                listView?.adapter?.update(true)
            }

            item.id == BUTTON_ADD_RATE -> presentFragment(RatePairEditActivity())

            item.id == BUTTON_WEATHER_LOCATION -> presentFragment(WeatherLocationActivity())

            item.id == BUTTON_RESET -> {
                PillStackLayout.resetLayout()
                listView?.adapter?.update(true)
                BulletinFactory.of(this).createSimpleBulletin(
                    R.raw.done,
                    LocaleController.getString(R.string.InuPillStackResetDone)
                ).show()
            }
        }
    }

    override fun onLongClick(item: UItem, view: View, position: Int, x: Float, y: Float): Boolean {
        val meta = item.`object` as? PillMeta ?: return super.onLongClick(item, view, position, x, y)
        if (item.id in ACTIVE_ITEM_BASE until HIDDEN_ITEM_BASE) return false
        showOptions(meta, view, false)
        return true
    }

    private fun showOptions(meta: PillMeta, view: View, active: Boolean) {
        val id = meta.id
        val opts = ItemOptions.makeOptions(this, view)
        if (active) {
            val group = groups.firstOrNull { id in it } ?: return
            val pinned = PillStackLayout.pinned(group) == id
            opts.add(if (pinned) R.drawable.msg_unpin else R.drawable.msg_pin,
                getString(if (pinned) R.string.StoriesAlbumMenuUnpin else R.string.StoriesAlbumMenuPin)) {
                PillStackLayout.togglePin(id)
                reload()
            }
            if (groups.size > 1) opts.add(R.drawable.msg2_folder, getString(R.string.InuPillMove)) {
                choose(R.string.InuPillMove, listOf(getString(R.string.DistanceUnitsAutomatic)) + groups.indices.map(::slotLabel)) {
                    PillStackLayout.assign(id, (it - 1).takeIf { slot -> slot >= 0 })
                }
            }
        }
        if (meta.isRate) opts.add(R.drawable.msg_edit, getString(R.string.Edit)) {
            presentFragment(RatePairEditActivity(id))
        }
        CustomPills.get(id)?.let { spec ->
            opts.add(R.drawable.msg_edit, getString(R.string.Edit)) { presentFragment(PillEditorActivity(spec)) }
        }
        opts.add(if (active) R.drawable.entiny_eye_off else R.drawable.entiny_eye,
            getString(if (active) R.string.InuHideMessage else R.string.InuStickerTimeModeShow)) {
            PillStackLayout.setPillActive(id, !active)
            reload()
        }
        if (meta.isRate) opts.add(R.drawable.msg_delete, getString(R.string.Delete), true) {
            val act = parentActivity ?: return@add
            AlertDialog.Builder(act, resourceProvider).setTitle(getString(R.string.InuPillStackRemoveRate))
                .setPositiveButton(getString(R.string.Delete)) { _, _ -> RateInstances.remove(id); reload() }
                .setNegativeButton(getString(R.string.Cancel), null).show()
        }
        opts.show()
    }

    private fun rotateLabel(seconds: Int) =
        if (seconds <= 0) getString(R.string.InuTypingSpoofOff) else LocaleController.formatTTLString(seconds)

    private fun slotLabel(slot: Int) = LocaleController.formatString(R.string.InuPillSlot, slot + 1)

    private fun choose(title: Int, labels: List<String>, select: (Int) -> Unit) {
        val ctx = parentActivity ?: return
        showDialog(AlertDialog.Builder(ctx, resourceProvider).setTitle(getString(title))
            .setItems(labels.toTypedArray()) { _, index -> select(index); reload() }.create())
    }

    override fun onActivityResultFragment(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != PillFiles.IMPORT) return super.onActivityResultFragment(requestCode, resultCode, data)
        if (resultCode == Activity.RESULT_OK) data?.data?.let { PillFiles.read(this, it) }
    }

    override fun onResume() {
        super.onResume()
        PluginPills.listeners.add(reload)
        reload()
    }

    override fun onPause() {
        PluginPills.listeners.remove(reload)
        super.onPause()
    }

    data class PillMeta(
        val id: Int,
        val name: String,
        val iconRes: Int,
        val colorTop: Int,
        val colorBottom: Int,
        val isRate: Boolean,
    )

    private fun getPillMeta(id: Int): PillMeta? {
        if (id >= 1000) {
            val spec = CustomPills.get(id)
            val title = PillRegistry.title(id) ?: return null
            val icon = PillRegistry.getIconRes(id) ?: return null
            val color = spec?.let { PillStyle.color(it.color) }
            return PillMeta(id, title, icon, color ?: IconBackgroundColors.BLUE.top, color ?: IconBackgroundColors.BLUE.bottom, false)
        }
        if (id < RateInstances.FIRST_ID) {
            val type = PillType.entries.find { it.id == id } ?: return null
            val colors = when (type) {
                PillType.CACHE -> IconBackgroundColors.BLUE_DEEP
                PillType.PROXY -> IconBackgroundColors.GREEN
                PillType.NET_SPEED -> IconBackgroundColors.BLUE
                PillType.RAM -> IconBackgroundColors.CYAN
                PillType.DC_PING -> IconBackgroundColors.GREEN
                PillType.GHOST -> IconBackgroundColors.PURPLE
                PillType.WEATHER -> IconBackgroundColors.BLUE_ALT
                PillType.CLOCK -> IconBackgroundColors.ORANGE
                PillType.BATTERY -> IconBackgroundColors.GREEN
                PillType.STORAGE -> IconBackgroundColors.BLUE_DEEP
                PillType.LAST_SEEN -> IconBackgroundColors.PURPLE
            }
            return PillMeta(
                id = id,
                name = LocaleController.getString(type.labelRes),
                iconRes = type.iconRes,
                colorTop = colors.top,
                colorBottom = colors.bottom,
                isRate = false,
            )
        } else {
            val rate = RateInstances.get(id) ?: return null
            return PillMeta(
                id = id,
                name = RateInstances.getLabel(rate).toString(),
                iconRes = RateInstances.getBaseIcon(rate.from),
                colorTop = RateInstances.getBaseColorTop(rate.from),
                colorBottom = RateInstances.getBaseColorBottom(rate.from),
                isRate = true,
            )
        }
    }

    companion object {
        private val MODES = listOf(R.string.DistanceUnitsAutomatic, R.string.InuForwardHeaderModeIcon, R.string.InuPillValue)
        private val ROTATIONS = listOf(0, 3, 5, 10, 15, 30, 60, 300)
        private val BUTTON_CREATE = InuUtils.generateId()
        private val BUTTON_GALLERY = InuUtils.generateId()
        private val BUTTON_IMPORT = InuUtils.generateId()
        private val BUTTON_LIVE = InuUtils.generateId()
        private val BUTTON_ROTATE = InuUtils.generateId()
        private val BUTTON_COMPACT = InuUtils.generateId()
        private val TOGGLE_OVERVIEW = InuUtils.generateId()
        private val TOGGLE_MASTER = InuUtils.generateId()
        private val TOGGLE_INFINITE_SCROLL = InuUtils.generateId()
        private val TOGGLE_PROXY_COUNTRY = InuUtils.generateId()
        private val TOGGLE_IN_HEADER = InuUtils.generateId()
        private val ID_ACTIVE_EMPTY = InuUtils.generateId()
        private val ID_HIDDEN_EMPTY = InuUtils.generateId()
        private val BUTTON_WEATHER_LOCATION = InuUtils.generateId()
        private val BUTTON_ADD_RATE = InuUtils.generateId()
        private val BUTTON_RESET = InuUtils.generateId()
        private val SHADOW_END = InuUtils.generateId()

        private const val ACTIVE_ITEM_BASE = 10_000
        private const val HIDDEN_ITEM_BASE = 50_000

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "pill-stack",
            titleRes = R.string.InuPillStack,
            iconRes = R.drawable.outline_search_1_24,
            factory = ::PillStackSettingsActivity,
            autoCollect = false,
            parentTitleRes = R.string.InuRootInterface,
            entries = listOf(
                SearchRegistry.Entry("pill-stack-create", R.string.InuPillCreate, BUTTON_CREATE, visible = { InuConfig.PILL_STACK_ENABLED.value }),
                SearchRegistry.Entry("pill-stack-gallery", R.string.InuPillGallery, BUTTON_GALLERY, visible = { InuConfig.PILL_STACK_ENABLED.value }),
                SearchRegistry.Entry("pill-stack-import", R.string.InuPillImport, BUTTON_IMPORT, visible = { InuConfig.PILL_STACK_ENABLED.value }),
                SearchRegistry.Entry("pill-stack-live", R.string.InuPillLive, BUTTON_LIVE, visible = { InuConfig.PILL_STACK_ENABLED.value }),
                SearchRegistry.Entry("pill-stack-rotate", R.string.InuPillRotate, BUTTON_ROTATE, visible = { InuConfig.PILL_STACK_ENABLED.value }),
                SearchRegistry.Entry("pill-stack-compact", R.string.InuPillCompact, BUTTON_COMPACT, visible = { InuConfig.PILL_STACK_ENABLED.value }),
                SearchRegistry.Entry("pill-stack-overview", R.string.InuPillOverview, TOGGLE_OVERVIEW, visible = { InuConfig.PILL_STACK_ENABLED.value }),
                SearchRegistry.Entry("pill-stack-add-rate", R.string.InuPillStackAddRate, BUTTON_ADD_RATE,
                    visible = { InuConfig.PILL_STACK_ENABLED.value && RateInstances.canAddMore() },
                ),
                SearchRegistry.Entry("pill-stack-weather-location", R.string.InuPillStackWeather, BUTTON_WEATHER_LOCATION,
                    visible = { InuConfig.PILL_STACK_ENABLED.value && PillType.WEATHER.id in PillStackLayout.getActivePills() },
                ),
                SearchRegistry.Entry("pill-stack-reset", R.string.InuPillStackReset, BUTTON_RESET,
                    visible = { InuConfig.PILL_STACK_ENABLED.value },
                ),
                SearchRegistry.Entry("pill-stack-master", R.string.InuPillStack, TOGGLE_MASTER),
                SearchRegistry.Entry("pill-stack-infinite-scroll", R.string.InuPillStackInfiniteScrolling, TOGGLE_INFINITE_SCROLL),
                SearchRegistry.Entry("pill-stack-proxy-country", R.string.InuPillStackProxyCountry, TOGGLE_PROXY_COUNTRY),
                SearchRegistry.Entry("pill-stack-in-header", R.string.InuPillStackInHeader, TOGGLE_IN_HEADER),
            ),
        )
    }
}
