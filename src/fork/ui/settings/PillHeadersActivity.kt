package desu.inugram.ui.settings

import desu.inugram.helpers.pillstack.custom.PillSpec
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R

internal class PillHeadersActivity(
    initial: Map<String, String>,
    private val applyHeaders: (Map<String, String>) -> Unit,
) : PillForm() {
    private val headers = initial.toMutableMap()
    override val editable = true

    override fun getTitle() = getString(R.string.InuPillHeaders)

    override fun form() {
        for ((name, value) in headers) {
            button(name, value.take(32)) { edit(name) }
        }
        if (headers.size < 20) button(getString(R.string.Add), icon = R.drawable.msg_add) {
            showInputDialog(this, getTitle(), "Authorization") { name ->
                if (!PillSpec.validHeaderName(name) || headers.keys.any { it.equals(name, true) }) return@showInputDialog false
                edit(name)
                true
            }
        }
        info(getString(R.string.InuPillHeaderInfo))
    }

    private fun edit(name: String) {
        showInputDialog(this, name, "Bearer {secret.token}", headers[name]) {
            if (it.length > 1024) return@showInputDialog false
            if (it.isBlank()) headers.remove(name) else headers[name] = it
            redraw()
            true
        }
    }

    override fun save() {
        applyHeaders(headers.toMap())
        finishFragment()
    }
}
