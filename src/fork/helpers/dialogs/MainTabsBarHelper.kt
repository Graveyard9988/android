package desu.inugram.helpers.dialogs

import android.content.Context
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import desu.inugram.helpers.theme.M3MainTabsHelper
import desu.inugram.helpers.theme.MainTabsV2Helper
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ActionBar.ThemeDescription
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl
import org.telegram.ui.Components.glass.GlassTabView
import org.telegram.ui.DialogsActivity
import org.telegram.ui.MainTabsLayout
import kotlin.math.max
import kotlin.math.min

object MainTabsBarHelper {
    class Bar internal constructor(
        private val wrapper: FrameLayout,
        private val tabsView: MainTabsLayout,
        internal val container: LinearLayout,
        private val searchContainer: FrameLayout?,
        private val searchButton: FrameLayout?,
        private val searchBackground: BlurredBackgroundDrawable?,
        private val searchIcon: ImageView?,
    ) {
        val hasSearchButton: Boolean
            get() = searchContainer != null

        fun setHidden() {
            container.visibility = View.GONE
        }

        fun setSearchVisibility(factor: Float) {
            val container = searchContainer ?: return
            val button = searchButton ?: return
            val visible = factor > 0f
            button.isClickable = visible
            button.isEnabled = visible
            container.alpha = factor
            container.visibility = if (visible) View.VISIBLE else View.GONE
        }

        fun updateColors(resourceProvider: Theme.ResourcesProvider?) {
            searchBackground?.updateColors()
            searchIcon?.colorFilter = PorterDuffColorFilter(
                Theme.getColor(Theme.key_glass_tabUnselected, resourceProvider),
                PorterDuff.Mode.SRC_IN,
            )
        }

        fun reposition() {
            if (M3MainTabsHelper.isEnabled) {
                container.translationX = 0f
                return
            }
            val tabsLp = tabsView.layoutParams as? LinearLayout.LayoutParams ?: return
            val wrapperWidth = wrapper.width - wrapper.paddingLeft - wrapper.paddingRight
            if (wrapperWidth <= 0) return
            val showSearch = searchContainer != null && searchContainer.visibility != View.GONE
            val searchWidth = if (showSearch) searchContainer.layoutParams.width else 0
            val searchStartMargin = if (showSearch) -dp(max(0, MainTabsHelper.mainTabsMargin - 4).toFloat()) else 0
            val searchEndMargin = if (showSearch) dp(4f) else 0
            val containerPadding = container.paddingLeft + container.paddingRight
            val outerInset = dp(min(DialogsActivity.MAIN_TABS_MARGIN, 6).toFloat())
            val availableWidth = max(0, wrapperWidth - containerPadding - searchWidth - searchStartMargin - searchEndMargin - outerInset * 2)
            val tabsWidth = if (tabsView.inu_widthMode != 0) availableWidth else min(dp(MainTabsHelper.tabsViewWidth.toFloat()), availableWidth)
            if (tabsLp.width != tabsWidth) {
                tabsLp.width = tabsWidth
                tabsView.layoutParams = tabsLp
            }
            if (showSearch) {
                val backgroundPadding = dp(MainTabsHelper.mainTabsMargin - 0.334f)
                val leftVisualPadding = container.paddingLeft + backgroundPadding
                val rightVisualPadding = container.paddingRight + searchEndMargin
                container.translationX = (rightVisualPadding - leftVisualPadding) / 2f
            } else {
                container.translationX = 0f
            }
        }
    }

