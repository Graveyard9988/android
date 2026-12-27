@file:Suppress("DEPRECATION")

package desu.inugram.helpers.theme

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.INavigationLayout
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.ChatActivityEnterView
import org.telegram.ui.Components.ChatActivityTopPanelLayout
import org.telegram.ui.Components.CubicBezierInterpolator
import org.telegram.ui.Components.FilterTabsView
import org.telegram.ui.Components.FragmentSearchField
import org.telegram.ui.Components.MentionsContainerView
import org.telegram.ui.Components.RecyclerListView
import org.telegram.ui.Components.SectionsScrollView
import org.telegram.ui.DialogsActivity
import org.telegram.ui.SearchTabsAndFiltersLayout
import org.telegram.utils.glass.BaseFragmentSimpleGlass
import desu.inugram.ui.ClassicBarDrawable
import org.telegram.utils.glass.source.GlassSource
import org.telegram.ui.Components.DialogsActivityTopPanelLayout
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory
import org.telegram.ui.Components.blur3.DownscaleScrollableNoiseSuppressor
import org.telegram.ui.Components.chat.ViewPositionWatcher
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl
import java.util.function.BooleanSupplier
import kotlin.math.ceil
import kotlin.math.max

object NonIslandHelper {
    @JvmStatic
    fun foldersBar(): Boolean = InuConfig.NON_ISLAND_FOLDERS_BAR.value

    @JvmStatic
    fun sharedMediaTabs(): Boolean = InuConfig.NON_ISLAND_SHARED_MEDIA_TABS.value

    @JvmStatic
    fun globalSearch(): Boolean = InuConfig.NON_ISLAND_GLOBAL_SEARCH.value

    @JvmStatic
    fun chatElements(): Boolean = InuConfig.NON_ISLAND_CHAT_ELEMENTS.value

    @JvmStatic
    fun photoViewer(): Boolean = InuConfig.NON_ISLAND_PHOTO_VIEWER.value

    private val dimHoleOutline = Outline()
    private val dimHoleRect = Rect()
    private val dimHoleRectF = RectF()
    private val dimHolePath = Path()
    private val dimHoleLocation = IntArray(2)
    private val dimLocation = IntArray(2)

