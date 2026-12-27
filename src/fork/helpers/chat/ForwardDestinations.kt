package desu.inugram.helpers.chat

import android.content.Context
import android.widget.LinearLayout
import desu.inugram.InuConfig
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.CheckBoxCell
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLRPC

/** Per-account Forward Pro preferences. Only accepted destination IDs and times enter history. */
internal class ForwardDestinations(account: Int) {
    private val mc = MessagesController.getInstance(account)
    private val self = UserConfig.getInstance(account).clientUserId
    private val prefs = MessagesController.getMainSettings(account)
    private val prefix = "forward_pro_${self}_"

    private val options = linkedMapOf(
        "icons" to getString(R.string.InuForwardDestIcons),
        "titles" to getString(R.string.InuForwardDestTitles),
        "tab" to getString(R.string.InuForwardDestRememberTab),
        "buttons" to getString(R.string.InuForwardDestRememberOptions),
        "haptics" to getString(R.string.InuForwardProHaptics),
        "notice" to getString(R.string.InuForwardProNotice),
        "history" to getString(R.string.InuForwardDestHistory),
    )
    fun enabled(key: String) = prefs.getBoolean(prefix + key, when (key) {
        "haptics" -> InuConfig.FORWARD_PRO_HAPTICS.value
        "notice" -> InuConfig.FORWARD_PRO_NOTICE.value
        "commentLast" -> InuConfig.FORWARD_COMMENT_AFTER.value
        else -> key == "icons" || key == "titles"
    })
    fun saved(key: String) = enabled("buttons") && enabled(key)
    fun save(key: String, value: Boolean) {
        if (enabled("buttons")) prefs.edit().putBoolean(prefix + key, value).apply()
    }

    val settingsLabel = getString(R.string.InuForwardDestOptions)
    val bulkLabel = getString(R.string.InuForwardDestBulk)
    val bulkPrompt = getString(R.string.InuForwardDestConfirm)
    fun settings(
        context: Context, provider: Theme.ResourcesProvider?, sendOptions: Map<String, Boolean>,
        active: () -> Boolean, onSaved: () -> Unit,
    ) {
        val keys = options.keys.toList()
        val checked = BooleanArray(keys.size) { enabled(keys[it]) }
        val icons = keys.indexOf("icons")
        val titles = keys.indexOf("titles")
        if (!checked[icons] && !checked[titles]) checked[titles] = true
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        options.values.forEachIndexed { index, label ->
            list.addView(CheckBoxCell(context, 1, provider).apply {
                setText(label, "", checked[index], false)
                setOnClickListener {
                    // Keep at least one visible label, including for previously saved settings.
                    if (index == icons || index == titles) {
                        val other = if (index == icons) titles else icons
                        if (checked[index] && !checked[other]) {
                            checked[other] = true
                            (list.getChildAt(other) as CheckBoxCell).setChecked(true, true)
                        }
                    }
                    checked[index] = !checked[index]
                    setChecked(checked[index], true)
                }
            })
        }
        AlertDialog.Builder(context, provider).setTitle(settingsLabel)
            .setView(list)
            .setPositiveButton(getString(R.string.OK)) { _, _ ->
                if (!active()) return@setPositiveButton
                val edit = prefs.edit()
                keys.forEachIndexed { i, key ->
                    edit.putBoolean(prefix + key, checked[i])
                }
                if (!checked[keys.indexOf("history")]) edit.remove(prefix + "log")
                if (!checked[keys.indexOf("tab")]) edit.remove(prefix + "last")
                val remember = checked[keys.indexOf("buttons")]
                if (!remember) {
                    for (key in listOf("noPreview", "album", "separate")) edit.remove(prefix + key)
                }
                sendOptions.forEach { (key, value) ->
                    if (remember) edit.putBoolean(prefix + key, value) else edit.remove(prefix + key)
                }
                edit.apply()
                onSaved()
            }.setNegativeButton(getString(R.string.Cancel), null).show()
    }

    val tabs = linkedMapOf(
        "recent" to ("🕘" to getString(R.string.InuForwardDestRecent)),
        "users" to ("👤" to getString(R.string.InuForwardDestUsers)),
        "groups" to ("👥" to getString(R.string.InuForwardDestGroups)),
        "channels" to ("📢" to getString(R.string.InuForwardDestChannels)),
        "bots" to ("🤖" to getString(R.string.InuForwardDestBots)),
    )
    fun title(icon: String, name: CharSequence): CharSequence = when {
        !enabled("icons") -> name
        !enabled("titles") -> icon
        else -> android.text.SpannableStringBuilder(icon).append(" ").append(name)
    }
    fun last() = if (enabled("tab")) prefs.getString(prefix + "last", null) else null
    fun remember(key: String) {
        if (enabled("tab")) prefs.edit().putString(prefix + "last", key).apply()
    }

    private fun history(now: Long): List<Pair<Long, Long>> {
        if (!enabled("history")) return emptyList()
        return prefs.getString(prefix + "log", "").orEmpty().split(';').takeLast(400).mapNotNull {
            val id = it.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
            val time = it.substringAfter(':').toLongOrNull() ?: return@mapNotNull null
            if (time in (now - 30L * 86400000)..now) id to time else null
        }
    }

    fun record(ids: LongArray) {
        if (!enabled("history")) return
        val now = System.currentTimeMillis()
        val events = history(now) + ids.takeLast(400).map { it to now }
        prefs.edit().putString(prefix + "log", events.takeLast(400).joinToString(";") { "${it.first}:${it.second}" }).apply()
    }

    fun filter(key: String, dialogs: MutableList<TLRPC.Dialog>) {
        if (key == "recent") {
            val scores = history(System.currentTimeMillis()).groupBy { it.first }
                .mapValues { (_, events) -> events.size to events.maxOf { it.second } }
            if (dialogs.any { it.id in scores }) {
                dialogs.retainAll { it.id in scores }
                dialogs.sortWith(compareByDescending<TLRPC.Dialog> { scores.getValue(it.id).first }
                    .thenByDescending { scores.getValue(it.id).second })
            } else {
                dialogs.retainAll { it.id != self && it.last_message_date > 0 }
                dialogs.sortByDescending { it.last_message_date }
            }
        } else if (key in tabs) {
            dialogs.retainAll { dialog ->
                val id = dialog.id
                when {
                    id == self -> key == "users"
                    DialogObject.isUserDialog(id) -> mc.getUser(id)?.let { key == (if (it.bot) "bots" else "users") } ?: false
                    DialogObject.isChatDialog(id) -> mc.getChat(-id)?.let {
                        key == (if (ChatObject.isChannel(it) && !it.megagroup) "channels" else "groups")
                    } ?: false
                    else -> false
                }
            }
        }
    }
}
