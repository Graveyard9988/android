package desu.inugram.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.WindowInsetsCompat
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.ui.ChipsRow
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.ActionBarMenuItem
import org.telegram.ui.ActionBar.SimpleTextView
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.NotificationsCheckCell
import org.telegram.ui.Cells.TextCell
import org.telegram.ui.Cells.TextCheckCell
import org.telegram.ui.Components.Bulletin
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.RecyclerListView
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalFragment
import org.telegram.ui.Components.UniversalRecyclerView
import org.telegram.ui.LaunchActivity
import org.telegram.utils.glass.BaseFragmentSimpleGlass
import java.util.Locale

private const val TABS_HEIGHT_DP = 52
private const val MAX_PREVIEW_SHARE = 0.34f

abstract class SettingsPageActivity : UniversalFragment() {
    @Suppress("OVERRIDE_DEPRECATION")
    override fun isSupportEdgeToEdge(): Boolean = true

    private var highlightItemId: Int = -1

    protected open val expandableGroups: List<ExpandableBoolGroup> get() = emptyList()

    // entiny: a page with tabs or a preview gets them pinned above the list
    protected open val headerTabs: List<Int> get() = emptyList()
    protected open val headerShown: Boolean get() = true
    protected open val headerPreviewHeightDp: Int get() = 0
    protected open fun headerPreview(tab: Int): View? = null
    protected open fun tabOf(itemId: Int): Int? = null

    protected var currentTab = 0
        private set

    private var header: LinearLayout? = null
    private var previewScroll: PreviewScroll? = null
    private var tabsRow: ChipsRow? = null

    open fun withHighlight(itemId: Int): SettingsPageActivity = apply {
        highlightItemId = itemId
        tabOf(itemId)?.let { currentTab = it }
        for (group in expandableGroups) group.expandIfContains(itemId)
    }

    override fun useSimpleActionBar(): Boolean = true

    override fun getListViewForSimpleGlass(): RecyclerListView? = listView

    // entiny: best-effort auto-collection of searchable items for settings search
    fun collectSearchEntries(): List<UItem> {
        val items = ArrayList<UItem>()
        fillItems(items, null)
        return items
    }

    @Suppress("DEPRECATION")
    override fun createView(context: Context): View {
        // entiny: resize content for IME so focused inline fields remain reachable when keyboard opens
        parentActivity?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        setHasOwnBackground(true)
        return super.createView(context).also {
            listView.setSections()
            listView.setSectionsDrawBackground(true)
            listView.clipToPadding = false
            // entiny: pre-scroll before first layout so target row is on-screen without post-transition jump
            listView.setOnItemClickListener { view, position, x, y ->
                val item = listView.adapter.getItem(position) ?: return@setOnItemClickListener
                onClick(item, view, position, x, y)
                listView.adapter.update(true)
            }
            scrollToHighlight()
            attachHeader(it as FrameLayout)
        }
    }

    private fun scrollToHighlight() {
        if (highlightItemId == -1) return
        val index = findItemPosition(listView, highlightItemId)
        if (index >= 0) listView.layoutManager.scrollToPositionWithOffset(index, AndroidUtilities.dp(60f))
    }

