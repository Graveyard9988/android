package desu.inugram.ui.settings

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.dialogs.MainTabsHelper
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.LocaleHelper
import desu.inugram.helpers.SafeModeHelper
import desu.inugram.helpers.update.InuExternalRuntime
import desu.inugram.helpers.update.PluginEngine
import desu.inugram.helpers.update.PluginScanner
import desu.inugram.helpers.plugins.ExternalEngines
import desu.inugram.helpers.plugins.ExternalEngines.Phase
import desu.inugram.helpers.plugins.Plugin
import desu.inugram.helpers.plugins.PluginDevServer
import desu.inugram.helpers.plugins.PluginImportHelper
import desu.inugram.helpers.plugins.PluginManager
import desu.inugram.helpers.plugins.platform.PluginXposed
import desu.inugram.helpers.plugins.ui.PluginManifestIcons
import desu.inugram.helpers.plugins.ui.PluginUi
import desu.inugram.helpers.theme.M3SectionsHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.BuildConfig
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.ActionBarMenuSubItem
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BackupImageView
import org.telegram.ui.Components.Bulletin
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.LinkSpanDrawable
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.Switch
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.MainTabsActivity
import org.telegram.utils.glass.source.GlassSourceRenderNode

class PluginsActivity(private val hasMainTabs: Boolean = false) : SettingsPageActivity(), MainTabsActivity.TabFragmentDelegate {
    override fun onFragmentCreate(): Boolean {
        if (!BuildConfig.INU_EXTERNAL_ENGINES || PluginManager.isEngineEnabled()) seedMarket()
        return super.onFragmentCreate()
    }

