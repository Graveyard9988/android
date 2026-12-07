package desu.inugram.helpers.proxy

import android.text.InputType
import desu.inugram.helpers.LocaleHelper
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.LocaleController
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
            val items = subs.map { sub ->
                val state = when {
                    sub.lastError != null -> LocaleController.getString(R.string.InuProxySubscriptionError)
                    sub.lastRefresh == 0L -> LocaleController.getString(R.string.InuProxySubscriptionNever)
                    else -> LocaleHelper.formatPluralString(R.plurals.InuProxyImported, sub.lastCount)
                }
                (sub.url + "\n" + state) as CharSequence
            }.toTypedArray()
            b.setItems(items) { _, idx ->
                subs.getOrNull(idx)?.let { showItemActions(fragment, it.id, it.url) }
            }
        }
        b.setPositiveButton(LocaleController.getString(R.string.InuProxySubscriptionAdd)) { _, _ ->
            showAddDialog(fragment)
        }
        b.setNeutralButton(LocaleController.getString(R.string.InuProxySubscriptionRefreshAll)) { _, _ ->
            doRefresh(fragment, null)
        }
        b.setNegativeButton(LocaleController.getString(R.string.Close), null)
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
        b.setPositiveButton(LocaleController.getString(R.string.Remove)) { _, _ ->
            ProxySubscriptionHelper.remove(id, true)
            BulletinFactory.of(fragment).createSimpleBulletin(
                R.raw.contact_check,
                LocaleController.getString(R.string.InuProxySubscriptionRemoved)
            ).show()
        }
        b.setNegativeButton(LocaleController.getString(R.string.Cancel), null)
        fragment.showDialog(b.create())
    }

    private fun doRefresh(fragment: BaseFragment, id: String?) {
        BulletinFactory.of(fragment).createSimpleBulletin(
            R.raw.contact_check,
            LocaleController.getString(R.string.InuProxySubscriptionRefreshing)
        ).show()
        ProxySubscriptionHelper.refresh(id) { added, error ->
            val failed = error != null && error != "busy"
            val text = when {
                failed -> LocaleController.getString(R.string.InuProxySubscriptionFailed)
                added > 0 -> LocaleHelper.formatPluralString(R.plurals.InuProxyImported, added)
                else -> LocaleController.getString(R.string.InuProxySubscriptionNoNew)
            }
            if (failed) BulletinFactory.of(fragment).createErrorBulletin(text).show()
            else BulletinFactory.of(fragment).createSimpleBulletin(R.raw.contact_check, text).show()
        }
    }
}
