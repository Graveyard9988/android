package desu.inugram.helpers.feed

import android.content.DialogInterface
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.CheckBoxCell
import org.telegram.ui.Components.EditTextBoldCursor
import java.util.regex.PatternSyntaxException

object NewsReaderDialogs {
    @JvmStatic
    fun settings(fragment: BaseFragment, changed: Runnable) {
        val context = fragment.parentActivity ?: return
        val account = fragment.currentAccount
        val prefs = NewsReader.prefs(account)
        val key = NewsReader.key(account)
        val provider = fragment.resourceProvider
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (LocaleController.isRTL) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setPadding(0, 0, 0, dp(12f))
        }

        fun check(label: Int, name: String) = CheckBoxCell(context, CheckBoxCell.TYPE_CHECK_BOX_DEFAULT, provider).apply {
            setText(getString(label), "", prefs.getBoolean(key + name, false), false)
            setMultiline(true)
            setOnClickListener { setChecked(!isChecked, true) }
            box.addView(this, -1, -2)
        }

        fun field(label: Int, name: String, limit: Int, ltr: Boolean = false): EditTextBoldCursor {
            val title = TextView(context).apply {
                text = getString(label)
                textSize = 14f
                gravity = Gravity.START
                setTextColor(fragment.getThemedColor(Theme.key_dialogTextBlack))
                setPadding(dp(24f), dp(12f), dp(24f), 0)
            }
            box.addView(title, -1, -2)
            return EditTextBoldCursor(context).apply {
                id = View.generateViewId()
                title.labelFor = id
                setCursorColor(fragment.getThemedColor(Theme.key_dialogTextBlack))
                setTextColor(fragment.getThemedColor(Theme.key_dialogTextBlack))
                background = Theme.createEditTextDrawable(context,
                    fragment.getThemedColor(Theme.key_dialogInputField),
                    fragment.getThemedColor(Theme.key_dialogInputFieldActivated))
                textSize = 16f
                gravity = Gravity.CENTER_VERTICAL or (if (ltr) Gravity.LEFT else Gravity.START)
                textDirection = if (ltr) View.TEXT_DIRECTION_LTR else View.TEXT_DIRECTION_FIRST_STRONG
                minHeight = dp(48f)
                filters = arrayOf(InputFilter.LengthFilter(limit))
                setText(prefs.getString(key + name, ""))
                box.addView(this, LinearLayout.LayoutParams(-1, -2).apply {
                    setMargins(dp(24f), 0, dp(24f), 0)
                })
            }
        }

        val latest = check(R.string.InuNewsLatest, "latest")
        val unique = check(R.string.InuNewsUnique, "unique")
        val manual = check(R.string.InuNewsManual, "manual")
        val words = field(R.string.InuNewsWords, "words", 1024)
        val regex = field(R.string.InuNewsRegex, "regex", 120, true)
        val languages = field(R.string.InuNewsLangs, "languages", 200, true)
        val channels = field(R.string.InuNewsChannels, "channels", 4096, true)
        val dialog = AlertDialog.Builder(context, provider)
            .setTitle(getString(R.string.InuNewsReader))
            .setView(box)
            .setPositiveButton(getString(R.string.OK), null)
            .setNegativeButton(getString(R.string.Cancel), null)
            .create()
        fragment.showDialog(dialog) ?: return
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val expression = regex.text.toString().trim()
            try {
                NewsReader.compile(expression)
            } catch (_: PatternSyntaxException) {
                regex.requestFocus()
                regex.error = getString(R.string.InuNewsRegex)
                return@setOnClickListener
            }
            val ids = channels.text.toString()
            if (NewsReader.tokens(ids).any { !it.matches(Regex("[1-9][0-9]{0,18}")) }) {
                channels.requestFocus()
                channels.error = getString(R.string.InuNewsChannels)
                return@setOnClickListener
            }
            prefs.edit().putBoolean(key + "latest", latest.isChecked)
                .putBoolean(key + "unique", unique.isChecked)
                .putBoolean(key + "manual", manual.isChecked)
                .putString(key + "words", words.text.toString())
                .putString(key + "regex", expression)
                .putString(key + "languages", languages.text.toString())
                .putString(key + "channels", ids).apply()
            dialog.dismiss()
            changed.run()
        }
    }

    @JvmStatic
    fun library(fragment: BaseFragment) {
        val context = fragment.parentActivity ?: return
        val account = fragment.currentAccount
        val key = NewsReader.key(account)
        val provider = fragment.resourceProvider
        val posts = NewsReader.saved(account)
        val list = AlertDialog.Builder(context, provider).setTitle(getString(R.string.InuNewsSaved))
        if (posts.length() == 0) {
            list.setMessage(getString(R.string.InuNewsEmpty))
        } else {
            val titles = Array(posts.length()) { i ->
                val post = posts.getJSONObject(posts.length() - 1 - i)
                post.optString("title") + " · " + post.optString("body").take(64).replace('\n', ' ')
            }
            list.setItems(titles) { _, i ->
                val index = posts.length() - 1 - i
                val post = posts.getJSONObject(index)
                val details = AlertDialog.Builder(context, provider)
                    .setTitle(post.optString("title"))
                    .setMessage(post.optString("body"))
                    .setPositiveButton(getString(R.string.OK), null)
                    .setNegativeButton(getString(R.string.Delete)) { _, _ ->
                        if (key == NewsReader.key(account)) {
                            posts.remove(index)
                            NewsReader.write(account, posts)
                            library(fragment)
                        }
                    }.create()
                fragment.showDialog(details)
            }
        }
        fragment.showDialog(list.setNegativeButton(getString(R.string.Cancel), null).create())
    }
}
