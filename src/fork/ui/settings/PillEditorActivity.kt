package desu.inugram.ui.settings

import android.app.Activity
import android.content.Intent
import android.text.InputType
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.core.pillstack.PillTemplate
import desu.inugram.helpers.DialogPicker
import desu.inugram.helpers.pillstack.PluginPills
import desu.inugram.helpers.pillstack.WeatherLocationHelper
import desu.inugram.helpers.pillstack.custom.CustomPills
import desu.inugram.helpers.pillstack.custom.PillAction
import desu.inugram.helpers.pillstack.custom.PillIcon
import desu.inugram.helpers.pillstack.custom.PillRequest
import desu.inugram.helpers.pillstack.custom.PillResponse
import desu.inugram.helpers.pillstack.custom.PillRule
import desu.inugram.helpers.pillstack.custom.PillSpec
import desu.inugram.helpers.pillstack.custom.TelegramPills
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig

internal class PillEditorActivity(
    private val original: PillSpec,
    private val imported: Boolean = false,
) : PillForm() {
    override val editable = true
    private var draft = original
    private var keys = CustomPills.keys(original.id)
    private var response: PillResponse? = null
    private var sample = PillTemplate()
    private var testing = false
    private var pendingExport: PillSpec? = null

    override fun getTitle() = getString(if (original.id == 0) R.string.InuPillCreate else R.string.InuPillEdit)

    override fun onResume() {
        super.onResume()
        previewLocal()
    }

    override fun onFragmentDestroy() {
        PillRequest.unsubscribe(this)
        super.onFragmentDestroy()
    }

    private fun previewLocal() {
        val owner = draft
        if (owner.http || !targetSelected(owner)) return redraw()
        TelegramPills.read(currentAccount, owner) {
            if (!isFinished && draft === owner) {
                sample = it
                redraw()
            }
        }
    }

    private fun targetSelected(spec: PillSpec) = spec.source !in listOf("contact", "chat", "folder") ||
        spec.owner != 0L && spec.owner == TelegramPills.userId(currentAccount)

    override fun form() {
        preview(draft.face(response?.template() ?: sample))
        if (imported) info(getString(R.string.InuPillImportInfo))
        field(R.string.InuRegexName, draft.name, 32) { draft = draft.copy(name = it) }
        button(getString(R.string.InuPillSource), getString(TelegramPills.sources.getValue(draft.source))) {
            val sources = TelegramPills.sources.entries.toList()
            choose(R.string.InuPillSource, sources.map { getString(it.value) }) { index ->
                val kind = sources[index].key
                if (draft.source != kind) {
                    val preset = PillGalleryActivity.preset(kind)
                    draft = preset.copy(id = draft.id, name = draft.name.ifEmpty { preset.name })
                    keys = emptyMap()
                    response = null
                    sample = PillTemplate()
                    previewLocal()
                }
            }
        }
        if (draft.http) requestRows()
        if (draft.source in listOf("chat", "contact", "folder")) {
            val label = if (targetSelected(draft)) TelegramPills.label(currentAccount, draft.source, draft.target) else getString(R.string.Select)
            button(getString(if (draft.source == "folder") R.string.Folder else R.string.SelectChat), label) {
                pickTarget(draft.source) { id ->
                    val owner = TelegramPills.userId(currentAccount)
                    val kind = if (draft.source == "folder") "folder" else "chat"
                    val action = if (draft.tap.kind == kind && (draft.tap.target.isEmpty() ||
                            draft.tap.owner == draft.owner && draft.tap.target == draft.target.toString())) {
                        PillAction(kind, id.toString(), owner)
                    } else draft.tap
                    draft = draft.copy(target = id, owner = owner, tap = action)
                    previewLocal()
                }
            }
        }
        info()
        header(R.string.InuTranslateSectionDisplay)
        field(R.string.InuPillText, draft.text, 256, "{value}") { draft = draft.copy(text = it) }
        button(getString(R.string.InuPillFields), icon = R.drawable.msg_add) { insertField() }
        if (draft.http || draft.source == "local") info(getString(R.string.InuPillFormatHelp))
        icon(draft.icon) { draft = draft.copy(icon = it ?: PillIcon.default) }
        color(draft.color) { draft = draft.copy(color = it.ifEmpty { "NEUTRAL" }) }
        info()
        header(R.string.InuPillRules)
        for ((index, rule) in draft.rules.withIndex()) {
            button("${rule.path} ${rule.op} ${rule.value}", rule.text.ifEmpty { rule.color }) { editRule(index, rule) }
        }
        if (draft.rules.size < 10) button(getString(R.string.InuRegexFilterNewRule), icon = R.drawable.msg_add) {
            editRule(draft.rules.size, PillRule("", ">", ""))
        }
        info(getString(R.string.InuPillRuleInfo))
        header(R.string.InuPillActions)
        action(R.string.InuMessageMenuTriggerTap, draft.tap) { draft = draft.copy(tap = it) }
        action(R.string.InuMessageMenuTriggerLongPress, draft.hold) { draft = draft.copy(hold = it) }
        info()
        button(getString(R.string.Save), icon = R.drawable.ic_ab_done) { save() }.accent = true
        if (draft.portable) {
            button(getString(R.string.InuLocalNamesExport), icon = R.drawable.msg_share) { export(false) }
            button(getString(R.string.ProfileActionsShare), icon = R.drawable.msg_send) { export(true) }
        } else info(getString(R.string.InuPillLocalInfo))
        if (original.id != 0) {
            button(getString(R.string.Delete), icon = R.drawable.msg_delete) {
                confirm(R.string.Delete, original.name, R.string.Delete) {
                    CustomPills.remove(original.id)
                    finishFragment()
                }
            }.red = true
        }
    }

    private fun requestRows() {
        info()
        header(R.string.InuPillRequest)
        button(getString(R.string.InuPillMethod), draft.method) {
            choose(R.string.InuPillMethod, listOf("GET", "POST")) {
                changeRequest(draft.copy(method = if (it == 0) "GET" else "POST"))
            }
        }
        field(R.string.PollV2AddLinkUrlHint, draft.url, 2048, "https://", inputType = uriType) {
            fun origin(url: String) = url.substringBefore("://") + "://" + url.substringAfter("://").substringBefore('/').substringBefore('?')
            if (!origin(draft.url).equals(origin(it), ignoreCase = true)) keys = emptyMap()
            changeRequest(draft.copy(url = it))
        }
        button(getString(R.string.InuPillHeaders), draft.headers.size.toString()) {
            presentFragment(PillHeadersActivity(draft.headers) { changeRequest(draft.copy(headers = it)) })
        }
        if (draft.method == "POST") field(R.string.InuPillBody, draft.body, 4096, "{}", multiline = true) {
            changeRequest(draft.copy(body = it))
        }
        button(getString(R.string.InuPillRefresh), interval(draft.refresh)) {
            choose(R.string.InuPillRefresh, PillSpec.intervals.map(::interval)) {
                draft = draft.copy(refresh = PillSpec.intervals[it])
            }
        }
        info(getString(R.string.InuPillVariableHelp))
        if (draft.needsLocation()) {
            val point = if (WeatherLocationHelper.hasFixedPoint()) WeatherLocationHelper.label() else getString(R.string.InuWeatherLocationNotSet)
            button(getString(R.string.InuWeatherLocation), point) {
                presentFragment(WeatherLocationActivity())
            }
            info(getString(R.string.InuPillLocationInfo))
        }
        for (name in draft.secretNames()) {
            button(name, if (keys[name].isNullOrEmpty()) "—" else "••••••") {
                showInputDialog(this, name, inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD) {
                    if (it.length > 1024) return@showInputDialog false
                    keys = if (it.isBlank()) keys - name else keys + (name to it)
                    response = null
                    redraw()
                    true
                }
            }
        }
        val status = response?.let { "HTTP ${it.status} · ${it.latency} ms" }
        button(getString(R.string.InuRegexTest), if (testing) getString(R.string.Checking) else status, R.drawable.msg_retry) {
            if (!testing && ready()) review(R.string.InuRegexTest) { testRequest() }
        }
        response?.let { data ->
            button(getString(R.string.InuPillResponse), data.fields.size.toString()) {
                confirm(R.string.InuPillResponse, data.body.take(8192), R.string.InuPillFields) { insertField() }
            }
        }
    }

    private fun changeRequest(next: PillSpec) {
        draft = next.copy(secrets = emptyList())
        response = null
        redraw()
    }

    private fun interval(seconds: Int) = if (seconds == 0) getString(R.string.InuTypingSpoofOff) else LocaleController.formatTTLString(seconds)

    private fun ready(): Boolean {
        val error = when {
            !draft.validRequest() -> R.string.InuPillInvalid
            draft.secretNames().any { keys[it].isNullOrBlank() } -> R.string.InuPillKeys
            draft.needsLocation() && !WeatherLocationHelper.hasFixedPoint() -> R.string.InuPillLocationInfo
            else -> return true
        }
        fail(error)
        return false
    }

    private fun review(label: Int, done: () -> Unit) {
        val message = buildString {
            if (draft.url.startsWith("http://", true)) append(getString(R.string.InuPillHttpWarning)).append("\n\n")
            append(draft.method).append(' ').append(draft.url)
            for ((key, value) in draft.headers) append("\n$key: $value")
            if (draft.method == "POST") append("\n\n").append(draft.body)
            append("\n\n").append(getString(R.string.InuPillRefresh)).append(" · ").append(interval(draft.refresh))
            if (draft.needsLocation()) append("\n").append(WeatherLocationHelper.label())
            if (draft.secretNames().isNotEmpty()) append("\n").append(draft.secretNames().joinToString())
        }
        confirm(R.string.InuPillRequest, message, label, done)
    }

    private fun testRequest() {
        if (testing || !InuConfig.PILL_STACK_ENABLED.value) return
        val spec = draft
        val credentials = keys
        val account = currentAccount
        val generation = InuHooks.slotGeneration(account)
        testing = true
        redraw()
        PillRequest.fetch(this, spec, credentials, true) {
            testing = false
            if (isFinished || parentActivity == null) return@fetch
            if (account == UserConfig.selectedAccount && InuHooks.isCurrentSlot(account, generation) &&
                InuConfig.PILL_STACK_ENABLED.value && spec.url == draft.url && spec.headers == draft.headers &&
                spec.body == draft.body && spec.method == draft.method && credentials == keys) {
                response = it
                if (it == null) fail(R.string.ErrorOccurred)
            }
            redraw()
        }
    }

    private fun paths(): List<String> {
        val paths = arrayListOf("\$now")
        if (draft.http) {
            paths.addAll(listOf("\$status", "\$ms", "\$updated", "\$body"))
            paths.addAll(response?.fields.orEmpty().map { it.first })
        } else if (draft.source != "local") paths.add(0, "value")
        return paths
    }

    private fun insertField() {
        val names = paths()
        val fields = response?.fields.orEmpty().toMap()
        choose(R.string.InuPillFields, names.map { name -> fields[name]?.let { "$name  ·  $it" } ?: name }) { index ->
            val name = names[index]
            if ("[*]" !in name) formatField(name)
            else {
                val aggregates = listOf("sum", "avg", "min", "max", "count", "first", "last", "join")
                choose(R.string.InuPillFields, aggregates) { formatField("$name|${aggregates[it]}") }
            }
        }
    }

    private fun formatField(path: String) {
        val formats = listOf("", "|compact", "|fixed:2", "|round", "|percent", "|sign", "|abs",
            "|div:100", "|mul:100", "|add:1", "|sub:1", "|time", "|ago", "|upper", "|lower", "|default:0")
        val tokens = formats.map { "{$path$it}" }
        val template = response?.template() ?: sample
        val labels = if ("[*]" in path) tokens else tokens.map { token ->
            val value = template.render(token).take(24)
            if (value == "—") token else "$token  ·  $value"
        }
        choose(R.string.InuPillText, labels) { selected ->
            val before = draft.text.takeUnless { it == "{\$status}" || it == "{value}" }.orEmpty()
            val initial = listOf(before, tokens[selected]).filter { it.isNotEmpty() }.joinToString(" ")
            showInputDialog(this, getString(R.string.InuPillText), initialText = initial) {
                if (it.length > 256) return@showInputDialog false
                draft = draft.copy(text = it)
                redraw()
                true
            }
        }
    }

    private fun editRule(index: Int, rule: PillRule) {
        presentFragment(PillRuleActivity(rule, paths()) { changed ->
            val list = draft.rules.toMutableList()
            if (changed == null) list.removeAt(index) else if (index == list.size) list.add(changed) else list[index] = changed
            draft = draft.copy(rules = list)
            redraw()
        })
    }

    private fun pickTarget(kind: String, picked: (Long) -> Unit) {
        if (kind == "folder") {
            val folders = MessagesController.getInstance(currentAccount).dialogFilters.filterNot { it.locked }
            choose(R.string.Folder, folders.map { it.name?.takeIf(String::isNotBlank) ?: getString(R.string.Chats) }) {
                picked(folders[it].id.toLong())
                redraw()
            }
        } else DialogPicker.pick(this) { id ->
            if (kind == "contact" && !DialogObject.isUserDialog(id)) fail(R.string.SelectContact)
            else {
                picked(id)
                redraw()
            }
        }
    }

    private fun action(title: Int, action: PillAction, change: (PillAction) -> Unit) {
        val label = when (action.kind) {
            "chat", "folder" -> if (action.owner == TelegramPills.userId(currentAccount))
                TelegramPills.label(currentAccount, action.kind, action.target.toLongOrNull() ?: 0L) else getString(R.string.Select)
            "plugin" -> PluginPills.choices().firstOrNull { it.first == action.target }?.second ?: getString(R.string.InuPillPluginAction)
            else -> TelegramPills.actions[action.kind]?.let { getString(it) }.orEmpty()
        }
        button(getString(title), label) {
            val actions = TelegramPills.actions.entries.filter { it.key != "plugin" || PluginPills.choices().isNotEmpty() }
            choose(title, actions.map { getString(it.value) }) { i ->
                when (val kind = actions[i].key) {
                    "chat", "folder" -> pickTarget(kind) { id ->
                        change(PillAction(kind, id.toString(), TelegramPills.userId(currentAccount)))
                    }
                    "plugin" -> {
                        val entries = PluginPills.choices()
                        choose(R.string.InuPillPluginAction, entries.map { it.second }) { change(PillAction(kind, entries[it].first)) }
                    }
                    "link" -> showInputDialog(this, getString(R.string.OpenLink), "https://",
                        action.target.takeIf { action.kind == "link" }, inputType = uriType) {
                        if (it.length > 2048) return@showInputDialog false
                        change(PillAction("link", it))
                        redraw()
                        true
                    }
                    else -> change(PillAction(kind))
                }
            }
        }
        if (action.kind == "link") info(action.target)
    }

    override fun save() {
        if (!InuConfig.PILL_STACK_ENABLED.value || currentAccount != UserConfig.selectedAccount || !draft.valid() ||
            !targetSelected(draft) || listOf(draft.tap, draft.hold).any { it.kind in listOf("folder", "chat") && it.owner == 0L }) return fail()
        val commit = {
            if (CustomPills.save(draft, keys)) finishFragment() else fail(R.string.InuPillLimit)
        }
        if (!draft.http) commit() else if (ready()) review(R.string.Save, commit)
    }

    private fun export(share: Boolean) {
        val spec = draft
        if (!spec.valid() || !spec.portable) return fail()
        val title = if (share) R.string.ProfileActionsShare else R.string.InuLocalNamesExport
        confirm(title, getString(R.string.InuPillExportInfo) + "\n\n" + spec.json(false).toString(2), title) {
            if (share) PillFiles.write(this, spec)
            else {
                pendingExport = spec
                PillFiles.save(this, spec)
            }
        }
    }

    override fun onActivityResultFragment(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != PillFiles.EXPORT) return super.onActivityResultFragment(requestCode, resultCode, data)
        val spec = pendingExport ?: return
        pendingExport = null
        if (resultCode == Activity.RESULT_OK) data?.data?.let { PillFiles.write(this, spec, it) }
    }

    companion object {
        private const val uriType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
    }
}
