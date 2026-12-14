package desu.inugram.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.ui.ActionBar.Theme
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.dialogs.RecentChatsHelper
import desu.inugram.ui.settings.SettingsPageActivity
import org.telegram.messenger.ChatObject
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class RecentChatsActivity : SettingsPageActivity() {

    private var query = ""
    private var tab = TAB_ALL
    private var chips: ChipsRow? = null
    private var chipLabels = emptyList<String>()
    private var chipTab = -1
    private val rows = HashMap<Int, Long>()
    private val refresh = Runnable { listView?.adapter?.update(true) }

    override fun getTitle(): CharSequence = getString(R.string.InuRecentChats)

    override fun createView(context: Context): View {
        return super.createView(context).also {
            addSearch(MENU_SEARCH, trim = true) { text ->
                query = text
                listView?.adapter?.update(false)
            }
            simpleActionBar.createMenu().addItem(MENU_CLEAR, R.drawable.msg_delete)
            simpleActionBar.setActionBarMenuOnItemClick(object : org.telegram.ui.ActionBar.ActionBar.ActionBarMenuOnItemClick() {
                override fun onItemClick(id: Int) {
                    when (id) {
                        -1 -> finishFragment()
                        MENU_CLEAR -> confirmClear()
                    }
                }
            })
        }
    }

    override fun onFragmentCreate(): Boolean {
        RecentChatsHelper.addListener(refresh)
        return super.onFragmentCreate()
    }

    override fun onFragmentDestroy() {
        RecentChatsHelper.removeListener(refresh)
        super.onFragmentDestroy()
    }

    private fun confirmClear() {
        val ctx = parentActivity ?: return
        AlertDialog.Builder(ctx, resourceProvider)
            .setTitle(getString(R.string.InuClearRecentChats))
            .setMessage(getString(R.string.InuClearRecentChatsAlert))
            .setPositiveButton(getString(R.string.ClearButton).uppercase()) { _, _ ->
                RecentChatsHelper.clearRecentDialogs(currentAccount)
            }
            .setNegativeButton(getString(R.string.Cancel), null)
            .makeRed(AlertDialog.BUTTON_POSITIVE)
            .show()
    }

    private fun resolve(dialogId: Long): TLObject? {
        val controller = MessagesController.getInstance(currentAccount)
        return if (dialogId < 0) controller.getChat(-dialogId) else controller.getUser(dialogId)
    }

    private fun tabOf(obj: TLObject): Int = when {
        obj is TLRPC.Chat && ChatObject.isChannel(obj) && !obj.megagroup -> TAB_CHANNELS
        obj is TLRPC.Chat -> TAB_GROUPS
        else -> TAB_USERS
    }

    private fun titleOf(obj: TLObject): String = when (obj) {
        is TLRPC.Chat -> obj.title ?: ""
        is TLRPC.User -> UserObject.getUserName(obj)
        else -> ""
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        rows.clear()
        val ctx = context ?: return
        val counts = IntArray(4)
        val shown = ArrayList<TLObject>()
        for (id in RecentChatsHelper.entries(currentAccount)) {
            val obj = resolve(id) ?: continue
            val category = tabOf(obj)
            counts[TAB_ALL]++
            counts[category]++
            if (tab != TAB_ALL && tab != category) continue
            if (query.isNotEmpty() && !titleOf(obj).contains(query, ignoreCase = true)) continue
            rows[ROW_BASE + shown.size] = id
            shown.add(obj)
        }
        val chipsRow = chips ?: ChipsRow(ctx).also { chips = it }
        val labels = listOf(
            "${getString(R.string.FilterAllChats)} (${counts[TAB_ALL]})",
            "${getString(R.string.FilterChannels)} (${counts[TAB_CHANNELS]})",
            "${getString(R.string.FilterGroups)} (${counts[TAB_GROUPS]})",
            "${getString(R.string.InuRecentChatsUsers)} (${counts[TAB_USERS]})",
        )
        if (labels != chipLabels || chipTab != tab) {
            chipLabels = labels
            chipTab = tab
            chipsRow.bind(labels, tab) { which ->
                tab = which
                listView?.adapter?.update(true)
            }
        }
        items.add(UItem(UniversalAdapter.VIEW_TYPE_CUSTOM, true).also { it.view = chipsRow; it.intValue = 52 })
        items.add(UItem.asShadow(null))

        if (shown.isEmpty()) {
            val searching = query.isNotEmpty()
            val color = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText)
            val empty = TextView(ctx).apply {
                gravity = Gravity.CENTER
                text = getString(if (searching) R.string.NoResult else R.string.InuRecentChatsEmpty)
                setTextColor(color)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                val icon = ctx.getDrawable(if (searching) R.drawable.msg_search else R.drawable.msg_recent)?.mutate()
                icon?.setTint(color)
                setCompoundDrawablesWithIntrinsicBounds(null, icon, null, null)
                compoundDrawablePadding = dp(10f)
                setPadding(dp(16f), dp(40f), dp(16f), dp(40f))
            }
            items.add(UItem.asCustom(empty).also { it.intValue = ViewGroup.LayoutParams.WRAP_CONTENT })
            return
        }
        for ((index, obj) in shown.withIndex()) {
            items.add(UItem.asProfileCell(obj).also { it.id = ROW_BASE + index })
        }
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.view === chips) {
            chips?.tap(x)
            return
        }
        val dialogId = rows[item.id] ?: return
        RecentChatsHelper.openChat(this, dialogId)
    }

    override fun onLongClick(item: UItem, view: View, position: Int, x: Float, y: Float): Boolean {
        val dialogId = rows[item.id] ?: return false
        val opts = ItemOptions.makeOptions(this, view)
        opts.add(R.drawable.msg_openprofile, getString(R.string.OpenProfile)) {
            RecentChatsHelper.openProfile(this, dialogId)
        }
        opts.add(R.drawable.msg_delete, getString(R.string.Remove), true) {
            RecentChatsHelper.removeRecentDialog(currentAccount, dialogId)
        }
        opts.show()
        return true
    }

    companion object {
        private const val TAB_ALL = 0
        private const val TAB_CHANNELS = 1
        private const val TAB_GROUPS = 2
        private const val TAB_USERS = 3
        private const val ROW_BASE = 30_000
        private val MENU_SEARCH = InuUtils.generateId()
        private val MENU_CLEAR = InuUtils.generateId()
    }
}