    private val rows = HashMap<String, PluginRow>()
    private var safeModeBanner: WarningBanner? = null
    private var devBanner: WarningBanner? = null
    private var reorderSectionId = -1
    private var visiblePluginLimit = PLUGIN_PAGE_SIZE
    private var displayedSnapshot = emptyList<Plugin>()
    private var marketSeeded = false
    private var compactItem: ActionBarMenuSubItem? = null
    private var removeAllItem: ActionBarMenuSubItem? = null
    private var reviewItem: ActionBarMenuSubItem? = null

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuPlugins)

    private fun seedMarket() {
        if (marketSeeded) return
        marketSeeded = true
        desu.inugram.helpers.plugins.PluginDefaultRepo.seed(currentAccount)
    }

    private val onPluginsChanged: () -> Unit = {
        if (BuildConfig.INU_EXTERNAL_ENGINES && PluginManager.isEngineEnabled()) seedMarket()
        updateReviewItem()
        listView?.adapter?.update(true)
    }

    override fun onResume() {
        super.onResume()
        PluginManager.addOnChangedListener(onPluginsChanged)
        if (BuildConfig.INU_EXTERNAL_ENGINES) ExternalEngines.refreshUpdates()
        PluginScanner.refresh()
        onPluginsChanged()
    }

    override fun onPause() {
        super.onPause()
        PluginManager.removeOnChangedListener(onPluginsChanged)
    }

    override fun createView(context: Context): View {
        // the page lists what is installed whether or not the engine is on, and with it off nothing
        // has read the store yet
        PluginManager.ensureLoaded()
        safeModeBanner = null
        devBanner = null
        val view = super.createView(context)
        if (hasMainTabs) simpleActionBar.setBackButtonDrawable(null)
        listView.allowReorder(true)
        listView.setReorderLongPressEnabled(false)
        listView.listenReorder { id, items -> if (id == reorderSectionId) applyReorder(items) }

        val otherItem = simpleActionBar.createMenu().addItem(0, R.drawable.ic_ab_other)
        otherItem.contentDescription = LocaleController.getString(R.string.AccDescrMoreOptions)
        compactItem = otherItem.addSubItem(MENU_COMPACT, 0, null)
        updateCompactItem()
        reviewItem = otherItem.addSubItem(
            MENU_REVIEW,
            R.drawable.msg_permissions,
            LocaleController.getString(R.string.InuPluginsReviewPermissions),
        )
        updateReviewItem()
        otherItem.addSubItem(MENU_EXPORT, R.drawable.msg_shareout, LocaleController.getString(R.string.InuBackupExportPlugins))
        otherItem.addSubItem(MENU_IMPORT, R.drawable.msg_download, LocaleController.getString(R.string.InuBackupImportPlugins))
        removeAllItem = otherItem.addSubItem(
            MENU_REMOVE_ALL,
            R.drawable.msg_delete,
            LocaleController.getString(R.string.InuPluginsRemoveAll),
        ).apply {
            val red = getThemedColor(Theme.key_text_RedBold)
            setColors(red, red)
            visibility = if (PluginManager.plugins().isEmpty()) View.GONE else View.VISIBLE
        }
        simpleActionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                when (id) {
                    -1 -> if (!hasMainTabs) finishFragment()
                    MENU_COMPACT -> toggleCompactList()
                    MENU_REVIEW -> confirmReview()
                    MENU_EXPORT -> BackupFiles.export(this@PluginsActivity)
                    MENU_IMPORT -> BackupFiles.pick(this@PluginsActivity)
                    MENU_REMOVE_ALL -> confirmRemoveAll()
                }
            }
        })
        return view
    }

    override fun onViewCreated(view: View) {
        super.onViewCreated(view)
        if (hasMainTabs) {
            updateListPadding()
            Bulletin.addDelegate(this, object : Bulletin.Delegate {
                override fun getBottomOffset(tag: Int): Int = getListExtraBottomPadding()
            })
        }
    }

    override fun onFragmentDestroy() {
        rows.clear()
        displayedSnapshot = emptyList()
        if (hasMainTabs) Bulletin.removeDelegate(this)
        super.onFragmentDestroy()
    }

    override fun drawEdgeNavigationBar(): Boolean = !hasMainTabs && super.drawEdgeNavigationBar()

    override fun getListExtraBottomPadding(): Int = super.getListExtraBottomPadding() +
        if (hasMainTabs && !MainTabsHelper.isHidden) AndroidUtilities.dp(MainTabsHelper.mainTabsHeightWithMargins.toFloat()) else 0

    override fun canParentTabsSlide(ev: MotionEvent, forward: Boolean): Boolean =
        hasMainTabs && listView?.isReordering != true

    override fun onParentScrollToTop() {
        listView?.smoothScrollToPosition(0)
    }

    override fun getGlassSource(): GlassSourceRenderNode? = getBaseSimpleGlass().glassSource

    override fun getFrostedGlassSource(): GlassSourceRenderNode? = getBaseSimpleGlass().frostedGlassSource

    private fun toggleCompactList() {
        InuConfig.PLUGINS_COMPACT_LIST.toggle()
        updateCompactItem()
        rows.clear()
        listView.adapter.update(true)
    }

    /** the item is the mode it switches to, so both its label and its icon flip with the state */
    private fun updateCompactItem() {
        val compact = InuConfig.PLUGINS_COMPACT_LIST.value
        compactItem?.setTextAndIcon(
            LocaleController.getString(if (compact) R.string.InuPluginsNormalView else R.string.InuPluginsCompactView),
            if (compact) R.drawable.msg_media else R.drawable.msg_list,
        )
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        // the rows below still read as enabled, because they are: safe mode is about this session
        // and nothing else, and a session that ran nothing has to say so somewhere
        SafeModeHelper.getNotice()?.let { notice ->
            val banner = safeModeBanner ?: SafeModeHelper.createBanner(this).also { safeModeBanner = it }
            banner.setText(notice)
            items.add(UItem.asCustomShadow(SAFE_MODE_BANNER, banner))
        }
        if (InuConfig.PLUGINS_DEV_MODE.value) {
            val banner = devBanner ?: WarningBanner(context, LocaleController.getString(R.string.InuPluginsDevModeTurnOff), {
                setDevMode(false)
            }).also {
                it.setTitle(LocaleController.getString(R.string.InuPluginsDevMode))
                it.setText(LocaleController.getString(R.string.InuPluginsDevModeBanner))
                devBanner = it
            }
            items.add(UItem.asCustomShadow(DEV_BANNER, banner))
        }
        if (BuildConfig.INU_EXTERNAL_ENGINES) {
            fillEngines(items)
            if (PluginEngine.entries.none { engine ->
                val status = ExternalEngines.status(engine)
                status.phase == Phase.INSTALLED || status.busy && InuExternalRuntime.repository?.installed(engine) == true
            }) return
        } else {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuPluginsInfo)))
            items.add(
                mkTwoLineCheckItem(
                    ENGINE_TOGGLE,
                    R.string.InuPluginsEnableEngine,
                    R.string.InuPluginsEnableEngineInfo,
                    PluginManager.isEngineEnabled(),
                )
            )
            items.add(UItem.asShadow(null))
        }
        if (!BuildConfig.INU_EXTERNAL_ENGINES || PluginManager.isSupported) {
            items.add(mkSubPageButton(BUTTON_REPOS, R.drawable.msg_channel, LocaleController.getString(R.string.InuMarket)))
        }
        items.add(
            UItem.asButton(
                BUTTON_LOAD,
                R.drawable.msg_download,
                LocaleController.getString(R.string.InuPluginsLoadFromDisk),
            )
        )

        val plugins = PluginManager.plugins()
        if (plugins !== displayedSnapshot) {
            val pages = (plugins.size + PLUGIN_PAGE_SIZE - 1) / PLUGIN_PAGE_SIZE
            visiblePluginLimit = minOf(visiblePluginLimit, pages.coerceAtLeast(1) * PLUGIN_PAGE_SIZE)
            rows.keys.retainAll(plugins.take(visiblePluginLimit).mapTo(HashSet()) { it.id })
        }
        displayedSnapshot = plugins
        removeAllItem?.visibility = if (plugins.isEmpty()) View.GONE else View.VISIBLE
        // md3 draws a header as its own detached row, so the card already ends there; the classic
        // style needs the gap spelled out, or the engine toggle and the list read as one block
        val classic = !M3SectionsHelper.isEnabled()
        reorderSectionId = -1
        val visible = minOf(plugins.size, visiblePluginLimit)
        if (plugins.isNotEmpty()) {
            if (classic) items.add(UItem.asShadow(null))
            items.add(UItem.asHeader(LocaleController.getString(R.string.InuPluginsInstalled)))
            reorderSectionId = adapter.reorderSectionStart()
            for (i in 0 until visible) {
                items.add(buildRow(plugins[i], divider = classic && i < visible - 1))
            }
        }
        // entiny: keep the final section boundary intact for the external Python engine overlay.
        if (plugins.isEmpty()) {
            if (PluginManager.isSupported) items.add(UItem.asShadow(LocaleController.getString(R.string.InuPluginsEmpty)))
        } else if (visible < plugins.size) {
            adapter.reorderSectionEnd()
            val remaining = plugins.size - visible
            val label = LocaleController.getString(R.string.ShowMore)
            val next = minOf(remaining, PLUGIN_PAGE_SIZE)
            items.add(UItem.asButton(BUTTON_MORE_PLUGINS, R.drawable.arrow_more, "$label ($next / $remaining)"))
        } else {
            adapter.reorderSectionEnd()
        }

        items.add(UItem.asShadow(null))
        if (!BuildConfig.INU_EXTERNAL_ENGINES || PluginManager.isSupported) {
            items.add(UItem.asHeader(LocaleController.getString(R.string.InuPluginsMovedSection)))
            items.add(mkSubPageButton(BUTTON_ONLINE_DOTS, LocaleController.getString(R.string.InuSlopOnlineDots)))
            items.add(mkSubPageButton(BUTTON_BLOCKED_AVATARS, LocaleController.getString(R.string.InuSlopBlockedAvatars)))
            items.add(UItem.asShadow(null))
        }
        items.add(
            mkTwoLineCheckItem(
                DEV_TOGGLE,
                R.string.InuPluginsDevMode,
                R.string.InuPluginsDevModeInfo,
                InuConfig.PLUGINS_DEV_MODE.value,
            )
        )
        items.add(UItem.asShadow(null))
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildRow(plugin: Plugin, divider: Boolean): UItem {
        val compact = InuConfig.PLUGINS_COMPACT_LIST.value
        var row = rows[plugin.id]
        if (row == null || row.compact != compact) {
            row = PluginRow(context, compact).also { newRow ->
                newRow.setOnReorderTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        val holder = listView.findContainingViewHolder(newRow) ?: return@setOnReorderTouchListener false
                        listView.itemTouchHelper.startDrag(holder)
                    }
                    false
                }
            }
            rows[plugin.id] = row
        }
        row.bind(
            plugin,
            onOpen = { presentFragment(PluginInfoActivity(plugin)) },
            onUsernameClick = { username -> messagesController.openByUserName(username, this, 0) },
            onMenu = { anchor -> showPluginOptions(plugin, anchor) },
        ) { enabled ->
            PluginManager.setEnabled(plugin, enabled)
        }
        row.bindSettings(if (plugin.settingsPageId != null) ({ PluginUi.openRegisteredSettings(plugin) }) else null)
        row.bindActions(
            onReload = { PluginManager.reload(plugin) },
            onRemove = { removePlugin(plugin) },
        )
        row.setDivider(divider)
        val uitem = if (compact) UItem.asCustom(row, PluginRow.HEIGHT_DP) else UItem.asCustom(row)
        uitem.id = row.itemId
        uitem.`object` = plugin
        return uitem
    }

    private fun applyReorder(items: List<UItem>) {
        val ordered = items.mapNotNull { it.`object` as? Plugin }
        val all = PluginManager.plugins()
        val visible = minOf(all.size, visiblePluginLimit)
        if (all !== displayedSnapshot || ordered.size != visible ||
            ordered.toSet() != all.subList(0, visible).toSet()
        ) {
            listView.adapter.update(false)
            return
        }
        PluginManager.setOrder(ordered + all.drop(visible))
        displayedSnapshot = PluginManager.plugins()
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            ENGINE_TOGGLE -> {
                if (BuildConfig.INU_EXTERNAL_ENGINES) return onEngineClick(PluginEngine.INUGRAM)
                if (!PluginManager.isSupported) {
                    BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.InuPluginsErrorAndroidVersion)).show()
                    return
                }
                view.updateSettingsCheck(PluginManager.toggleEngine())
                listView.adapter.update(true)
            }
            SCANNER_TOGGLE -> {
                if (PluginScanner.busy) return
                if (!PluginScanner.disabled) confirmScannerOff()
                else downloadScanner()
            }
            MIRROR_TOGGLE -> {
                view.updateSettingsCheck(InuConfig.ENGINE_TELEGRAM_MIRROR.toggle())
                if (InuConfig.ENGINE_TELEGRAM_MIRROR.value) ExternalEngines.refreshUpdates()
            }
            DEV_TOGGLE -> {
                if (InuConfig.PLUGINS_DEV_MODE.value) {
                    view.updateSettingsCheck(false)
                    setDevMode(false)
                } else {
                    val ctx = context ?: parentActivity ?: return
                    PluginConsentSheet.show(
                        ctx,
                        resourceProvider,
                        titleRes = R.string.InuPluginsDevModeSheetTitle,
                        infoRes = R.string.InuPluginsDevModeSheetInfo,
                        features = listOf(
                            PluginConsentSheet.Feature(R.drawable.msg2_devices, R.string.InuPluginsDevMode1Title, R.string.InuPluginsDevMode1Text),
                            PluginConsentSheet.Feature(R.drawable.msg_permissions, R.string.InuPluginsDevMode2Title, R.string.InuPluginsDevMode2Text),
                            PluginConsentSheet.Feature(R.drawable.entiny_code, R.string.InuPluginsDevMode3Title, R.string.InuPluginsDevMode3Text),
                        ),
                        warningRes = R.string.InuPluginsDevModeSheetWarning,
                        acceptRes = R.string.InuPluginsDevModeSheetAccept,
                    ) { setDevMode(true) }
                }
            }
            PYTHON_TOGGLE -> onEngineClick(PluginEngine.EXTERA)
            BUTTON_LOAD -> launchLoad()
            BUTTON_MORE_PLUGINS -> visiblePluginLimit += PLUGIN_PAGE_SIZE
            BUTTON_REPOS -> presentFragment(MarketActivity())
            BUTTON_ONLINE_DOTS -> SlopFeatures.openPlugin(this, R.string.InuSlopOnlineDots, "presence-dots")
            BUTTON_BLOCKED_AVATARS -> SlopFeatures.openPlugin(this, R.string.InuSlopBlockedAvatars, "blocked-avatars")
            // plugin rows handle their own clicks (see PluginRow's background comment)
        }
    }

    private fun engineTitle(engine: PluginEngine) = when (engine) {
        PluginEngine.INUGRAM -> R.string.InuExternalEngineInugram
        PluginEngine.EXTERA -> R.string.InuExternalEngineExtera
    }

    private fun fillEngines(items: ArrayList<UItem>) {
        val missing = PluginEngine.entries.all { ExternalEngines.status(it).phase == Phase.MISSING }
        val message = when {
            !InuExternalRuntime.supported -> R.string.InuExternalEngineUnsupported
            InuExternalRuntime.repository == null -> R.string.InuExternalEngineUnavailable
            missing -> R.string.InuExternalEngineMissing
            else -> R.string.InuPluginsInfo
        }
        items.add(UItem.asShadow(LocaleController.getString(message)))
        if (InuExternalRuntime.repository == null) return
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuExternalEngines)))
        for (engine in PluginEngine.entries) {
            val id = if (engine == PluginEngine.INUGRAM) ENGINE_TOGGLE else PYTHON_TOGGLE
            val status = ExternalEngines.status(engine)
            val title = LocaleController.getString(engineTitle(engine))
            val icon = if (engine == PluginEngine.INUGRAM) R.drawable.inu_engine_inugram else R.drawable.inu_engine_extera
            if (status.phase == Phase.INSTALLED) {
                items.add(CheckCellFactory.of(id, title, LocaleController.getString(R.string.InuPluginsEnableEngineInfo),
                    icon, ExternalEngines.enabled(engine), null, multiline = true))
            } else {
                val subtitle = when {
                    !ExternalEngines.supported(engine) -> R.string.InuExternalEngineUnavailable
                    status.phase == Phase.MISSING -> R.string.InuExternalEngineDownload
                    status.phase == Phase.UNAVAILABLE -> R.string.InuExternalEngineUnavailable
                    status.phase == Phase.FAILED -> R.string.InuExternalEngineFailed
                    status.phase == Phase.RESTART -> R.string.InuExternalEngineRestart
                    status.phase == Phase.DOWNLOADING && status.progress < 100 -> R.string.InuExternalEngineDownloading
                    else -> R.string.Loading
                }
                val label = if (subtitle == R.string.InuExternalEngineDownloading) {
                    LocaleController.formatString(subtitle, status.progress)
                } else LocaleController.getString(subtitle)
                items.add(mkTwoLineEntry(id, icon, title, label))
            }
            if (!status.busy && status.phase != Phase.RESTART && InuExternalRuntime.repository?.installed(engine) == true) {
                val actions = RowActions(context)
                if (engine == PluginEngine.EXTERA && ExternalEngines.enabled(engine)) {
                    actions.addAction(R.string.Settings, red = false).setOnClickListener { ExternalEngines.pythonSettings(this) }
                }
                if (ExternalEngines.hasUpdate(engine) && ExternalEngines.supported(engine)) {
                    actions.addAction(R.string.InuPluginUpdate, red = false).setOnClickListener { checkEngine(engine) }
                }
                actions.addAction(R.string.InuPluginsRemove, red = true).setOnClickListener { confirmEngineRemoval(engine) }
                items.add(UItem.asCustom(if (engine == PluginEngine.INUGRAM) INU_ACTIONS else PYTHON_ACTIONS, actions))
            }
        }
        val scannerInfo = when {
            PluginScanner.busy -> R.string.InuScannerDownloading
            PluginScanner.disabled -> R.string.InuScannerOff
            PluginScanner.installed -> R.string.InuScannerInfo
            else -> R.string.InuScannerAuto
        }
        items.add(mkTwoLineCheckItem(SCANNER_TOGGLE, R.string.InuScannerTitle, scannerInfo,
            !PluginScanner.disabled))
        if (!PluginScanner.busy && !PluginScanner.installed && !PluginScanner.disabled) {
            val actions = RowActions(context)
            actions.addAction(R.string.InuExternalEngineDownload, red = false).setOnClickListener {
                downloadScanner()
            }
            items.add(UItem.asCustom(SCANNER_ACTIONS, actions))
        }
        items.add(mkTwoLineCheckItem(
            MIRROR_TOGGLE,
            R.string.InuEngineMirror,
            R.string.InuEngineMirrorInfo,
            InuConfig.ENGINE_TELEGRAM_MIRROR.value,
        ))
        val failure = PluginXposed.startupFailure?.takeIf { PluginEngine.entries.any(ExternalEngines::enabled) }
        val reasons = PluginEngine.entries.mapNotNull { engine ->
            ExternalEngines.failure(engine)?.let { "${LocaleController.getString(engineTitle(engine))}: $it" }
        } + listOfNotNull(failure?.describe())
        items.add(UItem.asShadow(reasons.joinToString("\n").ifEmpty { null }))
    }

    private fun downloadScanner() {
        if (PluginScanner.busy) return
        PluginScanner.ensure(enable = true) { ok ->
            if (!isFinished && parentActivity != null) {
                listView.adapter.update(true)
                if (!ok) scannerError()
            }
        }
        listView.adapter.update(false)
    }

    private fun scannerError() {
        BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.InuScannerError)).show()
    }

    private fun confirmScannerOff() {
        if (PluginScanner.busy) return
        val action = LocaleController.getString(R.string.Disable)
        val deadline = android.os.SystemClock.elapsedRealtime() + 10_000L
        val dialog = AlertDialog.Builder(context ?: return, resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuScannerTitle))
            .setMessage(LocaleController.getString(R.string.InuScannerWarning) +
                if (PluginScanner.installed) "\n\n" + LocaleController.getString(R.string.InuScannerRemoveInfo) else "")
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .setPositiveButton(action) { _, _ ->
                if (android.os.SystemClock.elapsedRealtime() >= deadline) {
                    if (!PluginScanner.disable()) scannerError()
                    listView.adapter.update(true)
                }
            }.create()
        showDialog(dialog)
        val button = dialog.getButton(Dialog.BUTTON_POSITIVE) as? TextView ?: return
        fun tick() {
            if (!dialog.isShowing) return
            val seconds = (deadline - android.os.SystemClock.elapsedRealtime() + 999L) / 1000L
            button.isEnabled = seconds <= 0
            button.alpha = if (button.isEnabled) 1f else 0.5f
            button.text = if (button.isEnabled) action else "$action ($seconds)"
            if (!button.isEnabled) button.postDelayed({ tick() }, 1000L)
        }
        tick()
    }

    private fun onEngineClick(engine: PluginEngine) {
        when (ExternalEngines.status(engine).phase) {
            Phase.RESTART -> showRestartBulletin()
            Phase.INSTALLED -> ExternalEngines.toggle(engine)
            Phase.MISSING, Phase.UNAVAILABLE, Phase.FAILED -> checkEngine(engine)
            else -> Unit
        }
    }

    private fun checkEngine(engine: PluginEngine) {
        ExternalEngines.discover(engine, {
            if (!isFinished && !isPaused() && parentActivity != null) showRestartBulletin()
        }) { offer ->
            if (isFinished || isPaused() || parentActivity == null) return@discover
            if (offer == null) {
                showEngineUpdateError()
                return@discover
            }
            val current = offer.current
            val version = offer.entry.version
            if (offer.upToDate) {
                BulletinFactory.of(this).createSimpleBulletin(R.raw.done,
                    LocaleController.formatString(R.string.InuExternalEngineCurrent, version)).show()
                return@discover
            }
            val size = AndroidUtilities.formatFileSize(offer.entry.size)
            val message = if (current == null) {
                LocaleController.formatString(R.string.InuExternalEngineConfirm, version, size)
            } else {
                LocaleController.formatString(R.string.InuExternalEngineUpdateConfirm, current.version, version, size)
            }
            val action = if (current == null) R.string.InuExternalEngineDownload else R.string.InuPluginUpdate
            showDialog(AlertDialog.Builder(context ?: return@discover, resourceProvider)
                .setTitle(LocaleController.getString(engineTitle(engine)))
                .setMessage(message)
                .setPositiveButton(LocaleController.getString(action)) { _, _ ->
                    ExternalEngines.install(offer) { phase ->
                        if (isFinished || isPaused() || parentActivity == null) return@install
                        when (phase) {
                            Phase.RESTART -> showRestartBulletin()
                            Phase.FAILED -> showEngineUpdateError()
                            Phase.INSTALLED -> BulletinFactory.of(this).createSimpleBulletin(R.raw.done,
                                LocaleController.formatString(R.string.InuPluginUpdated,
                                    LocaleController.getString(engineTitle(engine)))).show()
                            else -> Unit
                        }
                    }
                }
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .create())
        }
    }

    private fun showEngineUpdateError() {
        BulletinFactory.of(this).createErrorBulletin(
            LocaleController.getString(R.string.InuExternalEngineUpdateFailed)).show()
    }

    private fun confirmEngineRemoval(engine: PluginEngine) {
        showDialog(AlertDialog.Builder(context ?: return, resourceProvider)
            .setTitle(LocaleController.getString(engineTitle(engine)))
            .setMessage(LocaleController.getString(R.string.InuExternalEngineRemoveInfo))
            .setPositiveButton(LocaleController.getString(R.string.InuPluginsRemove)) { _, _ -> ExternalEngines.remove(engine) }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .create())
    }

    private fun showPluginOptions(plugin: Plugin, anchor: View) {
        ItemOptions.makeOptions(this, anchor)
            .addIf(plugin.enabled, R.drawable.msg_reset, LocaleController.getString(R.string.InuPluginsReload)) {
                PluginManager.reload(plugin)
            }
            .add(R.drawable.msg_share, LocaleController.getString(R.string.ShareFile)) {
                sharePlugin(this, plugin)
            }
            .add(R.drawable.msg_delete, LocaleController.getString(R.string.InuPluginsRemove), true) {
                removePlugin(plugin)
            }
            .show()
    }

    private fun removePlugin(plugin: Plugin) {
        confirmRemovePlugins(
            this,
            listOf(plugin),
            LocaleController.formatString(R.string.InuPluginsRemoveTitle, plugin.manifest.name),
            LocaleController.getString(R.string.InuPluginsRemoveConfirm),
        ) {
            rows.remove(plugin.id)
            listView.adapter.update(true)
        }
    }

    private fun setDevMode(enabled: Boolean) {
        InuConfig.PLUGINS_DEV_MODE.value = enabled
        val ctx = context ?: parentActivity
        if (ctx != null) PluginDevServer.sync(ctx)
        listView.adapter.update(true)
    }

    private fun updateReviewItem() {
        reviewItem?.visibility = if (PluginManager.pendingReviews().isEmpty()) View.GONE else View.VISIBLE
    }

    private fun confirmReview() {
        val reviews = PluginManager.pendingReviews()
        if (reviews.isEmpty()) return
        val listed = reviews.joinToString("\n") { "\u2022 ${it.plugin.manifest.name}: ${it.grants}" }
        AlertDialog.Builder(context)
            .setTitle(LocaleController.getString(R.string.InuPluginsReviewTitle))
            .setMessage(listed)
            .setPositiveButton(LocaleController.getString(R.string.InuPluginsReviewAllow)) { _, _ ->
                PluginManager.approveReviews(reviews)
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    private fun confirmRemoveAll() {
        val plugins = PluginManager.plugins()
        if (plugins.isEmpty()) return
        confirmRemovePlugins(
            this,
            plugins,
            LocaleController.getString(R.string.InuPluginsRemoveAll),
            LocaleHelper.formatPluralString(R.plurals.InuPluginsRemoveAllConfirm, plugins.size),
        ) {
            rows.clear()
            listView.adapter.update(true)
        }
    }

    private fun launchLoad() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/javascript", "text/javascript", "text/plain", "*/*"))
        }
        try {
            startActivityForResult(intent, REQ_LOAD)
        } catch (e: Exception) {
            BulletinFactory.of(this).createErrorBulletin(e.message ?: "").show()
        }
    }

    override fun onActivityResultFragment(requestCode: Int, resultCode: Int, data: Intent?) {
        BackupFiles.onResult(this, requestCode, resultCode, data)
        if (requestCode != REQ_LOAD || resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        val ctx = context ?: parentActivity ?: return
        Utilities.globalQueue.postRunnable {
            val source = try {
                ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            } catch (_: Exception) {
                null
            }
            AndroidUtilities.runOnUIThread {
                if (source == null) {
                    BulletinFactory.of(this).createErrorBulletin(
                        LocaleController.getString(R.string.InuPluginsErrorRead)
                    ).show()
                    return@runOnUIThread
                }
                PluginImportHelper.startImport(this, source)
            }
        }
    }

    companion object {
        val ENGINE_TOGGLE = InuUtils.generateId()
        private val PYTHON_TOGGLE = InuUtils.generateId()
        private val INU_ACTIONS = InuUtils.generateId()
        private val PYTHON_ACTIONS = InuUtils.generateId()
        private const val PLUGIN_PAGE_SIZE = 100
        private val BUTTON_MORE_PLUGINS = InuUtils.generateId()
        private val BUTTON_LOAD = InuUtils.generateId()
        private val BUTTON_REPOS = InuUtils.generateId()
        private val SAFE_MODE_BANNER = InuUtils.generateId()
        private val DEV_BANNER = InuUtils.generateId()
        private val SCANNER_TOGGLE = InuUtils.generateId()
        private val SCANNER_ACTIONS = InuUtils.generateId()
        private val MIRROR_TOGGLE = InuUtils.generateId()
        private val DEV_TOGGLE = InuUtils.generateId()
        private val BUTTON_ONLINE_DOTS = InuUtils.generateId()
        private val BUTTON_BLOCKED_AVATARS = InuUtils.generateId()
        private const val MENU_COMPACT = 1
        private const val MENU_REMOVE_ALL = 2
        private const val MENU_REVIEW = 3
        private const val MENU_EXPORT = 4
        private const val MENU_IMPORT = 5
        // entiny: the Python row injected by the engine builds its id from this
        private const val ITEM_BASE = 20000
        private const val REQ_LOAD = 31010

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "plugins",
            aliases = Schemas.LEGACY_PAGE_SLUGS["plugins"].orEmpty(),
            titleRes = R.string.InuPlugins,
            iconRes = R.drawable.entiny_plugins,
            factory = { PluginsActivity() },
            autoCollect = false,
            entries = buildList {
                if (BuildConfig.INU_EXTERNAL_ENGINES) {
                    add(SearchRegistry.Entry("plugin-scanner", R.string.InuScannerTitle, SCANNER_TOGGLE))
                    add(SearchRegistry.Entry("engine-telegram-mirror", R.string.InuEngineMirror, MIRROR_TOGGLE))
                }
            } + listOf(
                SearchRegistry.Entry("plugins-engine", R.string.InuPluginsEnableEngine, ENGINE_TOGGLE),
                SearchRegistry.Entry("plugins-extera", R.string.InuExternalEngineExtera, PYTHON_TOGGLE),
                SearchRegistry.Entry("plugins-market", R.string.InuMarket, BUTTON_REPOS),
                SearchRegistry.Entry("plugins-load", R.string.InuPluginsLoadFromDisk, BUTTON_LOAD),
                SearchRegistry.Entry("plugins-dev-mode", R.string.InuPluginsDevMode, DEV_TOGGLE),
                SearchRegistry.Entry("colored-online-dots", R.string.InuSlopOnlineDots, BUTTON_ONLINE_DOTS),
                SearchRegistry.Entry("blocked-avatars", R.string.InuSlopBlockedAvatars, BUTTON_BLOCKED_AVATARS),
            ),
        )
    }
}

@SuppressLint("ViewConstructor")
class PluginRow(context: Context, val compact: Boolean) : LinearLayout(context) {
    val itemId = InuUtils.generateId()
    private val handle: ImageView
    private val icon: BackupImageView
    private val placeholder = PluginManifestIcons.createPlaceholder(context)
    private val title = RowTitle(context)
    private val subtitle: TextView
    private val switch: Switch
    private val settingsButton: ImageView
    private var description: TextView? = null
    private var tagPills: MarketTagPills? = null
    private var settingsAction: TextView? = null
    private var reloadAction: TextView? = null
    private var removeAction: TextView? = null
    private var onToggle: ((Boolean) -> Unit)? = null
    private var onOpen: (() -> Unit)? = null
    private var onUsernameClick: ((String) -> Unit)? = null
    private var onMenu: ((View) -> Unit)? = null
    private var needDivider = false

    init {
        orientation = VERTICAL
        // the row consumes its own touches (making RecyclerListView's item-click skip it via
        // interceptedByChild) so taps on the switch/settings/handle children don't also open
        // the info page
        background = Theme.createSelectorWithBackgroundDrawable(
            Theme.getColor(Theme.key_windowBackgroundWhite),
            Theme.getColor(Theme.key_listSelector),
        )
        setOnClickListener { onOpen?.invoke() }
        setOnLongClickListener { onMenu?.invoke(this); true }
        val rtl = LocaleController.isRTL

        handle = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageResource(R.drawable.list_reorder)
            colorFilter = PorterDuffColorFilter(Theme.getColor(Theme.key_stickers_menu), PorterDuff.Mode.MULTIPLY)
            contentDescription = LocaleController.getString(R.string.FilterReorder)
            isClickable = true
        }
        icon = BackupImageView(context).apply {
            setRoundRadius(AndroidUtilities.dp(if (compact) 6f else 8f))
        }
        subtitle = LinkSpanDrawable.LinksTextView(context).apply {
            setLinkTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteLinkText))
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
            textSize = 13f
            maxLines = if (compact) 2 else 1
            ellipsize = TextUtils.TruncateAt.END
        }
        settingsButton = ImageView(context).apply {
            setImageResource(R.drawable.msg_settings)
            setColorFilter(Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon))
            background = Theme.createSelectorDrawable(
                Theme.getColor(Theme.key_listSelector),
                Theme.RIPPLE_MASK_CIRCLE_20DP,
            )
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = LocaleController.getString(R.string.Settings)
            visibility = GONE
        }
        switch = Switch(context).apply {
            setColors(Theme.key_switchTrack, Theme.key_switchTrackChecked, Theme.key_windowBackgroundWhite, Theme.key_windowBackgroundWhite)
            setOnClickListener {
                val next = !isChecked
                setChecked(next, true)
                onToggle?.invoke(next)
            }
        }

        val textBlock = LinearLayout(context).apply { orientation = VERTICAL }
        // wrap_content, so the warning drawable hugs the name instead of the row's right edge
        textBlock.addView(title, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
        textBlock.addView(subtitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 2f, 0f, 0f))

        if (compact) {
            minimumHeight = AndroidUtilities.dp(HEIGHT_DP.toFloat())
            val header = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            header.addView(handle, LayoutHelper.createLinear(40, 48, Gravity.CENTER_VERTICAL, if (rtl) 0 else 8, 0, if (rtl) 8 else 0, 0))
            header.addView(icon, LayoutHelper.createLinear(28, 28, Gravity.CENTER_VERTICAL, if (rtl) 0 else 8, 0, if (rtl) 8 else 14, 0))
            header.addView(textBlock, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL))
            header.addView(settingsButton, LayoutHelper.createLinear(40, 40, Gravity.CENTER_VERTICAL, 0, 0, if (rtl) 0 else 4, 0))
            header.addView(switch, LayoutHelper.createLinear(37, 24, Gravity.CENTER_VERTICAL, if (rtl) 22 else 0, 0, if (rtl) 0 else 22, 0))
            addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, HEIGHT_DP))
        } else {
            // icon above the handle in one narrow gutter, so title and description share a single
            // text column instead of clearing both of them; actions reclaim the gutter's width below it
            val gutter = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }
            gutter.addView(icon, LayoutHelper.createLinear(32, 32, Gravity.CENTER_HORIZONTAL, 0f, 4f, 0f, 0f))
            gutter.addView(handle, LayoutHelper.createLinear(40, 40, Gravity.CENTER_HORIZONTAL, 0f, 4f, 0f, 0f))

            val titleRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            titleRow.addView(textBlock, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL))
            titleRow.addView(switch, LayoutHelper.createLinear(37, 24, Gravity.CENTER_VERTICAL, if (rtl) 22 else 0, 0, if (rtl) 0 else 22, 0))

            description = LinkSpanDrawable.LinksTextView(context).apply {
                setLinkTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteLinkText))
                setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
                textSize = 14f
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
            }

            val actions = RowActions(context)
            settingsAction = actions.addAction(R.string.Settings, red = false).also { it.visibility = GONE }
            reloadAction = actions.addAction(R.string.InuPluginsReload, red = false)
            removeAction = actions.addAction(R.string.InuPluginsRemove, red = true)

            val content = LinearLayout(context).apply { orientation = VERTICAL }
            content.addView(titleRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
            content.addView(
                description,
                LayoutHelper.createLinear(
                    LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.NO_GRAVITY,
                    if (rtl) 22 else 0, 4, if (rtl) 0 else 22, 0,
                ),
            )
            tagPills = MarketTagPills(context).also {
                content.addView(it, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, if (rtl) 22f else 0f, 4f, if (rtl) 0f else 22f, 0f))
            }

            val body = RowBody(context, gutter, content, actions)
            addView(
                body,
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 10f, 0f, 10f),
            )
        }
    }

    fun bind(plugin: Plugin, onOpen: () -> Unit, onUsernameClick: (String) -> Unit, onMenu: (View) -> Unit, onToggle: (Boolean) -> Unit) {
        this.onToggle = onToggle
        this.onOpen = onOpen
        this.onUsernameClick = onUsernameClick
        this.onMenu = onMenu
        PluginManifestIcons.bindIcon(icon, plugin.manifest.icon, placeholder)
        title.text = if (plugin.dev) {
            SettingsPageActivity.appendTag(
                plugin.manifest.name,
                LocaleController.getString(R.string.InuPluginsDevChip),
                Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader),
            )
        } else {
            plugin.manifest.name
        }
        val tier = highestGrantTier(plugin.manifest)
        title.setWarning(tier?.let { tierColors(it).first })
        val failure = plugin.failure
        if (compact) {
            if (failure != null) {
                subtitle.setTextColor(Theme.getColor(Theme.key_text_RedRegular))
                subtitle.text = failure.describe()
            } else {
                subtitle.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
                subtitle.text = plugin.manifest.description(LocaleController.getInstance().currentLocaleInfo?.langCode)?.let(::formatDescription)
                    ?: plugin.manifest.author?.let { linkUsernames(LocaleController.formatString(R.string.InuPluginsByAuthor, it)) }
                    ?: ""
            }
        } else {
            val meta = buildMetaLine(plugin)
            subtitle.text = linkUsernames(meta)
            subtitle.visibility = if (meta.isEmpty()) GONE else VISIBLE
            val text = failure?.describe()
                ?: plugin.manifest.description(LocaleController.getInstance().currentLocaleInfo?.langCode)
            description?.let {
                it.setTextColor(Theme.getColor(if (failure != null) Theme.key_text_RedRegular else Theme.key_windowBackgroundWhiteGrayText))
                it.text = if (failure == null) formatDescription(text ?: "") else text ?: ""
                it.visibility = if (text.isNullOrEmpty()) GONE else VISIBLE
            }
        }
        reloadAction?.visibility = if (plugin.enabled) VISIBLE else GONE
        tagPills?.bind(desu.inugram.helpers.plugins.market.MarketTags.fromHeader(plugin.manifest.raw["entiny-tags"]))
        switch.setChecked(plugin.enabled, false)
    }

    private fun linkUsernames(text: String): CharSequence =
        InuUtils.linkUsernames(text) { username -> onUsernameClick?.invoke(username) }

    private fun formatDescription(text: String): CharSequence =
        formatPluginDescription(text) { username -> onUsernameClick?.invoke(username) }

    private fun buildMetaLine(plugin: Plugin): String {
        val version = plugin.manifest.version?.let { "v$it" }
        val author = plugin.manifest.author?.let { LocaleController.formatString(R.string.InuPluginsByAuthor, it) }
        return when {
            version != null && author != null -> "$version \u00B7 $author"
            version != null -> version
            author != null -> author
            else -> ""
        }
    }

    /** non-null == the plugin registered a settings page; shows the gear / settings action */
    fun bindSettings(onOpen: (() -> Unit)?) {
        if (compact) {
            settingsButton.visibility = if (onOpen != null) VISIBLE else GONE
            settingsButton.setOnClickListener { onOpen?.invoke() }
        } else {
            settingsAction?.visibility = if (onOpen != null) VISIBLE else GONE
            settingsAction?.setOnClickListener { onOpen?.invoke() }
        }
    }

    fun bindActions(onReload: () -> Unit, onRemove: () -> Unit) {
        reloadAction?.setOnClickListener { onReload() }
        removeAction?.setOnClickListener { onRemove() }
    }

    /** classic-sections only: md3 cards separate rows by shape instead */
    fun setDivider(value: Boolean) {
        if (needDivider == value) return
        needDivider = value
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!needDivider) return
        // starts where the text column does, past the handle/icon gutter
        drawRowDivider(canvas, if (compact) COMPACT_DIVIDER_INSET_DP else ROOMY_DIVIDER_INSET_DP)
    }

    fun setOnReorderTouchListener(listener: OnTouchListener) {
        handle.setOnTouchListener(listener)
    }

    companion object {
        const val HEIGHT_DP = 64
        private const val COMPACT_DIVIDER_INSET_DP = 98f
        private const val ROOMY_DIVIDER_INSET_DP = 60f
    }
}

internal fun confirmRemovePlugins(
    fragment: BaseFragment,
    plugins: List<Plugin>,
    title: CharSequence,
    message: CharSequence,
    onRemoved: () -> Unit,
) {
    val ctx = fragment.parentActivity ?: return
    val dialog = AlertDialog.Builder(ctx, fragment.resourceProvider)
        .setTitle(title)
        .setMessage(message)
        .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
        .setPositiveButton(LocaleController.getString(R.string.Remove)) { _, _ ->
            for (plugin in plugins) PluginManager.remove(plugin)
            onRemoved()
        }
        .create()
    fragment.showDialog(dialog)
    (dialog.getButton(Dialog.BUTTON_POSITIVE) as? TextView)
        ?.setTextColor(fragment.getThemedColor(Theme.key_text_RedBold))
}