    @JvmStatic
    fun attach(
        context: Context,
        resourceProvider: Theme.ResourcesProvider?,
        tabsViewWrapper: FrameLayout,
        tabsView: MainTabsLayout,
        searchTab: GlassTabView?,
        blurFactory: BlurredBackgroundDrawableViewFactory,
        mainTabsMargin: Int,
        tabsViewWidth: Int,
    ): Bar {
        var searchContainer: FrameLayout? = null
        var searchButton: FrameLayout? = null
        var searchBackground: BlurredBackgroundDrawable? = null
        var searchIcon: ImageView? = null

        if (MainTabsHelper.isSearchTabSeparate()) {
            searchContainer = FrameLayout(context).apply {
                clipChildren = false
                clipToPadding = false
            }
            searchButton = FrameLayout(context).apply {
                clipChildren = false
                clipToPadding = false
                isClickable = true
                contentDescription = getString(R.string.Search)
                setOnClickListener { searchTab?.performClick() }
                setOnLongClickListener { searchTab?.performLongClick() == true }
            }
            searchBackground = blurFactory.create(
                searchButton,
                BlurredBackgroundProviderImpl.inu_mainTabs(resourceProvider, MainTabsHelper.isIos),
            ).apply {
                setRadius(dp(26f).toFloat())
                setPadding(dp(0.334f))
            }
            searchButton.background = searchBackground
            searchIcon = ImageView(context).apply {
                setImageResource(R.drawable.outline_header_search)
                val p = dp(13f)
                setPadding(p, p, p, p)
                colorFilter = PorterDuffColorFilter(
                    Theme.getColor(Theme.key_glass_tabUnselected, resourceProvider),
                    PorterDuff.Mode.SRC_IN,
                )
            }
            searchButton.addView(searchIcon, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))
            searchContainer.addView(searchButton, LayoutHelper.createFrame(52, 52, Gravity.CENTER))
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(2f), 0, dp(2f), 0)
        }
        M3MainTabsHelper.applyTabsBar(container)
        val baseTabsLp = LinearLayout.LayoutParams(
            if (MainTabsHelper.hasCustomWidth) LayoutHelper.WRAP_CONTENT else dp(tabsViewWidth.toFloat()),
            LayoutHelper.MATCH_PARENT,
        )
        container.addView(tabsView, MainTabsV2Helper.tabsLayoutParams(M3MainTabsHelper.tabsLayoutParams(baseTabsLp)))
        if (searchContainer != null) {
            val searchParams = LinearLayout.LayoutParams(dp(52f), LayoutHelper.MATCH_PARENT).apply {
                marginStart = -dp(max(0, mainTabsMargin - 4).toFloat())
                marginEnd = dp(4f)
            }
            container.addView(searchContainer, searchParams)
        }

        val bar = Bar(tabsViewWrapper, tabsView, container, searchContainer, searchButton, searchBackground, searchIcon)
        val onLayout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> bar.reposition() }
        container.addOnLayoutChangeListener(onLayout)
        tabsViewWrapper.addView(
            container,
            LayoutHelper.createFrame(
                if (M3MainTabsHelper.isEnabled) LayoutHelper.MATCH_PARENT else LayoutHelper.WRAP_CONTENT,
                MainTabsHelper.mainTabsBarHeight,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ),
        )
        tabsViewWrapper.addOnLayoutChangeListener(onLayout)
        return bar
    }

    @JvmStatic
    fun applyInsets(
        bar: Bar?,
        tabsViewWrapper: FrameLayout,
        tabsView: MainTabsLayout,
        left: Int,
        right: Int,
        navigationBarHeight: Int,
    ) {
        if (!M3MainTabsHelper.applyTabsInsets(tabsViewWrapper, tabsView, left, right, navigationBarHeight)) {
            val iosSidePadding = MainTabsHelper.iosSidePaddingExtra
            tabsViewWrapper.setPadding(left + iosSidePadding, 0, right + iosSidePadding, navigationBarHeight + MainTabsHelper.bottomLiftPx)
        } else if (bar != null) {
            val barLp = bar.container.layoutParams
            val barHeight = dp(MainTabsHelper.mainTabsHeight.toFloat()) + navigationBarHeight
            if (barLp.height != barHeight) {
                barLp.height = barHeight
                bar.container.layoutParams = barLp
            }
        }
        bar?.reposition()
    }

    @JvmStatic
    fun addThemeDescriptions(
        bar: Bar?,
        descriptions: ArrayList<ThemeDescription>,
        delegate: ThemeDescription.ThemeDescriptionDelegate,
    ) {
        if (bar?.hasSearchButton == true) {
            descriptions.add(ThemeDescription(null, 0, null, null, null, delegate, Theme.key_glass_tabUnselected))
        }
    }
}
