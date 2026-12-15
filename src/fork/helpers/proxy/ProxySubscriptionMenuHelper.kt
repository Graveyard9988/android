package desu.inugram.helpers.proxy

import org.telegram.utils.proxy.ProxySettings
import org.telegram.messenger.SharedConfig
import android.content.Context
import android.content.ClipboardManager
import android.text.InputType
import desu.inugram.helpers.LocaleHelper
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory

// entiny: dialog-only ui, no new Activity, so the whole feature stays inside src/fork and
// settings/search registry do not need to learn a new row.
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
            for (sub in subs) {
                val state = when {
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
                rows.add(sub.url + "\n" + listOfNotNull(state, updated).joinToString(" · "))
            }
            b.setItems(rows.toTypedArray()) { _, idx ->
                if (idx == 0) doRefresh(fragment, null)
                else subs.getOrNull(idx - 1)?.let { showItemActions(fragment, it.id, it.url) }
            }
        }
        b.setPositiveButton(LocaleController.getString(R.string.InuProxySubscriptionAdd)) { _, _ ->
            showAddDialog(fragment)
        }
        b.setNeutralButton(LocaleController.getString(R.string.InuProxySubscriptionSettings)) { _, _ ->
            showSettings(fragment)
        }
        b.setNegativeButton(LocaleController.getString(R.string.Close), null)
        fragment.showDialog(b.create())
    }

    private val intervals = intArrayOf(1, 3, 6, 12, 24)

    private fun showSettings(fragment: BaseFragment) {
        val activity = fragment.parentActivity ?: return
        val merge = ProxySubscriptionConfig.MERGE.value
        val auto = ProxySubscriptionConfig.AUTO.value
        val hours = ProxySubscriptionConfig.INTERVAL_H.value
        val rows = arrayOf<CharSequence>(
            LocaleController.formatString(
                R.string.InuProxySubscriptionModeRow,
                LocaleController.getString(if (merge) R.string.InuProxySubscriptionModeMerge else R.string.InuProxySubscriptionModeReplace),
            ),
            LocaleController.formatString(
                R.string.InuProxySubscriptionAutoRow,
                LocaleController.getString(if (auto) R.string.InuProxySubscriptionOn else R.string.InuProxySubscriptionOff),
            ),
            LocaleController.formatString(R.string.InuProxySubscriptionIntervalRow, hours),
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
                2 -> {
                    val next = intervals.firstOrNull { it > hours } ?: intervals.first()
                    ProxySubscriptionConfig.INTERVAL_H.value = next
                    ProxySubscriptionHelper.onAutoSettingsChanged()
                }
            }
            showSettings(fragment)
        }
        b.setNegativeButton(LocaleController.getString(R.string.Close)) { _, _ -> showList(fragment) }
        fragment.showDialog(b.create())
    }

    private fun showItemActions(fragment: BaseFragment, id: String, url: String) {
        val activity = fragment.parentActivity ?: return
        val opts = arrayOf<CharSequence>(
            LocaleController.getString(R.string.InuProxySubscriptionRefresh),
            LocaleController.getString(R.string.InuProxySubscriptionRemove),
        )
        val b = AlertDialog.Builder(activity)
        b.setTitle(url)
        b.setItems(opts) { _, w ->
            if (w == 0) doRefresh(fragment, id) else confirmRemove(fragment, id)
        }
        b.setNegativeButton(LocaleController.getString(R.string.Cancel), null)
        fragment.showDialog(b.create())
    }

    private fun showAddDialog(fragment: BaseFragment) {
        showInputDialog(
            fragment = fragment,
            title = LocaleController.getString(R.string.InuProxySubscriptionAdd),
            hint = "https://",
            inputType = InputType.TYPE_TEXT_VARIATION_URI,
        ) { text ->
            val sub = ProxySubscriptionHelper.add(text.trim())
            if (sub == null) {
                BulletinFactory.of(fragment).createErrorBulletin(
                    LocaleController.getString(R.string.InuProxySubscriptionInvalid)
                ).show()
                false
            } else {
                doRefresh(fragment, sub.id)
                true
            }
        }
    }

    private fun confirmRemove(fragment: BaseFragment, id: String) {
        val activity = fragment.parentActivity ?: return
        val b = AlertDialog.Builder(activity)
        b.setTitle(LocaleController.getString(R.string.InuProxySubscriptionRemove))
        b.setMessage(LocaleController.getString(R.string.InuProxySubscriptionRemoveConfirm))
        b.setPositiveButton(LocaleController.getString(R.string.InuProxySubscriptionRemoveProxies)) { _, _ ->
            removeSubscription(fragment, id, true)
        }
        b.setNeutralButton(LocaleController.getString(R.string.InuProxySubscriptionKeepProxies)) { _, _ ->
            removeSubscription(fragment, id, false)
        }
        b.setNegativeButton(LocaleController.getString(R.string.Cancel), null)
        fragment.showDialog(b.create())
    }

    private fun removeSubscription(fragment: BaseFragment, id: String, dropProxies: Boolean) {
        ProxySubscriptionHelper.remove(id, dropProxies)
        if (dropProxies) {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
        }
        BulletinFactory.of(fragment).createSimpleBulletin(
            R.raw.contact_check,
            LocaleController.getString(R.string.InuProxySubscriptionRemoved)
        ).show()
    }

    private fun doRefresh(fragment: BaseFragment, id: String?) {
        BulletinFactory.of(fragment).createSimpleBulletin(
            R.raw.contact_check,
            LocaleController.getString(R.string.InuProxySubscriptionRefreshing)
        ).show()
        ProxySubscriptionHelper.refresh(id) { added, error ->
            // a refresh is already running and its own bulletin is up, so there is nothing to report here
            if (error == "busy") return@refresh
            val failed = error != null
            val text = when {
                failed -> LocaleController.getString(R.string.InuProxySubscriptionFailed)
                added > 0 -> LocaleHelper.formatPluralString(R.plurals.InuProxyImported, added)
                else -> LocaleController.getString(R.string.InuProxySubscriptionNoNew)
            }
            if (failed) BulletinFactory.of(fragment).createErrorBulletin(text).show()
            else BulletinFactory.of(fragment).createSimpleBulletin(R.raw.contact_check, text).show()
        }
    }

    fun importFromClipboard(fragment: BaseFragment) {
        val context = fragment.context ?: return
        val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.primaryClip
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()

        add(fragment, parse(text))
    }

    private fun parse(text: String): List<ProxySettings> =
        ProxyLinkParser.parseAll(text)
            .filter { it.isValid }
            .distinct()

    private fun add(fragment: BaseFragment, proxies: List<ProxySettings>) {
        SharedConfig.loadProxyList()
        val known = SharedConfig.proxyList.mapTo(HashSet()) { it.settings }
        val imported = proxies.asSequence()
            .filter { known.add(it) }
            .map { SharedConfig.ProxyInfo(it) }
            .toList()

        if (imported.isEmpty()) {
            BulletinFactory.of(fragment).createErrorBulletin(
                LocaleController.getString(R.string.InuProxyImportNothing)
            ).show()
            return
        }
        SharedConfig.proxyList.addAll(0, imported)
        SharedConfig.saveProxyList()
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
        BulletinFactory.of(fragment).createSimpleBulletin(
            R.raw.contact_check,
            LocaleHelper.formatPluralString(R.plurals.InuProxyImported, imported.size)
        ).show()
    }
}
