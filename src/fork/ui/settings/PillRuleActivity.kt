package desu.inugram.ui.settings

import desu.inugram.helpers.pillstack.custom.PillRule
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R

internal class PillRuleActivity(
    initial: PillRule,
    private val paths: List<String>,
    private val applyRule: (PillRule?) -> Unit,
) : PillForm() {
    private var rule = initial
    private val existing = initial.path.isNotBlank()
    override val editable = true

    override fun getTitle() = getString(R.string.InuPillRule)

    override fun form() {
        header(R.string.InuPillIf)
        field(R.string.InuPillPath, rule.path, 256, "bitcoin.usd") { rule = rule.copy(path = it) }
        if (paths.isNotEmpty()) button(getString(R.string.InuPillFields), icon = R.drawable.msg_add) {
            choose(R.string.InuPillFields, paths) { rule = rule.copy(path = paths[it]) }
        }
        button(getString(R.string.InuPillOperator), rule.op) {
            choose(R.string.InuPillOperator, PillRule.operators) { rule = rule.copy(op = PillRule.operators[it]) }
        }
        if (rule.op != "empty") field(R.string.InuPillValue, rule.value, 128) { rule = rule.copy(value = it) }
        info()
        header(R.string.InuPillThen)
        field(R.string.InuPillText, rule.text, 256) { rule = rule.copy(text = it) }
        icon(rule.icon) { rule = rule.copy(icon = it) }
        color(rule.color) { rule = rule.copy(color = it) }
        if (existing) {
            info()
            button(getString(R.string.Delete), icon = R.drawable.msg_delete) {
                applyRule(null)
                finishFragment()
            }.red = true
        }
    }

    override fun save() {
        if (rule.path.isBlank() || rule.op != "empty" && rule.value.isBlank() ||
            rule.text.isBlank() && rule.color.isBlank() && rule.icon == null) return fail()
        applyRule(rule)
        finishFragment()
    }
}