internal class ChipsRow(context: Context) : HorizontalScrollView(context) {
    private val row = LinearLayout(context)

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
        addView(row, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite))
    }

    private var onSelect: ((Int) -> Unit)? = null

    // entiny: the list swallows touches on non-selectable rows, so taps arrive through the item click with row coordinates
    fun tap(x: Float): Boolean {
        val px = x + scrollX
        for (i in 0 until row.childCount) {
            val chip = row.getChildAt(i)
            if (px >= chip.left && px <= chip.right) {
                onSelect?.invoke(i)
                return true
            }
        }
        return false
    }

    fun bind(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
        this.onSelect = onSelect
        row.removeAllViews()
        labels.forEachIndexed { index, text ->
            val chip = TextView(context)
            chip.text = text
            chip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            chip.gravity = Gravity.CENTER
            chip.setPadding(dp(14f), 0, dp(14f), 0)
            val on = index == selected
            chip.setTextColor(Theme.getColor(if (on) Theme.key_windowBackgroundWhiteBlueText else Theme.key_windowBackgroundWhiteGrayText))
            chip.background = GradientDrawable().apply {
                cornerRadius = dp(18f).toFloat()
                setColor(if (on) Theme.multAlpha(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText), 0.15f) else 0)
            }
            chip.setOnClickListener { onSelect(index) }
            row.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36f)).apply { rightMargin = dp(4f) })
        }
    }
}
