package desu.inugram.ui.settings

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import desu.inugram.helpers.pillstack.custom.FacePill
import desu.inugram.helpers.pillstack.custom.PillFace
import desu.inugram.helpers.pillstack.custom.PillIcon
import desu.inugram.helpers.pillstack.custom.PillStyle
import desu.inugram.ui.profile.LocalNameEditor
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

internal abstract class PillForm : SettingsPageActivity() {
    private val clicks = ArrayList<() -> Unit>()
    private lateinit var rows: ArrayList<UItem>
    private var preview: FacePill? = null
    protected open val editable = false

    override fun createView(context: Context): View {
        preview = null
        val view = super.createView(context)
        if (editable) {
            simpleActionBar.createMenu().addItem(1, R.drawable.ic_ab_done)
            simpleActionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
                override fun onItemClick(id: Int) {
                    if (id == 1) save()
                    else if (id == -1) finishFragment()
                }
            })
        }
        return view
    }

    protected open fun save() {}

    protected abstract fun form()

    final override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        rows = items
        clicks.clear()
        form()
        rows.add(UItem.asShadow(null))
    }

    final override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        clicks.getOrNull(item.id - 1)?.invoke()
    }

    protected fun header(res: Int) { rows.add(UItem.asHeader(getString(res))) }
    protected fun info(text: CharSequence? = null) { rows.add(UItem.asShadow(text)) }

    protected fun button(title: CharSequence, value: CharSequence? = null, icon: Int = 0, click: () -> Unit): UItem {
        clicks.add(click)
        return UItem.asButton(clicks.size, icon, title, value).also { rows.add(it) }
    }

    protected fun check(label: Int, checked: Boolean, click: () -> Unit) {
        clicks.add(click)
        rows.add(UItem.asCheck(clicks.size, getString(label)).setChecked(checked))
    }

    protected fun field(
        label: Int, value: String, limit: Int, hint: String? = null, multiline: Boolean = false,
        inputType: Int = InputType.TYPE_CLASS_TEXT, change: (String) -> Unit,
    ) {
        button(getString(label), value.replace('\n', ' ').take(48).ifEmpty { "—" }) {
            showInputDialog(this, getString(label), hint, value, inputType = inputType, multiline = multiline) {
                if (it.length > limit) return@showInputDialog false
                change(it)
                redraw()
                true
            }
        }
    }

    protected fun preview(face: PillFace) {
        val ctx = parentActivity ?: return
        val pill = preview ?: object : FacePill(ctx, resourceProvider, 0) {
            override fun getRefreshInterval() = 0L
            override fun onUpdateData(force: Boolean) {}
            override fun onPillClicked() {}
            override fun onPillLongClicked() = false
        }.also {
            it.onPillSelected()
            it.layoutParams = LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 28, Gravity.CENTER)
            FrameLayout(ctx).apply {
                setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray, resourceProvider))
                addView(it)
            }
            preview = it
        }
        pill.showFace(face)
        rows.add(UItem.asCustom(pill.parent as View, 72))
    }

    protected fun redraw() { listView?.adapter?.update(true) }

    protected fun fail(message: Int = R.string.InuPillInvalid) {
        BulletinFactory.of(this).createErrorBulletin(getString(message)).show()
    }

    protected fun choose(title: Int, labels: List<CharSequence>, chosen: (Int) -> Unit) {
        val ctx = parentActivity ?: return
        if (labels.isEmpty()) return fail(R.string.SearchEmptyViewTitle2)
        showDialog(AlertDialog.Builder(ctx, resourceProvider).setTitle(getString(title))
            .setItems(labels.toTypedArray()) { _, i -> chosen(i); redraw() }
            .setNegativeButton(getString(R.string.Cancel), null).create())
    }

    protected fun confirm(title: Int, message: CharSequence, accept: Int, done: () -> Unit) {
        val ctx = parentActivity ?: return
        showDialog(AlertDialog.Builder(ctx, resourceProvider).setTitle(getString(title)).setMessage(message)
            .setPositiveButton(getString(accept)) { _, _ -> done() }
            .setNegativeButton(getString(R.string.Cancel), null).create())
    }

    protected fun icon(icon: PillIcon?, change: (PillIcon?) -> Unit) {
        val iconRes = if (icon != null) PillStyle.resource(icon) else R.drawable.msg_add
        button(getString(R.string.InuForwardHeaderModeIcon), icon?.takeIf { it.type == "emoji" }?.value, iconRes) {
            val options = listOf(R.string.InuForwardHeaderModeIcon, R.string.Emoji, R.string.InuLocalNameEmojiChoose, R.string.Reset)
            choose(R.string.InuForwardHeaderModeIcon, options.map { getString(it) }) { which ->
                when (which) {
                    0 -> grid(PillStyle.icons.keys.toList(), false) { change(PillIcon("res", it)) }
                    1 -> showInputDialog(this, getString(R.string.Emoji), initialText = icon?.takeIf { it.type == "emoji" }?.value) {
                        if (it.length > 32 || org.telegram.messenger.Emoji.getEmojiDrawable(it) == null) return@showInputDialog false
                        change(PillIcon("emoji", it))
                        redraw()
                        true
                    }
                    2 -> LocalNameEditor.chooseEmoji(this) {
                        if (it != 0L) change(PillIcon("custom_emoji", it.toString()))
                        redraw()
                    }
                    else -> change(null)
                }
            }
        }
    }

    protected fun color(color: String, change: (String) -> Unit) {
        button(getString(R.string.NotificationsLedColor), color.ifEmpty { "—" }) {
            val choices = listOf(R.string.SelectColor, R.string.InuTitleTextCustom, R.string.Reset)
            choose(R.string.SelectColor, choices.map { getString(it) }) { which ->
                when (which) {
                    0 -> grid(PillStyle.colors.keys.toList(), true, change)
                    1 -> showInputDialog(this, getString(R.string.SelectColor), "#34C759", color.takeIf { it.startsWith('#') }) {
                        if (!it.startsWith('#') || PillStyle.color(it) == null) return@showInputDialog false
                        change(it)
                        redraw()
                        true
                    }
                    else -> change("")
                }
            }
        }
    }

    private fun grid(names: List<String>, colors: Boolean, change: (String) -> Unit) {
        val ctx = parentActivity ?: return
        val grid = GridLayout(ctx).apply {
            columnCount = 5
            setPadding(dp(16f), dp(8f), dp(16f), dp(12f))
        }
        val dialog = AlertDialog.Builder(ctx, resourceProvider)
            .setTitle(getString(if (colors) R.string.SelectColor else R.string.InuForwardHeaderModeIcon))
            .setView(grid).setNegativeButton(getString(R.string.Cancel), null).create()
        for (name in names) {
            val cell = ImageView(ctx).apply {
                contentDescription = name
                setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
                background = Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector, resourceProvider))
                if (colors) setImageDrawable(GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(PillStyle.colors.getValue(name))
                    setSize(dp(28f), dp(28f))
                }) else {
                    setImageResource(PillStyle.icons.getValue(name))
                    setColorFilter(Theme.getColor(Theme.key_dialogTextBlack, resourceProvider))
                }
                setOnClickListener { dialog.dismiss(); change(name); redraw() }
            }
            grid.addView(cell, GridLayout.LayoutParams().apply {
                width = 0
                height = dp(48f)
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
            })
        }
        showDialog(dialog)
    }
}