    @JvmStatic
    fun clipOutDimHole(canvas: Canvas, dimView: View, hole: View) {
        dimView.getLocationInWindow(dimLocation)
        hole.getLocationInWindow(dimHoleLocation)
        dimHoleOutline.setEmpty()
        hole.outlineProvider?.getOutline(hole, dimHoleOutline)
        if (Build.VERSION.SDK_INT < 24 || !dimHoleOutline.getRect(dimHoleRect)) dimHoleRect.set(0, 0, hole.width, hole.height)
        dimHoleRect.offset(dimHoleLocation[0] - dimLocation[0], dimHoleLocation[1] - dimLocation[1])
        val radius = if (Build.VERSION.SDK_INT >= 24) dimHoleOutline.radius.coerceAtLeast(0f) else 0f
        dimHolePath.rewind()
        dimHoleRectF.set(dimHoleRect)
        dimHolePath.addRoundRect(dimHoleRectF, radius, radius, Path.Direction.CW)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            canvas.clipOutPath(dimHolePath)
        } else {
            @Suppress("DEPRECATION")
            canvas.clipPath(dimHolePath, Region.Op.DIFFERENCE)
        }
    }

    @JvmStatic
    fun headers(): Boolean = InuConfig.NON_ISLAND_HEADERS.value

    @JvmStatic
    fun profileHeaders(): Boolean = headers() || sharedMediaTabs()

    @JvmStatic
    @JvmOverloads
    fun applyClassicHeaderBackground(
        header: View,
        list: View?,
        resourcesProvider: Theme.ResourcesProvider?,
        glass: BaseFragmentSimpleGlass,
        enabled: Boolean = headers(),
        isOnTop: BooleanSupplier? = null,
        shadowAnchor: View? = null,
    ): Boolean {
        if (!enabled) return false
        val background = ClassicHeaderBackground(glass.frostedFactory, header, resourcesProvider, list != null || isOnTop != null)
        header.background = background
        when (list) {
            is RecyclerView -> list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    background.setOnTop(!recyclerView.canScrollVertically(-1))
                }
            })
            is SectionsScrollView -> list.onScroll { background.setOnTop(!list.canScrollVertically(-1)) }
        }
        // the parent may be dispatching attach to its children right now: adding a sibling then skips the last one
        header.post {
            val parent = (shadowAnchor ?: header).parent as? ViewGroup ?: return@post
            val shadow = ClassicHeaderShadow(header, background, isOnTop)
            val index = if (shadowAnchor != null) parent.indexOfChild(shadowAnchor) else parent.indexOfChild(header) + 1
            parent.addView(shadow, index, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, shadow.background.intrinsicHeight))
        }
        return true
    }

    private class ClassicHeaderBackground(
        factory: BlurredBackgroundDrawableViewFactory,
        header: View,
        resourcesProvider: Theme.ResourcesProvider?,
        private val adaptive: Boolean,
    ) : ClassicBarDrawable(factory, header, resourcesProvider) {
        private var onTop = adaptive
        private var onTopFactor = if (adaptive) 1f else 0f
        private var animator: ValueAnimator? = null

        private val factor get() = if (adaptive && AndroidUtilities.isTablet()) 1f else onTopFactor
        val shadowAlpha get() = (1f - factor) * 0.5f

        fun setOnTop(value: Boolean) {
            if (onTop == value) return
            onTop = value
            animator?.cancel()
            animator = ValueAnimator.ofFloat(onTopFactor, if (value) 1f else 0f).apply {
                addUpdateListener {
                    onTopFactor = it.animatedValue as Float
                    invalidateSelf()
                }
                duration = 320
                interpolator = SpringMotion.select(CubicBezierInterpolator.EASE_OUT_QUINT)
                start()
            }
        }

        override fun getColor(): Int = ColorUtils.blendARGB(
            Theme.getColor(Theme.key_actionBarDefault, resourcesProvider),
            Theme.getColor(Theme.key_windowBackgroundGray, resourcesProvider),
            factor,
        )

        override fun getAlphaFactor(): Float = if (adaptive && !AndroidUtilities.isTablet()) 1f - onTopFactor else 1f
    }

    private class ClassicHeaderShadow(
        private val header: View,
        private val headerBackground: ClassicHeaderBackground,
        private val isOnTop: BooleanSupplier?,
    ) : View(header.context), ViewTreeObserver.OnPreDrawListener {
        private val location = IntArray(2)

        init {
            setBackgroundResource(R.drawable.header_shadow)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            viewTreeObserver.addOnPreDrawListener(this)
        }

        override fun onDetachedFromWindow() {
            viewTreeObserver.removeOnPreDrawListener(this)
            super.onDetachedFromWindow()
        }

        override fun onPreDraw(): Boolean {
            isOnTop?.let { headerBackground.setOnTop(it.asBoolean) }
            visibility = header.visibility
            var offset = 0
            val headerParent = header.parent as? View
            val ownParent = parent as? View
            if (headerParent != null && ownParent != null && headerParent !== ownParent) {
                headerParent.getLocationInWindow(location)
                offset = location[1]
                ownParent.getLocationInWindow(location)
                offset -= location[1]
            }
            translationY = header.y + header.height - top + offset
            alpha = header.alpha * headerBackground.shadowAlpha
            return true
        }
    }

    @JvmStatic
    fun chatInputRowHeight(): Int =
        if (chatElements() || (InuConfig.IOS_INPUT_APPEARANCE.value && !InuConfig.COMPACT_INPUT_SIZE.value)) 48 else 44

    @JvmStatic
    fun chatSendIcon(): Int = if (chatElements()) R.drawable.ic_send else R.drawable.send_plane_24

    @JvmStatic
    fun createInputButtonSelector(color: Int): Drawable =
        if (chatElements()) Theme.createSelectorDrawable(color)
        else Theme.createInsetRoundRectDrawable(color, dp(19f).toFloat(), dp(1f), dp(3f))

    @JvmStatic
    fun applySendButtonRipple(button: View, frameWidthDp: Int, color: Int) {
        if (!chatElements()) return
        val box = dp(ChatActivityEnterView.DEFAULT_HEIGHT.toFloat())
        val inset = dp(3f)
        button.background = Theme.createInsetRoundRectDrawable(
            color,
            (box - inset * 2) / 2f,
            dp(frameWidthDp.toFloat()) - box + inset, inset, inset, inset,
        )
    }

    @JvmStatic
    fun needChatLightNavBar(
        inputBubbleHeight: Float,
        resourcesProvider: Theme.ResourcesProvider?,
    ): Boolean? {
        if (!chatElements()) return null
        if (inputBubbleHeight <= 0f) return null
        val color = Theme.getColor(Theme.key_chat_messagePanelBackground, resourcesProvider)
        return AndroidUtilities.computePerceivedBrightness(color) <= 0.9f
    }

    @JvmStatic
    fun needChatLightStatusBar(resourcesProvider: Theme.ResourcesProvider?): Boolean? {
        if (!chatElements()) return null
        val color = Theme.getColor(Theme.key_chat_topPanelBackground, resourcesProvider)
        return AndroidUtilities.computePerceivedBrightness(color) > 0.721f
    }

    const val ATTACH_TAB_SHADOW_DP = 3f

    @JvmStatic
    fun applyChatAttachTabBar(
        wrapper: FrameLayout,
        recyclerView: RecyclerListView,
        factory: BlurredBackgroundDrawableViewFactory,
        resourcesProvider: Theme.ResourcesProvider?,
    ) {
        if (!chatElements()) return
        val shadow = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(Theme.multAlpha(Theme.getColor(Theme.key_dialogShadowLine, resourcesProvider), 0.5f), 0))
        wrapper.background = LayerDrawable(arrayOf(shadow, ClassicBarDrawable(factory, wrapper, resourcesProvider, Theme.key_dialogBackground))).apply {
            setLayerGravity(0, Gravity.TOP or Gravity.FILL_HORIZONTAL)
            setLayerHeight(0, dp(ATTACH_TAB_SHADOW_DP))
            setLayerInsetTop(1, dp(ATTACH_TAB_SHADOW_DP))
        }
        wrapper.clipChildren = false
        recyclerView.clipToOutline = false
        recyclerView.outlineProvider = null
        val innerPaddingTop = dp(4f)
        val innerPadding = dp(6f)
        recyclerView.setPadding(innerPadding, innerPaddingTop, innerPadding, AndroidUtilities.navigationBarHeight)
        recyclerView.clipToPadding = false
        val recyclerLp = recyclerView.layoutParams as? FrameLayout.LayoutParams ?: return
        val shadowH = dp(ATTACH_TAB_SHADOW_DP)
        recyclerLp.topMargin = shadowH
        val lp = wrapper.layoutParams as? FrameLayout.LayoutParams ?: return
        lp.height = shadowH + dp(48f) + innerPaddingTop + AndroidUtilities.navigationBarHeight
        lp.bottomMargin = -AndroidUtilities.navigationBarHeight
    }

    // ShareAlert.java, ChatAttachAlert.java
    @JvmStatic
    fun createSheetBottomBar(
        container: ViewGroup,
        factory: BlurredBackgroundDrawableViewFactory,
        resourcesProvider: Theme.ResourcesProvider?,
        caption: View,
        captionTopOffset: () -> Float,
        sendButton: View,
        vararg others: View?,
    ): Boolean {
        if (!chatElements()) return false
        // SendButton draws its circle 2dp from the top of its 50dp box, the caption row is 48dp
        sendButton.translationY = dp(5f).toFloat()
        val tracked = listOf(caption) + others.filterNotNull()
        val index = tracked.minOf { view ->
            var child = view
            while (child.parent !== container) child = child.parent as View
            container.indexOfChild(child)
        }
        val bar = SheetBottomBar(container, factory, resourcesProvider, caption, captionTopOffset, tracked)
        container.addView(bar, index, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return true
    }

    private class SheetBottomBar(
        private val container: ViewGroup,
        factory: BlurredBackgroundDrawableViewFactory,
        resourcesProvider: Theme.ResourcesProvider?,
        private val caption: View,
        private val captionTopOffset: () -> Float,
        private val tracked: List<View>,
    ) : View(container.context), ViewTreeObserver.OnPreDrawListener {
        private val background = ClassicBarDrawable(factory, this, resourcesProvider, Theme.key_dialogBackground)
        private val shadow = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(Theme.multAlpha(Theme.getColor(Theme.key_dialogShadowLine, resourcesProvider), 0.5f), 0))
        private val scratchY = FloatArray(tracked.size)
        private val scratchAlpha = FloatArray(tracked.size)
        private var segments = FloatArray(tracked.size * 2)
        private var segmentCount = 0

        init {
            background.callback = this
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            viewTreeObserver.addOnPreDrawListener(this)
        }

        override fun onDetachedFromWindow() {
            viewTreeObserver.removeOnPreDrawListener(this)
            super.onDetachedFromWindow()
        }

        override fun onPreDraw(): Boolean {
            val originY = top + translationY
            var count = 0
            for (view in tracked) {
                var y = if (view === caption) captionTopOffset() else 0f
                var alpha = 1f
                var v = view
                while (v !== container && alpha > 0f) {
                    if (v.visibility != VISIBLE) alpha = 0f
                    alpha *= v.alpha
                    y += v.top + v.translationY
                    v = v.parent as? View ?: break
                }
                if (v === container && alpha > 0f) {
                    val relY = y - originY
                    var pos = count
                    while (pos > 0 && scratchY[pos - 1] > relY) {
                        scratchY[pos] = scratchY[pos - 1]
                        scratchAlpha[pos] = scratchAlpha[pos - 1]
                        pos--
                    }
                    scratchY[pos] = relY
                    scratchAlpha[pos] = alpha
                    count++
                }
            }
            var changed = count != segmentCount
            if (!changed) {
                for (i in 0 until count) {
                    if (segments[i * 2] != scratchY[i] || segments[i * 2 + 1] != scratchAlpha[i]) {
                        changed = true
                        break
                    }
                }
            }
            if (changed) {
                segmentCount = count
                for (i in 0 until count) {
                    segments[i * 2] = scratchY[i]
                    segments[i * 2 + 1] = scratchAlpha[i]
                }
                invalidate()
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            val count = segmentCount
            if (count == 0) return
            val bottom = ceil(container.height - top - translationY).toInt()
            var alpha = 0f
            for (i in 0 until count) {
                alpha = maxOf(alpha, segments[i * 2 + 1])
                val bandTop = segments[i * 2].toInt()
                val bandBottom = if (i + 1 < count) segments[i * 2 + 2].toInt() else bottom
                if (i == 0) {
                    drawWithAlpha(canvas, alpha, 0, bandTop - dp(ATTACH_TAB_SHADOW_DP), width, bandTop) {
                        shadow.setBounds(0, bandTop - dp(ATTACH_TAB_SHADOW_DP), width, bandTop)
                        shadow.draw(canvas)
                    }
                }
                if (bandBottom <= bandTop) continue
                drawWithAlpha(canvas, alpha, 0, bandTop, width, bandBottom) {
                    background.setBounds(0, bandTop, width, bandBottom)
                    background.draw(canvas)
                }
            }
        }

        private inline fun drawWithAlpha(canvas: Canvas, alpha: Float, left: Int, top: Int, right: Int, bottom: Int, draw: () -> Unit) {
            val saved = if (alpha < 1f) canvas.saveLayerAlpha(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), (alpha * 255).toInt()) else -1
            draw()
            if (saved >= 0) canvas.restoreToCount(saved)
        }

        override fun verifyDrawable(who: Drawable): Boolean = who === background || super.verifyDrawable(who)
    }

    const val FOLDERS_BAR_HEIGHT_DP = 44
    const val FOLDERS_BAR_OVERLAP_DP = 10

    @JvmStatic
    fun getFoldersBarOverlap(): Int = if (globalSearch()) dp(FOLDERS_BAR_OVERLAP_DP.toFloat()) else 0

    @JvmStatic
    fun getFoldersBarVisibleHeight(): Int = dp(FOLDERS_BAR_HEIGHT_DP.toFloat()) - getFoldersBarOverlap()

    @JvmStatic
    fun applyMd3TabsStyle(indicator: GradientDrawable, listView: RecyclerListView, selectorColor: Int) {
        val rad = AndroidUtilities.dpf2(3f)
        indicator.cornerRadii = floatArrayOf(rad, rad, rad, rad, 0f, 0f, 0f, 0f)
        listView.setSelectorType(42)
        listView.setSelectorRadius(16)
        listView.setSelectorDrawableColor(selectorColor)
    }

    @JvmStatic
    fun adjustMd3TabSelectorRect(rect: Rect) {
        val cy = rect.centerY()
        rect.top = cy - dp(16f)
        rect.bottom = cy + dp(16f)
        rect.inset(dp(2f), 0)
    }

    @JvmStatic
    @JvmOverloads
    fun setMd3TabIndicatorBounds(indicator: Drawable, indicatorX: Float, indicatorWidth: Float, height: Float, hideProgress: Float, atTop: Boolean = false) {
        val centerX = indicatorX + indicatorWidth / 2f
        val width = max(dp(24f).toFloat(), indicatorWidth - dp(2f) * 2)
        val hideOffset = hideProgress * dp(3f)
        val top = if (atTop) -hideOffset else height - dp(3f) + hideOffset
        indicator.setBounds(
            (centerX - width / 2f).toInt(),
            top.toInt(),
            (centerX + width / 2f).toInt(),
            (top + dp(3f)).toInt(),
        )
    }

    @JvmStatic
    fun applyFilterTabBar(tabsView: FilterTabsView, factory: BlurredBackgroundDrawableViewFactory, resourcesProvider: Theme.ResourcesProvider?) {
        if (!foldersBar()) return
        tabsView.setBlurredBackground(null)
        tabsView.inu_classicBackground = ClassicBarDrawable(factory, tabsView, resourcesProvider, drawBottomDivider = true)
            .apply { externalBlur = true }
        tabsView.setPadding(0, 0, 0, 0)
        tabsView.inu_setTabsHeight(FOLDERS_BAR_HEIGHT_DP)
        val lp = tabsView.layoutParams as? FrameLayout.LayoutParams ?: return
        lp.leftMargin = 0
        lp.rightMargin = 0
    }

    @JvmStatic
    fun moveFilterTabBarToBottom(tabsView: FilterTabsView, aboveMaterialTabs: Boolean) {
        (tabsView.layoutParams as FrameLayout.LayoutParams).gravity = Gravity.BOTTOM
        val background = tabsView.inu_classicBackground ?: return
        background.drawBottomDivider = false
        background.drawTopDivider = true
        if (aboveMaterialTabs) {
            background.colorKey = Theme.key_glass_targetMainTabs
            background.blurredColorProvider = BlurredBackgroundProviderImpl.mainTabs(background.resourcesProvider)
        }
        tabsView.inu_indicatorAtTop = true
        val rad = AndroidUtilities.dpf2(3f)
        (tabsView.selectorDrawable as GradientDrawable).cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, rad, rad, rad, rad)
    }

    // the header and the bars under it get one blur and their tints in one canvas. separate blurs (own drawables, or
    // even the same source drawn once per bar with its own clip) come out slightly different and the seams shimmer
    @JvmStatic
    fun drawTopBarsBlur(canvas: Canvas, source: GlassSource?, headerTop: Int, width: Int, searchField: FragmentSearchField?, filterTabs: FilterTabsView?, topPanel: DialogsActivityTopPanelLayout?) {
        if (source == null) return
        var count = 0
        fun addBar(view: View?, background: ClassicBarDrawable?, height: Float, alpha: Float) {
            if (view == null || !view.isVisible || background == null || !background.externalBlur || !background.isBlurred) return
            val top = view.y
            val bottom = top + height
            if (bottom <= top || alpha <= 0f) return
            var pos = count
            while (pos > 0 && blurSegments[pos - 1].top > top) {
                val dst = blurSegments[pos]
                val src = blurSegments[pos - 1]
                dst.set(src.background!!, src.top, src.bottom, src.alpha)
                pos--
            }
            blurSegments[pos].set(background, top, bottom, alpha)
            count++
        }
        addBar(searchField, searchField?.inu_classicBackground, searchField?.height?.toFloat() ?: 0f, searchField?.alpha ?: 0f)
        addBar(filterTabs, filterTabs?.inu_classicBackground, filterTabs?.height?.toFloat() ?: 0f, filterTabs?.alpha ?: 0f)
        if (topPanel != null) {
            addBar(topPanel, topPanel.inu_classicBackground, topPanel.getAnimatedHeightWithPadding(0f), topPanel.alpha * topPanel.metadata.totalVisibility)
        }
        if (count == 0) return
        val firstTop = blurSegments[0].top
        val firstBg = blurSegments[0].background!!
        if (headerTop < firstTop) {
            for (i in count downTo 1) {
                val src = blurSegments[i - 1]
                blurSegments[i].set(src.background!!, src.top, src.bottom, src.alpha)
            }
            blurSegments[0].set(firstBg, headerTop.toFloat(), firstTop, 1f)
            count++
        }
        drawBlurSegments(canvas, source, width.toFloat(), count)
        clearBlurSegments(count)
    }

    // how far the stock frosted blur (40dp radius) samples: content nearer to a bar than this must be captured, or the
    // blur clamps the capture's edge row and anything entering it pops in
    @JvmStatic
    fun getFrostedBlurReach(): Int = ceil(3 * DownscaleScrollableNoiseSuppressor.convertRadiusToSigma(AndroidUtilities.dpf2(40f))).toInt()

    // the bottom bar and the screen under it are one surface, the main tabs' background included
    @JvmStatic
    fun drawBottomBarsBlur(canvas: Canvas, source: GlassSource?, width: Int, height: Int, filterTabs: FilterTabsView, belowAlpha: Float) {
        val background = filterTabs.inu_classicBackground ?: return
        val blurSource = source?.takeIf { background.isBlurred }
        val barTop = filterTabs.y
        val barBottom = barTop + filterTabs.height
        var count = 0
        if (blurSource != null && filterTabs.isVisible && barBottom > barTop && filterTabs.alpha > 0f) {
            blurSegments[count++].set(background, barTop, barBottom, filterTabs.alpha)
        }
        val bottomEdge = height.toFloat()
        if (bottomEdge > barBottom && belowAlpha > 0f) {
            blurSegments[count++].set(background, barBottom, bottomEdge, belowAlpha)
        }
        if (count == 0) return
        if (blurSource != null) {
            drawBlurSegments(canvas, blurSource, width.toFloat(), count)
            clearBlurSegments(count)
            return
        }
        for (i in 0 until count) {
            val segment = blurSegments[i]
            segment.background!!.drawTint(canvas, 0f, segment.top, width.toFloat(), segment.bottom, (segment.alpha * 255).toInt())
        }
        clearBlurSegments(count)
    }

    private val listRect = RectF()

    @JvmStatic
    fun clipChatBlurCaptureToScrolledContent(canvas: Canvas, captureRect: RectF, list: RecyclerView, root: View) {
        if (!chatElements() || captureRect.centerY() < root.height / 2f) return
        val layoutManager = list.layoutManager as? LinearLayoutManager ?: return
        val itemCount = list.adapter?.itemCount ?: return
        val newestItem = layoutManager.findViewByPosition(if (layoutManager.reverseLayout) 0 else itemCount - 1) ?: return
        if (!ViewPositionWatcher.computeRectInParent(list, root, listRect)) return
        clipCaptureToListBottom(canvas, list, newestItem)
    }

    // listRect holds the list's rect in the capture's coordinates
    private fun clipCaptureToListBottom(canvas: Canvas, list: RecyclerView, edgeItem: View) {
        val restBottom = list.height - list.paddingBottom
        val scrolled = edgeItem.bottom + edgeItem.translationY - restBottom
        if (scrolled < getFrostedBlurReach()) canvas.clipRect(listRect.left, listRect.top + restBottom - max(0f, scrolled), listRect.right, listRect.bottom)
    }

    // the blur samples past a bar's edge, so at a list's end the edge item leaks into the bar with nothing under it yet.
    // near an end, only as much content past the item's resting edge is captured as has scrolled under the bar.
    // rows above the top item (hidden archive) sit under the header by design and are never captured
    @JvmStatic
    fun clipBlurCaptureToScrolledContent(canvas: Canvas, captureRect: RectF, list: RecyclerView, root: View, filterTabsAtBottom: Boolean, topIndex: Int, topRestOffset: Float) {
        val atBottom = captureRect.centerY() > root.height / 2f
        if (if (atBottom) !filterTabsAtBottom || !foldersBar() else !globalSearch() && !foldersBar()) return
        val itemCount = list.adapter?.itemCount ?: return
        val edgeItem = list.layoutManager?.findViewByPosition(if (atBottom) itemCount - 1 else topIndex) ?: return
        if (!ViewPositionWatcher.computeRectInParent(list, root, listRect)) return
        val reach = getFrostedBlurReach()
        if (atBottom) {
            clipCaptureToListBottom(canvas, list, edgeItem)
        } else {
            val edgeTop = edgeItem.top + edgeItem.translationY
            val restTop = list.paddingTop + topRestOffset
            val scrolled = restTop - edgeTop
            canvas.clipRect(
                listRect.left, listRect.top + if (topIndex > 0) edgeTop else 0f,
                listRect.right, if (scrolled < reach) listRect.top + restTop + max(0f, scrolled) else listRect.bottom,
            )
        }
    }

    private val blurSegments = Array(4) { BlurSegment() }

    private fun clearBlurSegments(count: Int) {
        for (i in 0 until count) blurSegments[i].background = null
    }

    private fun drawBlurSegments(canvas: Canvas, source: GlassSource, right: Float, count: Int) {
        var contiguousOpaque = true
        for (i in 0 until count) {
            if (blurSegments[i].alpha < 1f) {
                contiguousOpaque = false
                break
            }
            if (i + 1 < count && blurSegments[i + 1].top > blurSegments[i].bottom) {
                contiguousOpaque = false
                break
            }
        }
        if (contiguousOpaque) {
            val top = blurSegments[0].top
            var bottom = blurSegments[0].bottom
            for (i in 1 until count) {
                if (blurSegments[i].bottom > bottom) bottom = blurSegments[i].bottom
            }
            val saved = canvas.save()
            canvas.clipRect(0f, top, right, bottom)
            source.draw(canvas, 0f, top, right, bottom)
            canvas.restoreToCount(saved)
            var tinted = top
            for (i in 0 until count) {
                val segment = blurSegments[i]
                if (segment.bottom <= tinted) continue
                segment.background!!.drawTint(canvas, 0f, maxOf(segment.top, tinted), right, segment.bottom, 255)
                tinted = segment.bottom
            }
            return
        }
        for (i in 0 until count) {
            val segment = blurSegments[i]
            val saved = if (segment.alpha < 1f) canvas.saveLayerAlpha(0f, segment.top, right, segment.bottom, (segment.alpha * 255).toInt()) else canvas.save()
            canvas.clipRect(0f, segment.top, right, segment.bottom)
            source.draw(canvas, 0f, segment.top, right, segment.bottom)
            segment.background!!.drawTint(canvas, 0f, segment.top, right, segment.bottom, 255)
            canvas.restoreToCount(saved)
        }
    }

    private class BlurSegment {
        var background: ClassicBarDrawable? = null
        var top: Float = 0f
        var bottom: Float = 0f
        var alpha: Float = 0f

        fun set(background: ClassicBarDrawable, top: Float, bottom: Float, alpha: Float) {
            this.background = background
            this.top = top
            this.bottom = bottom
            this.alpha = alpha
        }
    }

    @JvmStatic
    fun applyGlobalSearchBar(field: FragmentSearchField, factory: BlurredBackgroundDrawableViewFactory, resourcesProvider: Theme.ResourcesProvider?) {
        if (!globalSearch()) return
        field.setupBlurredBackground(null)
        field.inu_classicBackground = ClassicBarDrawable(factory, field, resourcesProvider).apply { externalBlur = true }
        val lp = field.layoutParams as? FrameLayout.LayoutParams
        if (lp != null) {
            lp.leftMargin = 0
            lp.rightMargin = 0
        }
        updateGlobalSearchBarInsets(field)
    }

    // entiny: re-apply on inset changes because statusBarHeight is 0 at createView under non-legacy insets
    @JvmStatic
    fun updateGlobalSearchBarInsets(field: FragmentSearchField) {
        if (!globalSearch()) return
        val extraTopPadding = AndroidUtilities.statusBarHeight + dp(8f)
        field.setPadding(0, extraTopPadding, 0, 0)
        val lp = field.layoutParams as? FrameLayout.LayoutParams ?: return
        val height = dp(DialogsActivity.SEARCH_FIELD_HEIGHT.toFloat()) + extraTopPadding
        if (lp.height != height) {
            lp.height = height
            field.requestLayout()
        }
    }

    @JvmStatic
    fun applyGlobalSearchTabs(layout: SearchTabsAndFiltersLayout, factory: BlurredBackgroundDrawableViewFactory, resourcesProvider: Theme.ResourcesProvider?) {
        if (!globalSearch()) return
        layout.setBlurredBackground(null)
        layout.inu_classicBackground = ClassicBarDrawable(factory, layout, resourcesProvider, drawBottomDivider = true)
        layout.setPadding(0, 0, 0, 0)
        layout.translationY = -dp(FOLDERS_BAR_OVERLAP_DP.toFloat()).toFloat()
        val lp = layout.layoutParams as? FrameLayout.LayoutParams ?: return
        lp.height = dp(FOLDERS_BAR_HEIGHT_DP.toFloat())
        lp.leftMargin = 0
        lp.rightMargin = 0
    }

    @JvmStatic
    fun applyChatTopPanelButton(view: TextView) {
        if (!chatElements()) return
        view.stateListAnimator = null
        view.background = Theme.createSelectorDrawable(
            Theme.multAlpha(view.currentTextColor, 0.10f), Theme.RIPPLE_MASK_ALL
        )
    }

    @JvmStatic
    fun drawChatHeaderShadow(
        parentLayout: INavigationLayout,
        canvas: Canvas,
        topPanelLayout: ChatActivityTopPanelLayout?,
        mentionContainer: MentionsContainerView?,
        topicsTabsHeight: Float,
        actionBarBottom: Int,
    ) {
        if (!chatElements()) {
            return
        }

        val hasPanel = topPanelLayout != null && actionBarBottom > 0;
        val panelH = if (hasPanel) topPanelLayout.getAnimatedHeightWithPadding(0f).toInt() else 0;
        if (!(mentionContainer != null && mentionContainer.isVisible)) {
            parentLayout.drawHeaderShadow(canvas, actionBarBottom + topicsTabsHeight.toInt() + panelH);
        }
    }
}
