package desu.inugram.helpers.proxy

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.widget.EditText
import desu.inugram.helpers.ProxyImportHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.SharedConfig.ProxyInfo
import org.telegram.tgnet.ConnectionsManager
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.CameraScanActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.PermissionRequest
import org.telegram.utils.proxy.ProxySettings

internal class ProxyBatch(private val fragment: BaseFragment, private val subscriptions: Boolean) {
    private fun tr(key: Int) = LocaleController.getString(key)
    private val title get() = tr(if (subscriptions) R.string.InuProxySubscriptions else R.string.Proxy)
    private fun builder() = AlertDialog.Builder(requireNotNull(fragment.parentActivity))
        .setTitle(title).setNegativeButton(tr(R.string.Cancel), null)

    private fun menu(actions: List<Pair<Int, () -> Unit>>) {
        if (fragment.parentActivity == null) return
        fragment.showDialog(builder().setItems(actions.map { tr(it.first) }.toTypedArray()) { _, i ->
            actions[i].second()
        }.create())
    }

    fun open() {
        val actions = mutableListOf<Pair<Int, () -> Unit>>()
        actions.add(R.string.Import to { editor(emptyList()) })
        actions.add(R.string.ScanQrCode to { scan() })
        if (if (subscriptions) ProxySubscriptionHelper.all().isNotEmpty() else SharedConfig.proxyList.isNotEmpty()) {
            actions.add(R.string.Select to { select() })
        }
        menu(actions)
    }

    private class Row(val label: String, val sub: ProxySubscription? = null, val info: ProxyInfo? = null) {
        val link = sub?.url ?: requireNotNull(info).settings.link
    }

    fun single(sub: ProxySubscription) = actions(listOf(Row(SubscriptionUrl.label(sub.url, sub.id), sub)))

