package desu.inugram.ui.settings


import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.TextView
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.cloud.CloudSettingsHelper
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.SharePicker
import desu.inugram.helpers.cloud.SettingsBackupHelper
import desu.inugram.ui.createAccountPopup
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class BackupSettingsActivity : SettingsPageActivity(), NotificationCenter.NotificationCenterDelegate {
    private var syncSession: CloudSettingsHelper.CloudSession? = null
    private val syncAccount: Int get() = syncSession?.account ?: -1
    private var observedAccount: Int = -1
    private var activeOp: CloudSettingsHelper.CloudOp? = null
    private var cloudTs: Long = 0L
    private var loading: Boolean = false
    private var hasBackup: Boolean = false

    private var cloudCard: CloudSyncCell? = null

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuBackupSettings)

    override fun createView(context: Context): View {
        cancelActiveOp()
        cloudCard = null
        val existing = syncSession
        val session = if (existing != null && CloudSettingsHelper.isSessionValid(existing)) {
            existing
        } else {
            val stored = InuConfig.CLOUD_SYNC_ACCOUNT_ID.value
            if (stored == 0L) {
                CloudSettingsHelper.sessionForAccount(UserConfig.selectedAccount)?.also {
                    InuConfig.CLOUD_SYNC_ACCOUNT_ID.value = it.userId
                }
            } else {
                CloudSettingsHelper.resolveSession(stored)
            }
        }
        bindSession(session)
        val view = super.createView(context)
        reloadFromCloud()
        return view
    }

    override fun onResume() {
        super.onResume()
        val current = syncSession
        if (current != null && !CloudSettingsHelper.isSessionValid(current)) {
            cancelActiveOp()
            dismissCurrentDialog()
            bindSession(CloudSettingsHelper.resolveSession(InuConfig.CLOUD_SYNC_ACCOUNT_ID.value))
            reloadFromCloud()
        }
    }

    override fun onFragmentDestroy() {
        cancelActiveOp()
        detachAccountObservers()
        syncSession = null
        cloudCard = null
        super.onFragmentDestroy()
    }

    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        if (account != observedAccount) return
        when (id) {
            NotificationCenter.appDidLogout -> clearInvalidSession()
            NotificationCenter.onDatabaseReset -> {
                cancelActiveOp()
                dismissCurrentDialog()
                val current = syncSession
                val refreshed = current?.let { CloudSettingsHelper.sessionForAccount(it.account) }
                    ?.takeIf { it.userId == current.userId && it.isTestBackend == current.isTestBackend }
                bindSession(refreshed)
                if (!isFinished) reloadFromCloud()
            }
        }
    }

    private fun bindSession(session: CloudSettingsHelper.CloudSession?) {
        syncSession = session
        val targetAccount = session?.account ?: -1
        if (observedAccount == targetAccount) return
        detachAccountObservers()
        if (targetAccount >= 0) {
            val nc = NotificationCenter.getInstance(targetAccount)
            nc.addObserver(this, NotificationCenter.appDidLogout)
            nc.addObserver(this, NotificationCenter.onDatabaseReset)
            observedAccount = targetAccount
        }
    }

    private fun detachAccountObservers() {
        if (observedAccount < 0) return
        val nc = NotificationCenter.getInstance(observedAccount)
        nc.removeObserver(this, NotificationCenter.appDidLogout)
        nc.removeObserver(this, NotificationCenter.onDatabaseReset)
        observedAccount = -1
    }

    private fun cancelActiveOp() {
        val op = activeOp ?: return
        activeOp = null
        op.cancel()
    }

    private fun onOpCancelled() {
        if (activeOp == null) return
        activeOp = null
        if (loading) {
            loading = false
            if (!isFinished) refreshList()
        }
    }

    private fun clearInvalidSession() {
        cancelActiveOp()
        dismissCurrentDialog()
        bindSession(null)
        cloudTs = 0L
        hasBackup = false
        loading = false
        if (!isFinished) refreshList()
    }

    private fun startCloudOp(
        withLoading: Boolean = true,
        start: (CloudSettingsHelper.CloudSession) -> CloudSettingsHelper.CloudOp,
    ) {
        if (withLoading && loading) return
        val session = currentValidSession() ?: return
        cancelActiveOp()
        if (withLoading) {
            loading = true
            refreshList()
        }
        val op = start(session)
        if (op.alive()) {
            activeOp = op
        } else if (op.cancelled && loading) {
            loading = false
            if (!isFinished) refreshList()
        }
    }

    private fun currentValidSession(): CloudSettingsHelper.CloudSession? {
        val session = syncSession ?: return null
        if (CloudSettingsHelper.isSessionValid(session)) return session
        clearInvalidSession()
        return null
    }

    private fun activeAccountIndices(): List<Int> =
        (0 until UserConfig.MAX_ACCOUNT_COUNT).filter { UserConfig.getInstance(it).isClientActivated }

    private fun accountLabel(account: Int): String {
        val user = UserConfig.getInstance(account).currentUser ?: return ""
        return UserObject.getUserName(user)
    }

    private fun formatDate(ts: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ts))

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(UItem.asCustom(CARD_CLOUD, getOrCreateCloudCard()))

        val opsEnabled = syncAccount >= 0 && hasBackup && !loading
        items.add(
            UItem.asButton(
                BUTTON_SYNC_NOW,
                R.drawable.msg_retry,
                LocaleController.getString(R.string.InuCloudSyncNow),
            ).setEnabled(syncAccount >= 0 && !loading)
        )
        items.add(
            UItem.asButton(
                BUTTON_RESTORE,
                R.drawable.entiny_backup_restore,
                LocaleController.getString(R.string.InuCloudRestore),
            ).setEnabled(opsEnabled)
        )
        items.add(
            UItem.asButton(
                BUTTON_DELETE,
                R.drawable.entiny_cloud_off,
                LocaleController.getString(R.string.InuCloudDelete),
            ).red().setEnabled(opsEnabled)
        )
        items.add(
            UItem.asShadow(
                AndroidUtilities.replaceLinks(
                    LocaleController.getString(R.string.InuCloudSyncDesc), resourceProvider
                )
            )
        )

        items.add(
            UItem.asButton(
                BUTTON_EXPORT,
                R.drawable.msg_shareout,
                LocaleController.getString(R.string.InuBackupExport)
            )
        )
        items.add(
            UItem.asButton(
                BUTTON_IMPORT,
                R.drawable.msg_download,
                LocaleController.getString(R.string.InuBackupImport)
            )
        )
        items.add(
            UItem.asButton(
                BUTTON_RESET,
                R.drawable.msg_reset_solar,
                LocaleController.getString(R.string.InuBackupReset)
            ).red()
        )
        items.add(UItem.asShadow(null))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            BUTTON_EXPORT -> launchExport()
            BUTTON_IMPORT -> launchImport()
            BUTTON_RESET -> confirmReset()
            BUTTON_SYNC_NOW -> onSyncClick()
            BUTTON_RESTORE -> if (syncAccount >= 0 && !loading) onRestoreClick()
            BUTTON_DELETE -> if (syncAccount >= 0 && !loading) onDeleteClick()
        }
    }

    private fun toggleAutoSync() {
        InuConfig.CLOUD_SYNC_AUTO_USER_SET.value = true
        InuConfig.CLOUD_SYNC_AUTO.toggle()
        CloudSettingsHelper.syncAutoSyncListener()
        updateCloudCard(animated = true)
    }

    private fun refreshList() {
        updateCloudCard(animated = false)
        listView?.adapter?.update(true)
        listView?.post { updateOpsAlpha() }
    }

    private fun updateOpsAlpha() {
        val lv = listView ?: return
        val adapter = lv.adapter ?: return
        for (i in 0 until lv.childCount) {
            val child = lv.getChildAt(i)
            val pos = lv.getChildAdapterPosition(child)
            val item = adapter.getItem(pos) ?: continue
            if (item.id == BUTTON_SYNC_NOW || item.id == BUTTON_RESTORE || item.id == BUTTON_DELETE) {
                child.alpha = if (item.enabled) 1f else 0.5f
            }
        }
    }

    private fun getCloudStatus(): CharSequence = when {
        syncAccount < 0 -> LocaleController.getString(R.string.InuCloudSyncAccountInactive)
        loading -> LocaleController.getString(R.string.InuCloudSyncing)
        cloudTs <= 0L -> "${accountLabel(syncAccount)} · ${LocaleController.getString(R.string.InuCloudSyncNever)}"
        else -> "${accountLabel(syncAccount)} · ${
            LocaleController.formatString(R.string.InuCloudSyncedAt, formatDate(cloudTs))
        }"
    }

    private fun getOrCreateCloudCard(): CloudSyncCell {
        cloudCard?.let { return it }
        val card = CloudSyncCell(
            context,
            resourceProvider,
            onPickAccount = { anchor -> showAccountPicker(anchor) },
            onToggleAuto = { toggleAutoSync() },
        )
        cloudCard = card
        updateCloudCard(animated = false)
        return card
    }

    private fun updateCloudCard(animated: Boolean) {
        cloudCard?.setState(syncAccount, getCloudStatus(), InuConfig.CLOUD_SYNC_AUTO.value, animated)
    }

    private fun showAccountPicker(anchor: View) {
        val accounts = activeAccountIndices()
        if (accounts.isEmpty()) return
        createAccountPopup(this, anchor, accounts, syncAccount) { acc ->
            cancelActiveOp()
            CloudSettingsHelper.cancelPendingAutoSync()
            val session = CloudSettingsHelper.sessionForAccount(acc)
            if (session != null) InuConfig.CLOUD_SYNC_ACCOUNT_ID.value = session.userId
            bindSession(session)
            reloadFromCloud()
        }.show()
    }

    private fun reloadFromCloud() {
        cancelActiveOp()
        cloudTs = 0L
        hasBackup = false
        loading = false
        refreshList()
        startCloudOp(withLoading = false) { session ->
            CloudSettingsHelper.fetchCloudTimestamp(session, ::onOpCancelled) { ts ->
                activeOp = null
                if (isFinished || parentActivity == null) return@fetchCloudTimestamp
                cloudTs = ts
                hasBackup = ts > 0
                refreshList()
            }
        }
    }

    private fun onSyncClick() = startCloudOp { session ->
        CloudSettingsHelper.syncToCloud(session, ::onOpCancelled) { ok, error ->
            activeOp = null
            if (isFinished || parentActivity == null) return@syncToCloud
            loading = false
            if (ok) {
                cloudTs = System.currentTimeMillis()
                hasBackup = true
            }
            refreshList()
            if (!ok) showError(R.string.InuCloudSyncFailed, error)
        }
    }

    private fun onRestoreClick() = startCloudOp { session ->
        CloudSettingsHelper.restoreFromCloud(session, ::onOpCancelled) { parsed, error ->
            activeOp = null
            if (isFinished || parentActivity == null) return@restoreFromCloud
            loading = false
            refreshList()
            if (parsed == null) {
                showError(R.string.InuCloudRestoreFailed, error)
                return@restoreFromCloud
            }
            SettingsBackupHelper.showImportConfirm(this, parsed)
        }
    }

    private fun onDeleteClick() = startCloudOp { session ->
        CloudSettingsHelper.deleteCloudBackup(session, ::onOpCancelled) { ok, error ->
            activeOp = null
            if (isFinished || parentActivity == null) return@deleteCloudBackup
            loading = false
            if (ok) {
                cloudTs = 0L
                hasBackup = false
            }
            refreshList()
            when {
                ok -> bulletin().createSimpleBulletin(
                    R.raw.done,
                    LocaleController.getString(R.string.InuCloudDeleteSuccess),
                ).show()

                error == null -> bulletin().createSimpleBulletin(
                    R.raw.chats_infotip,
                    LocaleController.getString(R.string.InuCloudNoBackup),
                ).show()

                else -> showError(R.string.InuCloudDeleteFailed, error)
            }
        }
    }

    private fun bulletin() = BulletinFactory.of(this)

    private fun showError(titleRes: Int, error: String?) {
        val title = LocaleController.getString(titleRes)
        val b = if (error.isNullOrEmpty()) bulletin().createSimpleBulletin(R.raw.error, title)
        else bulletin().createSimpleBulletin(R.raw.error, title, error)
        b.show()
    }

    private fun launchExport() {
        Utilities.globalQueue.postRunnable {
            val date = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val file = File(AndroidUtilities.getCacheDir(), "$date${SettingsBackupHelper.FILENAME_SUFFIX}")
            val err: String? = try {
                file.parentFile?.mkdirs()
                file.writeText(SettingsBackupHelper.export(), Charsets.UTF_8)
                null
            } catch (e: Exception) {
                e.message ?: e.javaClass.simpleName
            }
            AndroidUtilities.runOnUIThread {
                if (err != null) {
                    bulletin().createErrorBulletin(
                        LocaleController.formatString(R.string.InuBackupExportError, err)
                    ).show()
                    return@runOnUIThread
                }
                openSharePicker(file)
            }
        }
    }

    private fun openSharePicker(file: File) {
        SharePicker.showShareSheet(this, file, "application/json")
    }

    private fun launchImport() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "*/*"))
        }
        try {
            startActivityForResult(intent, REQ_IMPORT)
        } catch (e: Exception) {
            bulletin().createErrorBulletin(e.message ?: "").show()
        }
    }

    override fun onActivityResultFragment(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        val ctx = context ?: parentActivity ?: return
        if (requestCode == REQ_IMPORT) {
            Utilities.globalQueue.postRunnable {
                val parsed = try {
                    val text = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    if (text != null) SettingsBackupHelper.parse(text) else SettingsBackupHelper.ParseResult.BadFormat
                } catch (e: Exception) {
                    FileLog.e("BackupSettingsActivity: failed to read backup uri", e)
                    SettingsBackupHelper.ParseResult.BadFormat
                }
                AndroidUtilities.runOnUIThread {
                    SettingsBackupHelper.showImportConfirm(this, parsed)
                }
            }
        }
    }

    private fun confirmReset() {
        val ctx = parentActivity ?: return
        val dialog = AlertDialog.Builder(ctx, resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuBackupReset))
            .setMessage(LocaleController.getString(R.string.InuBackupResetConfirm))
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .setPositiveButton(LocaleController.getString(R.string.InuBackupReset)) { _, _ ->
                SettingsBackupHelper.resetAndPromptRestart(this)
            }
            .create()
        showDialog(dialog)
        (dialog.getButton(Dialog.BUTTON_POSITIVE) as? TextView)
            ?.setTextColor(getThemedColor(Theme.key_text_RedBold))
    }

    companion object {
        private val CARD_CLOUD = InuUtils.generateId()
        private val BUTTON_SYNC_NOW = InuUtils.generateId()
        private val BUTTON_RESTORE = InuUtils.generateId()
        private val BUTTON_DELETE = InuUtils.generateId()
        private val BUTTON_EXPORT = InuUtils.generateId()
        private val BUTTON_IMPORT = InuUtils.generateId()
        private val BUTTON_RESET = InuUtils.generateId()

        private const val REQ_IMPORT = 31002

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "backup",
            titleRes = R.string.InuBackupSettings,
            iconRes = R.drawable.entiny_cloud,
            factory = ::BackupSettingsActivity,
            parentTitleRes = R.string.InuRootSystem,
            entries = listOf(
                SearchRegistry.Entry("cloud-sync-now", R.string.InuCloudSyncNow, BUTTON_SYNC_NOW),
                SearchRegistry.Entry("cloud-restore", R.string.InuCloudRestore, BUTTON_RESTORE),
                SearchRegistry.Entry("cloud-delete", R.string.InuCloudDelete, BUTTON_DELETE),
                SearchRegistry.Entry("backup-export", R.string.InuBackupExport, BUTTON_EXPORT),
                SearchRegistry.Entry("backup-import", R.string.InuBackupImport, BUTTON_IMPORT),
                SearchRegistry.Entry("backup-reset", R.string.InuBackupReset, BUTTON_RESET),
                SearchRegistry.Entry("cloud-sync", R.string.InuCloudSync, CARD_CLOUD),
            ),
        )
    }
}
