package desu.inugram.ui

import android.text.SpannableStringBuilder
import android.view.Gravity
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import desu.inugram.InuHooks
import desu.inugram.helpers.chat.ForwardReplacement
import desu.inugram.helpers.chat.ForwardReplacement.Rule
import org.json.JSONArray
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import java.util.concurrent.atomic.AtomicBoolean

internal object ForwardRulesDialog {
    private const val KEY = "inu_forward_rules"
    private val running = AtomicBoolean()

    fun show(
        host: MessageEditorFragment, items: List<MessageEditorFragment.Item>,
        texts: List<CharSequence>, applyChanges: (List<CharSequence>) -> Unit,
    ) {
        val ctx = host.parentActivity ?: return
        val account = host.currentAccount
        val generation = InuHooks.slotGeneration(account)
        val prefs = MessagesController.getMainSettings(account)
        val theme = host.resourceProvider
        val ink = Theme.getColor(Theme.key_dialogTextBlack, theme)
        fun toast(id: Int) = Toast.makeText(ctx, getString(id), Toast.LENGTH_SHORT).show()
        fun column() = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        fun action(id: Int, click: () -> Unit) = TextView(ctx).apply {
            text = getString(id)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlue, theme))
            gravity = Gravity.CENTER
            minHeight = dp(44f)
            setOnClickListener { click() }
        }
        val box = column().apply { setPadding(dp(20f), 0, dp(20f), 0) }
        val rows = column()
        val readers = linkedMapOf<LinearLayout, () -> Rule>()
        fun field(id: Int, value: String) = EditText(ctx).apply {
            hint = getString(id)
            setTextColor(ink)
            setHintTextColor(Theme.getColor(Theme.key_dialogTextHint, theme))
            setText(value)
            textSize = 16f
            maxLines = 4
        }
        fun add(rule: Rule) {
            val row = column()
            val find = field(R.string.InuReplaceTextFind, rule.find)
            val replacement = field(R.string.InuReplaceTextWith, rule.replacement)
            val regex = CheckBox(ctx).apply {
                text = getString(R.string.InuSearchRegex)
                setTextColor(ink)
                isChecked = rule.regex
            }
            row.addView(find)
            row.addView(replacement)
            row.addView(LinearLayout(ctx).apply {
                addView(regex, LinearLayout.LayoutParams(0, -2, 1f))
                addView(action(R.string.Delete) { rows.removeView(row); readers.remove(row) })
            })
            readers[row] = { Rule(find.text.toString(), replacement.text.toString(), regex.isChecked) }
            rows.addView(row)
        }
        val saved = runCatching { JSONArray(prefs.getString(KEY, "[]") ?: "[]") }.getOrNull()
        if (saved != null) for (i in 0 until saved.length()) {
            val r = saved.optJSONArray(i) ?: continue
            add(Rule(r.optString(0), r.optString(1), r.optBoolean(2)))
        }
        if (readers.isEmpty()) add(Rule(""))
        box.addView(rows)
        fun rules() = readers.values.map { it() }.filterNot { it.find.isEmpty() && it.replacement.isEmpty() }
        box.addView(action(R.string.Add) { add(Rule("")) })
        box.addView(action(R.string.InuForwardRulesPresets) {
            val labels = intArrayOf(R.string.InuSearchFilterLinks, R.string.InuContactFieldUsername,
                R.string.Hashtags, R.string.PhoneNumber, R.string.InuForwardRulesSpaces)
            AlertDialog.Builder(ctx, theme).setItems(labels.map { getString(it) }.toTypedArray()) { _, index ->
                add(Rule(ForwardReplacement.presets[index], if (index == labels.lastIndex) " " else "", true))
            }.show()
        })
        box.addView(action(R.string.Save) {
            if (!InuHooks.isCurrentSlot(account, generation)) return@action
            val data = JSONArray()
            for (r in rules()) data.put(JSONArray().put(r.find).put(r.replacement).put(r.regex))
            prefs.edit().putString(KEY, data.toString()).apply()
            toast(R.string.InuLocalEditSaved)
        })
        lateinit var dialog: AlertDialog
        val controller = MessagesController.getInstance(account)
        val textLimit = controller.getMaxMessageLength()
        val captionLimit = controller.captionMaxLengthLimit
        val active = AtomicBoolean(true)
        val progress = ProgressBar(ctx).apply { visibility = android.view.View.GONE }
        val preview = action(R.string.HeaderDoneButtonPreview) {
            val list = rules()
            if (list.isEmpty() || !running.compareAndSet(false, true)) {
                toast(R.string.InuForwardRulesError)
                return@action
            }
            val input = texts.toList()
            val timeout = Runnable {
                if (active.get() && dialog.isShowing) {
                    dialog.dismiss()
                    toast(R.string.InuForwardRulesError)
                }
            }
            AndroidUtilities.runOnUIThread(timeout, 30_000L)
            progress.visibility = android.view.View.VISIBLE
            for (i in 0 until box.childCount - 1) box.getChildAt(i).visibility = android.view.View.GONE
            Thread({
                val result = try {
                    val transform = ForwardReplacement.compile(list)
                    input.mapIndexed { i, source ->
                        require(active.get())
                        val media = items[i].isMedia
                        val output = transform(source.toString(), if (media) captionLimit else textLimit)
                        if (output.steps.isEmpty()) source else {
                            require(media || output.text.isNotBlank())
                            if (source !is android.text.Spanned || source.getSpans(0, source.length, Any::class.java).isEmpty()) {
                                output.text
                            } else SpannableStringBuilder(source).apply {
                                for (step in output.steps) for (change in step.asReversed()) {
                                    replace(change.start, change.end, change.value)
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                    null
                } catch (_: StackOverflowError) {
                    null
                } finally {
                    AndroidUtilities.cancelRunOnUIThread(timeout)
                    running.set(false)
                }
                AndroidUtilities.runOnUIThread {
                    if (!active.get() || !dialog.isShowing || host.parentActivity !== ctx ||
                        !InuHooks.isCurrentSlot(account, generation)) return@runOnUIThread
                    progress.visibility = android.view.View.GONE
                    for (i in 0 until box.childCount - 1) box.getChildAt(i).visibility = android.view.View.VISIBLE
                    when {
                        result == null -> toast(R.string.InuForwardRulesError)
                        result.indices.none { result[it] !== input[it] } -> toast(R.string.NoResult)
                        else -> {
                            dialog.dismiss()
                            applyChanges(result)
                        }
                    }
                }
            }, "ForwardRules").start()
        }
        box.addView(preview)
        box.addView(progress)
        dialog = AlertDialog.Builder(ctx, theme).setTitle(getString(R.string.InuForwardRules))
            .setView(box).setNegativeButton(getString(R.string.Cancel), null).create()
        host.showDialog(dialog) { active.set(false) }
    }
}