    private fun attachHeader(root: FrameLayout) {
        header = null
        previewScroll = null
        tabsRow = null
        if (headerTabs.isEmpty() && headerPreview(currentTab) == null) return
        val context = root.context
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray))
            isClickable = true
        }
        previewScroll = PreviewScroll(context).also {
            it.background = Theme.createRoundRectDrawable(dp(16), Theme.getColor(Theme.key_windowBackgroundWhite))
            it.clipToOutline = true
            column.addView(it, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 12f, 8f, 12f, 0f))
        }
        if (headerTabs.isNotEmpty()) {
            tabsRow = ChipsRow(context).also {
                it.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray))
                column.addView(it, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, TABS_HEIGHT_DP))
                bindTabs(it)
            }
        }
        header = column
        root.addView(column, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP))
        column.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) column.post { onHeaderResized() }
        }
        updateHeader()
        updateListPadding()
    }

    private fun onHeaderResized() {
        val list = listView ?: return
        val atTop = !list.canScrollVertically(-1)
        updateListPadding()
        if (highlightItemId != -1) scrollToHighlight()
        else if (atTop) list.layoutManager.scrollToPositionWithOffset(0, 0)
    }

    private fun bindTabs(row: ChipsRow) {
        row.bind(headerTabs.map { LocaleController.getString(it) }, currentTab) { which ->
            if (which == currentTab) return@bind
            currentTab = which
            bindTabs(row)
            updateHeader()
            listView.adapter.update(false)
            listView.layoutManager.scrollToPositionWithOffset(0, 0)
        }
    }

    protected fun updateHeader() {
        val column = header ?: return
        if (!headerShown && currentTab != 0) {
            currentTab = 0
            tabsRow?.let { bindTabs(it) }
        }
        val visibility = if (headerShown) View.VISIBLE else View.GONE
        if (column.visibility != visibility) {
            column.visibility = visibility
            updateListPadding()
        }
        val scroll = previewScroll ?: return
        val preview = headerPreview(currentTab)
        scroll.visibility = if (preview == null) View.GONE else View.VISIBLE
        if (preview == null || preview.parent === scroll) return
        (preview.parent as? ViewGroup)?.removeView(preview)
        scroll.removeAllViews()
        val height = headerPreviewHeightDp
        scroll.addView(preview, FrameLayout.LayoutParams(LayoutHelper.MATCH_PARENT, if (height > 0) dp(height) else LayoutHelper.WRAP_CONTENT))
        scroll.scrollTo(0, 0)
    }

    private class PreviewScroll(context: Context) : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val max = (AndroidUtilities.displaySize.y * MAX_PREVIEW_SHARE).toInt()
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST))
        }
    }

    override fun onTransitionAnimationEnd(isOpen: Boolean, backward: Boolean) {
        super.onTransitionAnimationEnd(isOpen, backward)
        if (!isOpen || backward || highlightItemId == -1) return
        val index = findItemPosition(listView, highlightItemId)
        highlightItemId = -1
        if (index >= 0) listView.highlightRow { index }
    }

    private fun findItemPosition(lv: UniversalRecyclerView, target: Int): Int {
        var i = 0
        while (true) {
            val item = lv.adapter.getItem(i) ?: return -1
            if (item.id == target) return i
            i++
        }
    }

    private var keyboardOverlap = 0

    // entiny: edge-to-edge screens ignore adjustResize and the stock insets drop the keyboard height
    override fun onInsetsInternal(view: View, windowInsets: WindowInsetsCompat): WindowInsetsCompat {
        val keyboard = windowInsets.getInsets(WindowInsetsCompat.Type.ime()).bottom
        val system = AndroidUtilities.getDefaultWindowInsets(windowInsets, false).bottom
        val overlap = (keyboard - system).coerceAtLeast(0)
        val raised = overlap > keyboardOverlap
        keyboardOverlap = overlap
        val result = super.onInsetsInternal(view, windowInsets)
        if (raised) revealFocusedField()
        return result
    }

    private fun revealFocusedField() {
        val list = listView ?: return
        list.post {
            val field = list.findFocus() as? EditText ?: return@post
            field.requestRectangleOnScreen(Rect(0, 0, field.width, field.height))
        }
    }

    override fun onInsets(left: Int, top: Int, right: Int, bottom: Int) {
        stickyButtonContainer?.setPadding(dp(16), dp(8), dp(16), dp(8) + bottom)
        updateListPadding()
    }

    protected open fun getListExtraBottomPadding(): Int =
        if (stickyButtonContainer != null) dp(STICKY_BUTTON_HEIGHT) else 0

    protected fun updateListPadding() {
        val headerTop = mSystemInsets.top + ActionBar.getCurrentActionBarHeight()
        header?.let { column ->
            val params = column.layoutParams as FrameLayout.LayoutParams
            if (params.topMargin != headerTop) {
                params.topMargin = headerTop
                column.layoutParams = params
            }
        }
        BaseFragmentSimpleGlass.setListViewParams(
            listView ?: return,
            mSystemInsets.top,
            mSystemInsets.bottom,
            ActionBar.getCurrentActionBarHeight() + (header?.takeIf { it.visibility == View.VISIBLE }?.height ?: 0),
            getListExtraBottomPadding() + keyboardOverlap,
        )
    }

    override fun onFragmentDestroy() {
        if (stickyButtonContainer != null) Bulletin.removeDelegate(this)
        super.onFragmentDestroy()
    }

    private var stickyButtonContainer: FrameLayout? = null

    protected fun attachStickyButton(rootView: View, button: View) {
        val container = FrameLayout(rootView.context).apply {
            setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite))
            setPadding(dp(16), dp(8), dp(16), dp(8) + mSystemInsets.bottom)
            addView(button, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 48f))
        }
        stickyButtonContainer = container
        (rootView as FrameLayout).addView(
            container,
            LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.BOTTOM)
        )
        updateListPadding()
        Bulletin.addDelegate(this, object : Bulletin.Delegate {
            override fun getBottomOffset(tag: Int): Int = stickyButtonContainer?.height ?: 0
        })
    }

    private fun dp(v: Int) = AndroidUtilities.dp(v.toFloat())

    protected fun postNotificationForAllAccounts(id: Int, vararg args: Any?) {
        for (i in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            if (UserConfig.getInstance(i).isClientActivated) {
                NotificationCenter.getInstance(i).postNotificationName(id, *args)
            }
        }
    }

    protected fun softRebuild() {
        LaunchActivity.instance?.rebuildAllFragments(false)
    }

    protected fun addSearch(
        id: Int = 0,
        locale: Locale = Locale.getDefault(),
        trim: Boolean = false,
        onExpand: ((Boolean) -> Unit)? = null,
        onQuery: (String) -> Unit,
    ): ActionBarMenuItem {
        val item = simpleActionBar.createMenu().addItem(id, R.drawable.outline_header_search).setIsSearchField(true)
        item.setSearchFieldHint(LocaleController.getString(R.string.Search))
        item.setActionBarMenuItemSearchListener(object : ActionBarMenuItem.ActionBarMenuItemSearchListener() {
            override fun onSearchExpand() {
                onExpand?.invoke(true)
            }

            override fun onSearchCollapse() {
                onExpand?.invoke(false)
            }

            override fun onTextChanged(editText: EditText) {
                val text = editText.text.toString()
                onQuery((if (trim) text.trim() else text).lowercase(locale))
            }
        })
        return item
    }

    protected fun mkTwoLineEntry(id: Int, iconRes: Int, title: CharSequence, subtitle: CharSequence, chevron: Boolean = false): UItem =
        TwoLineEntryCell.Factory.of(id, iconRes, title, subtitle, chevron)

    protected fun setCellChecked(view: View, checked: Boolean) {
        when (view) {
            is NotificationsCheckCell -> view.isChecked = checked
            is TextCheckCell -> view.isChecked = checked
            else -> view.updateSettingsCheck(checked)
        }
    }

    fun rebuildAll() {
        val lm = listView.layoutManager
        val position = lm.findFirstVisibleItemPosition()
        val offset = lm.findViewByPosition(position)?.let { it.top - listView.paddingTop } ?: 0
        LaunchActivity.instance?.rebuildAllFragments(true)
        if (position >= 0) listView?.layoutManager?.scrollToPositionWithOffset(position, offset)
    }

    protected fun invalidateVisibleRows() {
        fun walk(view: View) {
            view.invalidate()
            if (view is ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
        }
        walk(listView ?: return)
    }

    fun showRestartBulletin() {
        BulletinFactory.of(this)
            .createSimpleBulletin(
                R.raw.chats_infotip,
                LocaleController.getString(R.string.InuRestartRequired),
                LocaleController.getString(R.string.InuRestartNow)
            ) {
                val activity = parentActivity ?: return@createSimpleBulletin
                InuUtils.restartApp(activity)
            }
            .show()
    }

    protected fun showRestartBulletinOnExit() {
        val activity = parentActivity ?: LaunchActivity.instance ?: return
        BulletinFactory.global()
            .createSimpleBulletin(
                R.raw.chats_infotip,
                LocaleController.getString(R.string.InuRestartRequired),
                LocaleController.getString(R.string.InuRestartNow)
            ) { InuUtils.restartApp(activity) }
            .show()
    }

    protected fun mkTwoLineCheckItem(
        id: Int,
        textRes: Int,
        infoRes: Int,
        checked: Boolean,
        experimental: Boolean = false,
        split: Boolean = false,
        slug: String = "",
    ): UItem {
        val text = SettingsBadge.title(LocaleController.getString(textRes), slug = slug, experimental = experimental)
        val subtext = if (infoRes == 0) null else LocaleController.getString(infoRes)
        // #if PLUGINS
        return CheckCellFactory.of(id, text, subtext, null, checked, null, multiline = subtext != null, split = split)
            .apply { flags = flags or ButtonCellFactory.FLAG_WRAP_TITLE }
        // #else
        return UItem.asButtonCheck(id, text, subtext).also {
            it.checked = checked
            it.bind = Utilities.Callback { view ->
                if (view !is NotificationsCheckCell) return@Callback
                view.setTextAndValueAndCheck(text, subtext, checked, 0, subtext != null, view.needDivider)
                view.setDrawLine(split)
            }
        }
        // #endif
    }

    internal fun mkSubPageButton(id: Int, text: CharSequence): UItem =
        ButtonCellFactory.setting(id, text).onBind(bindSubPageArrow)

    protected fun mkSubPageButton(id: Int, text: CharSequence, value: CharSequence?): UItem =
        ButtonCellFactory.setting(id, text, value).onBind(bindSubPageArrow)

    protected fun mkSubPageButton(id: Int, iconRes: Int, text: CharSequence): UItem =
        ButtonCellFactory.setting(id, text, icon = iconRes).onBind(bindSubPageArrow)

    protected fun mkSplitCheckItem(
        id: Int,
        textRes: Int,
        infoRes: Int,
        checked: Boolean,
    ): UItem = mkTwoLineCheckItem(id, textRes, infoRes, checked, split = true)

    override fun onLongClick(item: UItem, view: View, position: Int, x: Float, y: Float): Boolean {
        val opts = ItemOptions.makeOptions(this, view).setLongPressSelectionEnabled(false)
        val hasText = hasTruncatedText(view) && addFullTextOption(opts, item)
        opts.addGapIf(hasText && SearchRegistry.deepLinkForItemId(item.id) != null)
        val hasLink = addCopyLinkOption(opts, item)
        if (!hasText && !hasLink) return false
        opts.show()
        return true
    }

    protected fun hasTruncatedText(view: View): Boolean {
        when (view) {
            is TextView -> {
                val layout = view.layout ?: return false
                val text = view.text ?: return false
                for (i in 0 until layout.lineCount) {
                    if (layout.getEllipsisCount(i) > 0) return true
                }
                return layout.lineCount == 1 &&
                    Layout.getDesiredWidth(text, view.paint) > layout.width + 1
            }
            is SimpleTextView -> {
                val text = view.text ?: return false
                val shownWidth = view.textWidth
                if (shownWidth > view.width - view.paddingLeft - view.paddingRight) return true
                return Layout.getDesiredWidth(text, view.textPaint) > shownWidth + AndroidUtilities.dp(1f)
            }
            is ViewGroup -> {
                for (i in 0 until view.childCount) {
                    if (hasTruncatedText(view.getChildAt(i))) return true
                }
            }
        }
        return false
    }

    protected fun addFullTextOption(opts: ItemOptions, item: UItem): Boolean {
        val maxWidth = AndroidUtilities.dp(280f)
        var added = false
        if (!item.text.isNullOrEmpty()) {
            opts.addText(item.text, 14, maxWidth)
            added = true
        }
        if (!item.subtext.isNullOrEmpty()) {
            opts.addText(item.subtext, 13, maxWidth)
            added = true
        }
        return added
    }

    protected fun addCopyLinkOption(opts: ItemOptions, item: UItem): Boolean {
        val link = SearchRegistry.deepLinkForItemId(item.id) ?: return false
        opts.add(R.drawable.msg_link, LocaleController.getString(R.string.CopyLink)) {
            val cm = ApplicationLoader.applicationContext
                .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("label", link))
            BulletinFactory.of(this).createCopyLinkBulletin().show()
        }
        return true
    }

    companion object {
        private const val STICKY_BUTTON_HEIGHT = 64

        private val bindSubPageArrow = Utilities.Callback<View> { view ->
            val cell = view as? TextCell ?: return@Callback
            cell.valueImageView.apply {
                setImageResource(R.drawable.msg_arrowright)
                scaleX = if (LocaleController.isRTL) -1f else 1f // plain bitmap, never auto-mirrored
                colorFilter = PorterDuffColorFilter(
                    Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon),
                    PorterDuff.Mode.MULTIPLY,
                )
                visibility = View.VISIBLE
            }
        }

        /** [string] with a small pill of [tag] after it, the way settings badge an experiment */
        fun appendTag(string: CharSequence, tag: CharSequence, color: Int): CharSequence {
            val text = SpannableStringBuilder(string)
            text.append("  ")
            val start = text.length
            text.append(tag)
            text.setSpan(android.text.style.ForegroundColorSpan(color), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            return text
        }
    }
}

internal fun View?.updateSettingsCheck(checked: Boolean) {
    when (this) {
        is SettingButtonCell -> setChecked(checked)
        is NotificationsCheckCell -> this.isChecked = checked
    }
}

internal fun View.isSettingsSwitchClick(x: Float): Boolean =
    (this as? SettingButtonCell)?.isOnSwitch(x)
        ?: if (LocaleController.isRTL) x < AndroidUtilities.dp(76f) else x > measuredWidth - AndroidUtilities.dp(76f)
