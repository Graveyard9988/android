package desu.inugram.helpers.pillstack.custom

import android.content.Context
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.core.pillstack.PillTemplate
import desu.inugram.helpers.pillstack.PillStackView
import desu.inugram.helpers.pillstack.WeatherLocationHelper
import desu.inugram.ui.settings.PillEditorActivity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.browser.Browser
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.LaunchActivity
import java.text.DateFormat
import java.util.Date

internal class CustomPill(context: Context, theme: Theme.ResourcesProvider?, private val spec: PillSpec) :
    FacePill(context, theme, spec.id), NotificationCenter.NotificationCenterDelegate {

    private var sequence = 0
    private var watching = -1
    private var result: PillResponse? = null
    private var template = PillTemplate()
    private var updating = false
    private val refresh = Runnable { onUpdateData(false) }
    private val account get() = (parent as? PillStackView)?.dialogs?.currentAccount ?: UserConfig.selectedAccount

    init {
        showFace(spec.face(template))
    }

    override fun getRefreshInterval() = if (spec.http) spec.refresh * 1000L else TelegramPills.interval(spec.source)

    override fun onStackVisibilityChanged(visible: Boolean) {
        if (stackVisible == visible) return
        val before = sequence
        super.onStackVisibilityChanged(visible)
        if (!visible) stop()
        else if (isAttachedToWindow) {
            observe()
            if (sequence == before) onUpdateData(false)
        }
    }

    override fun onAttachedToWindow() {
        val before = sequence
        super.onAttachedToWindow()
        if (stackVisible) {
            observe()
            if (sequence == before) onUpdateData(false)
        }
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    private fun observe() {
        if (watching >= 0 || spec.source !in listOf("folder", "chat", "mentions", "contact")) return
        watching = account
        val center = NotificationCenter.getInstance(watching)
        center.addObserver(this, NotificationCenter.dialogsNeedReload)
        center.addObserver(this, NotificationCenter.updateInterfaces)
        center.addObserver(this, NotificationCenter.dialogFiltersUpdated)
    }

    private fun stop() {
        sequence++
        if (spec.http && updating) PillRequest.unsubscribe(this)
        updating = false
        result = null
        template = PillTemplate()
        removeCallbacks(refresh)
        if (watching < 0) return
        val center = NotificationCenter.getInstance(watching)
        center.removeObserver(this, NotificationCenter.dialogsNeedReload)
        center.removeObserver(this, NotificationCenter.updateInterfaces)
        center.removeObserver(this, NotificationCenter.dialogFiltersUpdated)
        watching = -1
    }

    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        if (account != watching) return
        removeCallbacks(refresh)
        postDelayed(refresh, 250L)
    }

    override fun onUpdateData(force: Boolean) {
        if (!stackVisible || !isAttachedToWindow || !selectedInStack || updating || !InuConfig.PILL_STACK_ENABLED.value) return
        val owner = account
        if (owner != UserConfig.selectedAccount || CustomPills.get(spec.id) !== spec) return
        val generation = InuHooks.slotGeneration(owner)
        val request = ++sequence
        updating = true
        fun complete(data: PillTemplate, response: PillResponse? = null, failure: String? = null) {
            if (request != sequence) return
            updating = false
            if (!stackVisible || !isAttachedToWindow || !InuHooks.isCurrentSlot(owner, generation) ||
                owner != UserConfig.selectedAccount || CustomPills.get(spec.id) !== spec || !InuConfig.PILL_STACK_ENABLED.value) return
            result = response
            template = data
            stopLoading()
            val face = spec.face(data)
            showFace(if (failure == null) face else face.copy(text = failure, color = "RED"))
            markDataUpdated()
        }
        if (!spec.http) {
            TelegramPills.read(owner, spec) { complete(it) }
            return
        }
        val keys = CustomPills.keys(spec.id)
        if (spec.secretNames().any { keys[it].isNullOrBlank() }) {
            complete(PillTemplate(), failure = LocaleController.getString(R.string.InuPillKeys))
            return
        }
        if (spec.needsLocation() && !WeatherLocationHelper.hasFixedPoint()) {
            complete(PillTemplate(), failure = LocaleController.getString(R.string.InuWeatherLocationNotSet))
            return
        }
        PillRequest.fetch(this, spec, keys, force) { response ->
            val failure = when {
                response == null -> LocaleController.getString(R.string.Retry)
                response.status !in 200..299 && !spec.text.contains("\$status") && spec.rules.none { it.path == "\$status" } ->
                    "HTTP ${response.status}"
                else -> null
            }
            complete(response?.template() ?: PillTemplate(), response, failure)
        }
        if (updating && result == null) startLoading()
    }

    override fun onPillClicked() = run(spec.tap)

    override fun onPillLongClicked(): Boolean {
        if (spec.hold.kind == "none") return true
        run(spec.hold)
        return true
    }

    private fun run(action: PillAction) {
        if (account != UserConfig.selectedAccount || !stackVisible || !InuConfig.PILL_STACK_ENABLED.value) return
        if (spec.owner != 0L && spec.owner != TelegramPills.userId(account) && action.kind != "menu") return
        when (action.kind) {
            "none" -> Unit
            "refresh" -> onUpdateData(true)
            "copy" -> AndroidUtilities.addToClipboard(displayText())
            "details" -> details()
            "link" -> {
                val link = template.render(action.target)
                if (PillSpec.validLink(link)) Browser.openUrl(context, link)
            }
            "menu" -> showPillMenu {
                add(R.drawable.msg_info, LocaleController.getString(R.string.InuMessageDetails)) { details() }
                add(R.drawable.msg_retry, LocaleController.getString(R.string.Refresh)) { onUpdateData(true) }
                add(R.drawable.msg_copy, LocaleController.getString(R.string.Copy)) { AndroidUtilities.addToClipboard(displayText()) }
                add(R.drawable.msg_edit, LocaleController.getString(R.string.Edit)) {
                    LaunchActivity.getSafeLastFragment()?.presentFragment(PillEditorActivity(spec))
                }
                addSettingsEntry()
            }
            else -> (parent as? PillStackView)?.dialogs?.let {
                TelegramPills.run(it, action)
                if (!spec.http) onUpdateData(true)
            }
        }
    }

    private fun details() {
        val message = buildString {
            append(displayText())
            result?.let {
                append("\n\nHTTP ${it.status} · ${it.latency} ms\n")
                append(DateFormat.getDateTimeInstance().format(Date(it.time * 1000)))
                for ((key, value) in it.fields.take(20)) append("\n$key  ·  $value")
            }
        }
        AlertDialog.Builder(context, resourcesProvider).setTitle(spec.name).setMessage(message)
            .setPositiveButton(LocaleController.getString(R.string.OK), null)
            .setNeutralButton(LocaleController.getString(R.string.Refresh)) { _, _ -> onUpdateData(true) }
            .show()
    }
}