    private fun select() {
        val rows = if (subscriptions) ProxySubscriptionHelper.all().map { Row(SubscriptionUrl.label(it.url, it.id), it) }
        else SharedConfig.proxyList.mapIndexed { i, info ->
            val s = info.settings
            Row("${i + 1} · ${s.type} · ${s.address.substringBefore('/')}:${s.port}", info = info)
        }
        val checks = BooleanArray(rows.size)
        val dialog = builder().setMultiChoiceItems(rows.map { it.label }.toTypedArray(), checks) { _, i, on ->
            checks[i] = on
        }.setNeutralButton(tr(R.string.SelectAll), null).setPositiveButton(tr(R.string.Next), null).create()
        fragment.showDialog(dialog)
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
            val on = checks.any { !it }
            checks.fill(on)
            checks.indices.forEach { dialog.listView.setItemChecked(it, on) }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).text = tr(if (on) R.string.DeselectAll else R.string.SelectAll)
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            val chosen = rows.filterIndexed { i, _ -> checks[i] }
            if (chosen.isNotEmpty()) {
                dialog.dismiss()
                actions(chosen)
            }
        }
    }

    private fun actions(rows: List<Row>) {
        val options = mutableListOf<Pair<Int, () -> Unit>>()
        if (subscriptions) options.add(R.string.InuProxySubscriptionRefresh to {
            ProxySubscriptionMenuHelper.doRefresh(fragment, rows.mapTo(hashSetOf()) { it.sub!!.id })
        })
        options.add(R.string.Edit to { editor(rows) })
        options.add((if (rows.size == 1) R.string.ShareLink else R.string.ShareLinks) to {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, rows.joinToString("\n") { it.link })
            runCatching { fragment.parentActivity?.startActivity(Intent.createChooser(send, title)) }.onFailure { error() }
        })
        options.add(R.string.QrCode to { ProxyQr.show(fragment, rows.map { it.link }) })
        options.add((if (subscriptions && rows.size == 1) R.string.InuProxySubscriptionRemove else R.string.Delete) to { confirm(rows) })
        menu(options)
    }

    private fun error() {
        if (fragment.parentActivity != null) BulletinFactory.of(fragment).createErrorBulletin(tr(R.string.ErrorOccurred)).show()
    }

    private fun scan() {
        PermissionRequest.ensureAllPermissions(R.raw.permission_request_camera, R.string.PermissionNoCameraWithHint,
            arrayOf(Manifest.permission.CAMERA)) { granted ->
            if (granted && fragment.parentActivity != null) {
                CameraScanActivity.showAsSheet(fragment, true, CameraScanActivity.TYPE_QR,
                    object : CameraScanActivity.CameraScanActivityDelegate {
                        override fun didFindQr(text: String) {
                            AndroidUtilities.runOnUIThread({ editor(emptyList(), text) }, 350L)
                        }
                    })
            }
        }
    }

    private fun editor(rows: List<Row>, initial: String = rows.joinToString("\n") { it.link }) {
        val context = fragment.parentActivity ?: return
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            minLines = 3
            maxLines = 12
            hint = if (subscriptions) "https://…" else "https://t.me/proxy?…"
            setText(initial)
        }
        val dialog = builder().setTitle("$title · " + tr(if (rows.isEmpty()) R.string.Import else R.string.Edit))
            .setMessage(tr(R.string.InuProxyBatchLines)).setView(input).setPositiveButton(tr(R.string.Save), null).create()
        fragment.showDialog(dialog)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            val lines = input.text.toString().lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            if (lines.isEmpty() || rows.isNotEmpty() && lines.size != rows.size || !save(rows, lines)) {
                input.error = tr(if (subscriptions && lines.size == 1 && SubscriptionUrl.parse(lines.first()) == null)
                    R.string.InuProxySubscriptionInvalid else R.string.InuProxyBatchInvalid)
            } else dialog.dismiss()
        }
    }

    private fun save(rows: List<Row>, lines: List<String>): Boolean {
        if (subscriptions) {
            val ids = ProxySubscriptionHelper.saveUrls(rows.map { it.sub!! }, lines) ?: return false
            ProxySubscriptionMenuHelper.doRefresh(fragment, ids)
            return true
        }
        val items = lines.map { line ->
            if (line.any { it.isWhitespace() }) return false
            val s = runCatching { ProxySettings.fromUri(Uri.parse(line)) ?: ProxyLinkParser.parse(line) }.getOrNull()
                ?: return false
            if (!s.isValid || ProxyListToolsHelper.invalidSecret(s) || s.type != ProxySettings.Type.WEB && s.port !in 1..65535) return false
            s
        }
        if (rows.isEmpty()) {
            ProxyImportHelper.add(fragment, items)
            return true
        }
        val selected = rows.map { it.info!! }.toSet()
        if (rows.any { it.info !in SharedConfig.proxyList || it.info!!.settings.link != it.link }) return false
        val known = SharedConfig.proxyList.filterNot { it in selected }.mapTo(hashSetOf()) { it.settings }
        if (!items.all { known.add(it) }) return false
        val changed = rows.indices.filter { items[it] != rows[it].info!!.settings }
        ProxySubscriptionHelper.detach(changed.mapTo(hashSetOf()) { rows[it].link })
        for (i in changed) {
            val info = rows[i].info!!
            info.settings = items[i]
            info.availableCheckTime = 0
            info.ping = 0
            info.available = false
            if (info === SharedConfig.currentProxy) {
                val prefs = MessagesController.getGlobalMainSettings()
                val editor = prefs.edit()
                info.settings.toSharedPreferences(editor)
                editor.apply()
                ConnectionsManager.setProxySettings(prefs.getBoolean("proxy_enabled", false), info.settings)
            }
        }
        SharedConfig.saveProxyList()
        notifyList()
        return true
    }

    private fun confirm(rows: List<Row>) {
        val b = builder().setTitle(tr(R.string.Delete) + " · " + rows.size)
        if (subscriptions) {
            b.setMessage(tr(R.string.InuProxySubscriptionRemoveConfirm))
                .setPositiveButton(tr(R.string.InuProxySubscriptionRemoveProxies)) { _, _ -> remove(rows, true) }
                .setNeutralButton(tr(R.string.InuProxySubscriptionKeepProxies)) { _, _ -> remove(rows, false) }
        } else {
            b.setMessage(tr(if (rows.size == 1) R.string.DeleteProxyConfirm else R.string.DeleteProxyMultiConfirm))
                .setPositiveButton(tr(R.string.Delete)) { _, _ -> remove(rows, false) }
        }
        fragment.showDialog(b.create())
    }

    private fun remove(rows: List<Row>, drop: Boolean) {
        if (subscriptions) {
            val current = ProxySubscriptionHelper.all()
            if (rows.any { it.sub !in current }) return error()
            rows.forEach { ProxySubscriptionHelper.remove(it.sub!!.id, drop) }
            if (rows.size == 1) BulletinFactory.of(fragment).createSimpleBulletin(
                R.raw.contact_check, tr(R.string.InuProxySubscriptionRemoved)
            ).show()
            ProxySubscriptionMenuHelper.openManager(fragment)
        } else {
            if (rows.any { it.info !in SharedConfig.proxyList || it.info!!.settings.link != it.link }) return error()
            ProxySubscriptionHelper.detach(rows.mapTo(hashSetOf()) { it.link })
            rows.forEach { SharedConfig.deleteProxy(it.info!!) }
        }
        notifyList()
    }

    private fun notifyList() {
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
    }
}
