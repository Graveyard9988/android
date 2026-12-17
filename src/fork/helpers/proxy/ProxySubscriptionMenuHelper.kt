package desu.inugram.helpers.proxy

import android.app.TimePickerDialog
import android.text.InputType
import java.util.Calendar
import java.util.Locale
import desu.inugram.helpers.LocaleHelper
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory

object ProxySubscriptionMenuHelper {

    @JvmStatic
    fun openManager(fragment: BaseFragment) {
        if (!ProxySubscriptionConfig.ENABLED.value) {
            ProxySubscriptionConfig.ENABLED.value = true
            ProxySubscriptionHelper.init()
        }
        showList(fragment)
    }

    private fun showList(fragment: BaseFragment) {
        val activity = fragment.parentActivity ?: return
        val subs = ProxySubscriptionHelper.all()
        val b = AlertDialog.Builder(activity)
        b.setTitle(LocaleController.getString(R.string.InuProxySubscriptions))
        if (subs.isEmpty()) {
            b.setMessage(LocaleController.getString(R.string.InuProxySubscriptionsEmpty))
        } else {
            val rows = ArrayList<CharSequence>()
            rows.add(LocaleController.getString(R.string.InuProxySubscriptionRefreshAll))
            rows.add(LocaleController.getString(R.string.InuProxyBatch))
            for (sub in subs) {
                val state = when {
                    sub.lastError == "invalid-secret" -> LocaleController.getString(R.string.InuProbeBadSecret)
                    sub.lastError != null -> LocaleController.getString(R.string.InuProxySubscriptionError)
                    sub.lastRefresh == 0L -> LocaleController.getString(R.string.InuProxySubscriptionNever)
                    else -> LocaleHelper.formatPluralString(R.plurals.InuProxyImported, sub.lastCount)
                }
                // entiny: after a failed refresh lastRefresh still holds the last good one, so both show together
                val updated = if (sub.lastRefresh > 0L) {
                    LocaleController.formatString(
                        R.string.InuProxySubscriptionUpdated,
                        LocaleController.formatDateTime(sub.lastRefresh / 1000, true),
                    )
                } else null
                rows.add(SubscriptionUrl.label(sub.url, sub.id) + "\n" + listOfNotNull(state, updated).joinToString(" · "))
            }
            b.setItems(rows.toTypedArray()) { _, idx ->
                if (idx == 0) doRefresh(fragment, null)
                else if (idx == 1) ProxyBatch(fragment, true).open()
                else subs.getOrNull(idx - 2)?.let { ProxyBatch(fragment, true).single(it) }
            }
        }
        b.setPositiveButton(LocaleController.getString(R.string.InuProxySubscriptionAdd)) { _, _ ->
            ProxyBatch(fragment, true).open()
        }
        b.setNeutralButton(LocaleController.getString(R.string.InuProxySubscriptionSettings)) { _, _ ->
            showSettings(fragment)
        }
        b.setNegativeButton(LocaleController.getString(R.string.Close), null)
        fragment.showDialog(b.create())
    }

