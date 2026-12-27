package desu.inugram.helpers.dialogs

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Adapters.DialogsAdapter
import org.telegram.ui.Cells.DialogCell

object DialogsM3SectionsHelper {

    private const val OUTER_DP = 20f
    private const val INNER_DP = 4f
    private const val GAP_DP = 1f

    private val applied = java.util.WeakHashMap<View, Int>()

    @JvmStatic
    fun isEnabled(): Boolean = InuConfig.DIALOGS_M3_SECTIONS.value

    private fun sideMarginDp(collapsed: Boolean): Float {
        if (collapsed) return 0f
        return when (InuConfig.DIALOGS_M3_MARGIN.value) {
            0 -> 0f
            2 -> 14f
            else -> 8f
        }
    }

    private fun sectionOf(adapter: DialogsAdapter, i: Int): Int {
        if (i < 0 || i >= adapter.itemCount) return -1
        val d = adapter.getItem(i) as? TLRPC.Dialog ?: return -1
        return when {
            d.isFolder -> 2
            InuConfig.DIALOGS_M3_SEPARATE_PINNED.value && isPinned(adapter, d) -> 1
            else -> 0
        }
    }

    // entiny: folder tabs keep pins in the filter, not in Dialog.pinned
    private fun isPinned(adapter: DialogsAdapter, d: TLRPC.Dialog): Boolean {
        val type = adapter.dialogsType
        if (type != 7 && type != 8) return d.pinned
        val account = UserConfig.selectedAccount
        val filter = MessagesController.getInstance(account).selectedDialogFilter[type - 7] ?: return d.pinned
        return filter.pinnedDialogs.indexOfKey(d.id) >= 0 || PinHelper.isLocallyPinned(account, 0, filter, d.id)
    }

    @JvmStatic
    fun cardBackground(first: Boolean, last: Boolean): InsetDrawable =
        cardBackground(first, last, Theme.getColor(Theme.key_windowBackgroundWhite), Theme.getColor(Theme.key_listSelector))

    private fun cardBackground(first: Boolean, last: Boolean, bgColor: Int, selectorColor: Int): InsetDrawable {
        val gap = AndroidUtilities.dp(GAP_DP)
        val top = AndroidUtilities.dp(if (first) OUTER_DP else INNER_DP).toFloat()
        val bottom = AndroidUtilities.dp(if (last) OUTER_DP else INNER_DP).toFloat()
        fun layer(color: Int) = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(color)
            cornerRadii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
        }
        val card = layer(bgColor)
        val ripple = RippleDrawable(ColorStateList.valueOf(selectorColor), card, layer(-1))
        return InsetDrawable(ripple, 0, if (first) gap * 3 else gap, 0, if (last) gap * 3 else 0)
    }

    internal fun appearanceKey(first: Boolean, last: Boolean): Int =
        appearanceKey(first, last, Theme.getColor(Theme.key_windowBackgroundWhite), Theme.getColor(Theme.key_listSelector))

    private fun appearanceKey(first: Boolean, last: Boolean, bgColor: Int, selectorColor: Int): Int {
        val shape = (if (first) 1 else 0) or (if (last) 2 else 0)
        return 31 * (31 * shape + bgColor) + selectorColor
    }

    @JvmStatic
    fun style(view: View, position: Int, adapter: DialogsAdapter) {
        if (view !is DialogCell) return
        if (!isEnabled()) {
            restore(view)
            return
        }
        val sec = sectionOf(adapter, position)
        val first = sectionOf(adapter, position - 1) != sec
        val last = sectionOf(adapter, position + 1) != sec
        val bgColor = Theme.getColor(Theme.key_windowBackgroundWhite)
        val selectorColor = Theme.getColor(Theme.key_listSelector)
        applyStyle(view, first, last, appearanceKey(first, last, bgColor, selectorColor), bgColor, selectorColor, deferLayout = false)
    }

    private fun applyStyle(
        view: DialogCell,
        first: Boolean,
        last: Boolean,
        code: Int,
        bgColor: Int,
        selectorColor: Int,
        deferLayout: Boolean,
    ) {
        if (applied[view] != code || view.background !is InsetDrawable) {
            applied[view] = code
            view.background = cardBackground(first, last, bgColor, selectorColor)
        }
        view.useSeparator = false
        view.fullSeparator = false
        val start = if (sideMarginDp(view.collapsed) == 0f) 11 else 8
        if (DialogCellIosHelper.apply(view, start)) {
            if (deferLayout) {
                view.post {
                    view.buildLayout()
                    view.requestLayout()
                }
            } else {
                view.buildLayout()
                view.requestLayout()
            }
        }
    }

    private fun restore(view: DialogCell) {
        val hadCard = view.background is InsetDrawable
        if (hadCard) view.background = null
        if (DialogCellIosHelper.apply(view, 11) || hadCard) {
            view.buildLayout()
            view.requestLayout()
        }
    }

    @JvmStatic
    fun attach(listView: RecyclerView) {
        listView.addItemDecoration(object : RecyclerView.ItemDecoration() {
            override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
                if (!isEnabled() || view !is DialogCell) {
                    outRect.set(0, 0, 0, 0)
                    return
                }
                val m = AndroidUtilities.dp(sideMarginDp(view.collapsed))
                outRect.set(m, 0, m, 0)
            }

            override fun onDraw(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
                if (!isEnabled()) return
                c.drawColor(Theme.getColor(Theme.key_windowBackgroundGray))
                val adapter = parent.adapter as? DialogsAdapter ?: return
                val bgColor = Theme.getColor(Theme.key_windowBackgroundWhite)
                val selectorColor = Theme.getColor(Theme.key_listSelector)
                var nextPosition = -1
                var nextSection = -1
                var previousWasLast = false
                for (i in 0 until parent.childCount) {
                    val child = parent.getChildAt(i) as? DialogCell ?: continue
                    val pos = parent.getChildAdapterPosition(child)
                    if (pos < 0) continue
                    val adjacent = pos == nextPosition
                    val section = if (adjacent) nextSection else sectionOf(adapter, pos)
                    val first = if (adjacent) previousWasLast else sectionOf(adapter, pos - 1) != section
                    nextPosition = pos + 1
                    nextSection = sectionOf(adapter, nextPosition)
                    val last = nextSection != section
                    previousWasLast = last
                    val code = appearanceKey(first, last, bgColor, selectorColor)
                    if (applied[child] != code) applyStyle(child, first, last, code, bgColor, selectorColor, deferLayout = true)
                }
            }
        })
    }

    @JvmStatic
    fun refresh() {
        val acc = UserConfig.selectedAccount
        NotificationCenter.getInstance(acc).postNotificationName(NotificationCenter.dialogsNeedReload)
    }
}
