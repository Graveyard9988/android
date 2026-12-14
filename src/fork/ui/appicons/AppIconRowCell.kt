package desu.inugram.ui.appicons

import android.content.Context
import android.graphics.Rect
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController.formatString
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ActionBar.ThemeBind
import org.telegram.ui.Components.AppIconBulletinLayout
import org.telegram.ui.Components.Bulletin
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.Premium.PremiumFeatureBottomSheet
import org.telegram.ui.LauncherIconController.LauncherIcon
import org.telegram.ui.PremiumPreviewFragment
import java.util.WeakHashMap

class AppIconRowCell(context: Context, private val fragment: BaseFragment) : LinearLayout(context) {
    private val provider = fragment.resourceProvider
    private val icons = LinearLayout(context)
    private val toggle = TextView(context)
    private val tiles = ArrayList<AppIconCell>()
    private var choices = emptyList<LauncherIcon>()
    private var columns = 0
    private var active = AppIcons.current()
    private var expanded = expandedByFragment[fragment] == true
    private val iconChanged: () -> Unit = ::refreshIcons

    init {
        orientation = VERTICAL
        setPadding(dp(12f), dp(12f), dp(12f), dp(4f))
        ThemeBind.backgroundColor(this, Theme.key_windowBackgroundWhite, provider)

        val heading = TextView(context).apply {
            text = getString(R.string.AppIcon)
            textSize = 15f
            typeface = AndroidUtilities.bold()
            setPadding(dp(8f), 0, dp(8f), dp(8f))
            ThemeBind.textColor(this, Theme.key_windowBackgroundWhiteBlackText, provider)
        }
        addView(heading, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        icons.orientation = VERTICAL
        addView(icons, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        toggle.gravity = Gravity.CENTER
        toggle.minHeight = dp(48f)
        toggle.textSize = 14f
        toggle.typeface = AndroidUtilities.bold()
        toggle.isFocusable = true
        toggle.background = Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector, provider))
        ThemeBind.textColor(toggle, Theme.key_windowBackgroundWhiteBlueText, provider)
        toggle.setOnClickListener {
            expanded = !expanded
            expandedByFragment[fragment] = expanded
            bindGrid()
            if (!expanded) {
                post { requestRectangleOnScreen(Rect(0, 0, width, height), true) }
            }
        }
        addView(toggle, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        AppIcons.addChangeListener(iconChanged)
        refreshIcons()
    }

    override fun onDetachedFromWindow() {
        AppIcons.removeChangeListener(iconChanged)
        super.onDetachedFromWindow()
    }

    private fun refreshIcons() {
        val current = AppIcons.current()
        val available = AppIcons.available(fragment.currentAccount)
        val isExpanded = expandedByFragment[fragment] == true
        val needsGrid = available != choices || expanded != isExpanded || !isExpanded && current != active
        choices = available
        active = current
        expanded = isExpanded
        if (needsGrid) bindGrid() else refreshSelection()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availableWidth = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val count = (availableWidth / dp(78f)).coerceIn(2, 6)
        if (columns != count) {
            columns = count
            bindGrid()
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun bindGrid() {
        if (columns == 0) return
        val canExpand = choices.size > columns
        toggle.visibility = if (canExpand) VISIBLE else GONE
        toggle.text = getString(if (expanded) R.string.ShowLess else R.string.ShowMore)

        val visible = if (!canExpand || expanded) choices else {
            val firstRow = choices.take(columns)
            if (active in choices && active !in firstRow) firstRow.dropLast(1) + active else firstRow
        }
        val reusable = tiles.associateBy { it.icon }
        icons.removeAllViews()
        tiles.clear()
        for (rowIcons in visible.chunked(columns)) {
            val row = LinearLayout(context)
            for (icon in rowIcons) {
                val tile = reusable[icon] ?: AppIconCell(context, provider, icon).apply {
                    setOnClickListener { selectIcon(icon) }
                }
                (tile.parent as? LinearLayout)?.removeView(tile)
                tiles.add(tile)
                row.addView(tile, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            }
            row.weightSum = columns.toFloat()
            icons.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        refreshSelection()
    }

    private fun refreshSelection() {
        for (tile in tiles) {
            tile.isEnabled = !AppIcons.isApplying
            tile.bindSelection(tile.icon == active)
        }
    }

    private fun selectIcon(icon: LauncherIcon) {
        if (AppIcons.isApplying || icon == active) return
        if (AppIcons.locked(icon)) {
            fragment.showDialog(PremiumFeatureBottomSheet(fragment, PremiumPreviewFragment.PREMIUM_FEATURE_APPLICATION_ICONS, true))
            return
        }
        AppIcons.apply(icon) { applied ->
            if (!fragment.isLastFragment || fragment.parentActivity == null) return@apply
            if (applied) {
                val layout = AppIconBulletinLayout(context, icon, provider)
                if (icon == LauncherIcon.DISGUISE) {
                    layout.textView.text = AndroidUtilities.replaceTags(formatString(R.string.AppIconChangedTo, AppIcons.title(icon)))
                }
                Bulletin.make(fragment, layout, Bulletin.DURATION_SHORT).show()
            } else {
                BulletinFactory.of(fragment).createSimpleBulletin(R.raw.error, getString(R.string.ErrorOccurred)).show()
            }
        }
        refreshSelection()
    }

    private companion object {
        val expandedByFragment = WeakHashMap<BaseFragment, Boolean>()
    }
}