    private fun chooseSchedule(fragment: BaseFragment) {
        val context = fragment.parentActivity ?: return
        val units = arrayOf(R.string.SecretChatTimerHours, R.string.SecretChatTimerDays, R.string.SecretChatTimerWeeks,
            R.string.MessageScheduledRepeatOptionDaily)
        fun apply(hours: Int, minute: Int) {
            if (hours > 0) ProxySubscriptionConfig.INTERVAL_H.value = hours
            ProxySubscriptionConfig.DAILY_MINUTE.value = minute
            ProxySubscriptionConfig.AUTO.value = true
            ProxySubscriptionHelper.onAutoSettingsChanged()
            showSettings(fragment)
        }
        val dialog = AlertDialog.Builder(context)
        dialog.setTitle(LocaleController.getString(R.string.InuProxySubscriptionSettings))
        dialog.setItems(units.map { LocaleController.getString(it) as CharSequence }.toTypedArray()) { _, unit ->
            if (unit == 3) {
                val now = Calendar.getInstance()
                val minute = ProxySubscriptionConfig.DAILY_MINUTE.value.takeIf { it in 0..1439 }
                    ?: (now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE))
                fragment.showDialog(TimePickerDialog(context, { _, h, m -> apply(0, h * 60 + m) },
                    minute / 60, minute % 60, true))
            } else {
                val factor = intArrayOf(1, 24, 168)[unit]
                showInputDialog(fragment = fragment, title = LocaleController.getString(units[unit]),
                    hint = "1…${8760 / factor}", inputType = InputType.TYPE_CLASS_NUMBER) { raw ->
                    val n = raw.trim().toIntOrNull() ?: return@showInputDialog false
                    if (n !in 1..(8760 / factor)) return@showInputDialog false
                    apply(n * factor, -1)
                    true
                }
            }
        }
        fragment.showDialog(dialog.create())
    }

    private fun showSettings(fragment: BaseFragment) {
        val activity = fragment.parentActivity ?: return
        val merge = ProxySubscriptionConfig.MERGE.value
        val auto = ProxySubscriptionConfig.AUTO.value
        val hours = ProxySubscriptionConfig.INTERVAL_H.value
        val minute = ProxySubscriptionConfig.DAILY_MINUTE.value
        val rows = arrayOf<CharSequence>(
            LocaleController.formatString(
                R.string.InuProxySubscriptionModeRow,
                LocaleController.getString(if (merge) R.string.InuProxySubscriptionModeMerge else R.string.InuProxySubscriptionModeReplace),
            ),
            LocaleController.formatString(
                R.string.InuProxySubscriptionAutoRow,
                LocaleController.getString(if (auto) R.string.InuProxySubscriptionOn else R.string.InuProxySubscriptionOff),
            ),
            if (minute in 0..1439) LocaleController.getString(R.string.MessageScheduledRepeatOptionDaily) +
                String.format(Locale.ROOT, " %02d:%02d", minute / 60, minute % 60)
            else LocaleController.formatString(R.string.InuProxySubscriptionIntervalRow, hours),
        )
        val b = AlertDialog.Builder(activity)
        b.setTitle(LocaleController.getString(R.string.InuProxySubscriptionSettings))
        b.setItems(rows) { _, which ->
            when (which) {
                0 -> ProxySubscriptionConfig.MERGE.value = !merge
                1 -> {
                    ProxySubscriptionConfig.AUTO.value = !auto
                    ProxySubscriptionHelper.onAutoSettingsChanged()
                }
                2 -> return@setItems chooseSchedule(fragment)
            }
            showSettings(fragment)
        }
        b.setNegativeButton(LocaleController.getString(R.string.Close)) { _, _ -> showList(fragment) }
        fragment.showDialog(b.create())
    }

    internal fun doRefresh(fragment: BaseFragment, ids: Set<String>?) {
        BulletinFactory.of(fragment).createSimpleBulletin(
            R.raw.contact_check,
            LocaleController.getString(R.string.InuProxySubscriptionRefreshing)
        ).show()
        ProxySubscriptionHelper.refreshSelected(ids) { added, error ->
            // a refresh is already running and its own bulletin is up, so there is nothing to report here
            if (fragment.isFinished || fragment.parentActivity == null || error == "busy") return@refreshSelected
            val failed = error != null
            val text = when {
                error == "invalid-secret" -> LocaleController.getString(R.string.InuProbeBadSecret)
                failed -> LocaleController.getString(R.string.InuProxySubscriptionFailed)
                added > 0 -> LocaleHelper.formatPluralString(R.plurals.InuProxyImported, added)
                else -> LocaleController.getString(R.string.InuProxySubscriptionNoNew)
            }
            if (failed) BulletinFactory.of(fragment).createErrorBulletin(text).show()
            else BulletinFactory.of(fragment).createSimpleBulletin(R.raw.contact_check, text).show()
        }
    }
}
