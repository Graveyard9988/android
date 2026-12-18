package desu.inugram.ui.settings

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.net.Uri
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import desu.inugram.InuHooks
import desu.inugram.helpers.archive.ChatBackupCipher
import desu.inugram.helpers.archive.ChatBackupFile
import desu.inugram.helpers.archive.ChatBackupJob
import desu.inugram.helpers.archive.ChatBackupSpace
import desu.inugram.helpers.archive.ChatLibrary
import desu.inugram.helpers.chat.export.ExportMediaKind
import desu.inugram.helpers.chat.export.ExportOptions
import java.io.File
import java.util.Date
import kotlin.concurrent.thread
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.UsersSelectActivity

internal class ChatBackupActivity : SettingsPageActivity() {
    private val chats = linkedSetOf<Long>()
    private val types = linkedSetOf<ExportMediaKind>()
    private val labels = listOf(R.string.InuChatExportPhotos, R.string.InuChatExportVideos,
        R.string.InuChatExportVoice, R.string.InuChatExportVideoMessages, R.string.InuChatExportStickers,
        R.string.InuChatExportGifs, R.string.InuChatExportFiles)
    private var archives = emptyList<File>()
    private var job: ChatBackupJob? = null
    private var status = ""
    private var backupOwner = 0L
    private var backupGeneration = -1L
    private val ownerId by lazy { userConfig.clientUserId }

    override fun getTitle() = getString(R.string.InuChatBackups)

    private var foreground = false
    private var pendingCheck: (() -> Unit)? = null

    override fun onPause() {
        foreground = false
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        refresh()
        val resume = pendingCheck
        pendingCheck = null
        resume?.invoke()
    }

    private fun refresh() {
        if (ownerId <= 0 || ownerId != userConfig.clientUserId) return
        archives = ChatLibrary.snapshots(ownerId)
        listView?.adapter?.update(true)
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        if (inspecting) {
            items.add(UItem.asHeader(getString(R.string.InuArchiveRestore) + "…"))
            return
        }
        if (job != null) {
            if (job?.publishing == true) items.add(UItem.asHeader(getString(R.string.InuChatExportPacking)))
            else {
                if (job?.checking == true) items.add(UItem.asHeader(getString(R.string.InuBackupChecking)))
                items.add(UItem.asButton(4, R.drawable.msg_delete, getString(R.string.Cancel), status))
            }
            return
        }
        items.add(UItem.asButton(3, R.drawable.msg_download, getString(R.string.InuArchiveRestore), ".egchats"))
        items.add(UItem.asShadow(getString(R.string.InuChatImportInfo)))
        items.add(UItem.asButton(1, R.drawable.msg2_chats_add, getString(R.string.InuArchiveScopeAdd), chats.size.toString()))
        for (id in chats) items.add(UItem.asFilterChat(true, id))
        items.add(UItem.asShadow(getString(R.string.InuChatBackupInfo)))
        items.add(UItem.asHeader(getString(R.string.InuChatExportSectionMedia)))
        items.add(UItem.asCheck(5, getString(R.string.InuChatExportMediaNone)).setChecked(types.isEmpty()))
        items.add(UItem.asCheck(6, getString(R.string.InuChatExportMediaAll)).setChecked(types.size == labels.size))
        for (kind in ExportMediaKind.entries) {
            items.add(UItem.asCheck(10 + kind.ordinal, getString(labels[kind.ordinal])).setChecked(kind in types))
        }
        if (chats.isNotEmpty()) items.add(UItem.asButton(2, R.drawable.msg_shareout, getString(R.string.InuArchiveBackup)))
        items.add(UItem.asShadow(null))
        for ((i, folder) in archives.withIndex()) {
            items.add(UItem.asButton(100 + i, R.drawable.msg2_chats_add, Date(folder.lastModified()).toString(), folder.name.take(8)))
        }
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (ownerId != userConfig.clientUserId) return
        if (item.viewType == UniversalAdapter.VIEW_TYPE_FILTER_CHAT) chats.remove(item.dialogId)
        else when (item.id) {
            1 -> {
                val picker = UsersSelectActivity(true, ArrayList(chats), 0)
                picker.setDelegate { ids, flags ->
                    if (flags != 0 || ids.any { DialogObject.isEncryptedDialog(it) }) {
                        Toast.makeText(ApplicationLoader.applicationContext, R.string.InuChooseIndividualChats, Toast.LENGTH_LONG).show()
                    } else {
                        chats.clear()
                        chats.addAll(ids)
                        refresh()
                    }
                }
                presentFragment(picker)
            }
            2 -> chooseBackup()
            3 -> {
                if (job != null || inspecting || !InuHooks.requireSlotReady(currentAccount)) return
                clearPendingBackup()
                backupOwner = ownerId
                backupGeneration = InuHooks.slotGeneration(currentAccount)
                pickFile(true)
            }
            4 -> job?.cancel()
            5 -> types.clear()
            6 -> if (types.size == labels.size) types.clear() else types.addAll(ExportMediaKind.entries)
            in 10..16 -> {
                val kind = ExportMediaKind.entries[item.id - 10]
                if (!types.add(kind)) types.remove(kind)
            }
            else -> archives.getOrNull(item.id - 100)?.let { presentFragment(ChatSnapshotActivity(ownerId, it)) }
        }
        listView?.adapter?.update(true)
    }

    private fun warnSpace(error: ChatBackupSpace.Shortage) {
        val ctx = parentActivity ?: return
        val message = LocaleController.formatString(R.string.InuBackupShortage,
            AndroidUtilities.formatFileSize(error.needed), AndroidUtilities.formatFileSize(error.available))
        showDialog(AlertDialog.Builder(ctx).setTitle(getString(R.string.InuChatBackups))
            .setMessage(message).setPositiveButton(getString(R.string.OK), null).create())
    }

    private fun createJob(restore: Boolean): ChatBackupJob {
        val options = ExportOptions().apply {
            photo = ExportMediaKind.PHOTO in types
            video = ExportMediaKind.VIDEO in types
            voice = ExportMediaKind.VOICE in types
            round = ExportMediaKind.ROUND in types
            sticker = ExportMediaKind.STICKER in types
            gif = ExportMediaKind.GIF in types
            document = ExportMediaKind.DOCUMENT in types
            sizeLimitMb = Int.MAX_VALUE
        }
        status = "…"
        val task = ChatBackupJob(this, currentAccount, backupOwner, backupGeneration, chats.toList(), options, {
            status = it
            if (!isFinished) listView?.adapter?.update(false)
        }) { success, missing, shortage ->
            val message = when {
                success && missing > 0 -> getString(R.string.Done) + " · " + LocaleController.formatString(R.string.InuChatExportSkipped, missing)
                success -> getString(R.string.Done)
                job?.canceled == true -> getString(R.string.InuArchiveCanceled)
                restore -> getString(R.string.InuArchiveRestoreFailed)
                else -> getString(R.string.InuChatExportFailed)
            }
            job = null
            if (shortage != null && !isFinished) warnSpace(shortage)
            else Toast.makeText(ApplicationLoader.applicationContext, message, Toast.LENGTH_LONG).show()
            if (!isFinished) refresh()
        }
        job = task
        listView?.adapter?.update(true)
        return task
    }

    private fun pickFile(restore: Boolean) {
        val intent = Intent(if (restore) Intent.ACTION_OPEN_DOCUMENT else Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (restore) "*/*" else "application/octet-stream"
            if (!restore) putExtra(Intent.EXTRA_TITLE, "entiny-chats-${System.currentTimeMillis()}.egchats")
        }
        runCatching { startActivityForResult(intent, if (restore) REQUEST_RESTORE else REQUEST_BACKUP) }
            .onFailure {
                clearPendingBackup()
                job = null
                refresh()
                BulletinFactory.of(this).createErrorBulletin(getString(R.string.ErrorOccurred)).show()
            }
    }

    private fun checkBeforePicker() {
        val task = createJob(false)
        task.preflight(backupPassword?.isNotEmpty() == true) { error ->
            if (isFinished || task !== job) return@preflight
            val complete: () -> Unit = {
                if (error == null && !task.canceled && ownerId == userConfig.clientUserId &&
                    InuHooks.isCurrentSlot(currentAccount, backupGeneration)) {
                    pickFile(false)
                } else {
                    clearPendingBackup()
                    job = null
                    refresh()
                    if (error is ChatBackupSpace.Shortage) warnSpace(error)
                    else if (!task.canceled) Toast.makeText(ApplicationLoader.applicationContext,
                        R.string.InuChatExportFailed, Toast.LENGTH_LONG).show()
                }
            }
            if (foreground) complete() else pendingCheck = complete
        }
    }

    override fun onFragmentDestroy() {
        pendingCheck = null
        clearPendingBackup()
        job?.cancel()
        super.onFragmentDestroy()
    }

    private companion object {
        const val REQUEST_BACKUP = 4930
        const val REQUEST_RESTORE = 4931
    }

    private var inspecting = false

    private fun inspectBackup(uri: Uri) {
        val owner = backupOwner
        val generation = backupGeneration
        clearPendingBackup()
        inspecting = true
        listView?.adapter?.update(true)
        thread(name = "ChatBackupHeader") {
            val encrypted = runCatching {
                val resolver = ApplicationLoader.applicationContext.contentResolver
                checkNotNull(resolver.openInputStream(uri)).use { ChatBackupFile.needsPassword(it, owner) }
            }.getOrNull()
            AndroidUtilities.runOnUIThread {
                if (isFinished) return@runOnUIThread
                val complete: () -> Unit = {
                    inspecting = false
                    refresh()
                    if (owner == userConfig.clientUserId && InuHooks.isCurrentSlot(currentAccount, generation)) {
                        when {
                            encrypted == null -> BulletinFactory.of(this).createErrorBulletin(getString(R.string.InuArchiveRestoreFailed)).show()
                            encrypted && !ChatBackupCipher.supported -> BulletinFactory.of(this).createErrorBulletin(getString(R.string.InuArchiveBackupInfo)).show()
                            else -> chooseBackup(uri, encrypted)
                        }
                    }
                }
                if (foreground) complete() else pendingCheck = complete
            }
        }
    }

    private fun chooseBackup(source: Uri? = null, encrypted: Boolean = false) {
        val restore = source != null
        val activity = parentActivity ?: return
        if (job != null || ownerId != userConfig.clientUserId || !InuHooks.requireSlotReady(currentAccount)) return
        val owner = userConfig.clientUserId
        val generation = InuHooks.slotGeneration(currentAccount)
        val title = LocaleController.getString(if (restore) R.string.InuArchiveRestore else R.string.InuArchiveBackup)
        val color = Theme.getColor(Theme.key_dialogTextBlack)
        val supported = ChatBackupCipher.supported
        val encrypt = CheckBox(activity).apply {
            text = LocaleController.getString(R.string.InuArchiveEncrypt)
            setTextColor(color)
            isChecked = supported
            isSaveEnabled = false
        }
        fun field(label: Int) = EditText(activity).apply {
            hint = LocaleController.getString(label)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
            isSaveEnabled = false
            if (android.os.Build.VERSION.SDK_INT >= 26) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setTextColor(color)
            setHintTextColor(Theme.getColor(Theme.key_dialogTextHint))
            background = Theme.createEditTextDrawable(activity, true)
        }
        val password = field(R.string.InuArchivePassword)
        val repeat = field(R.string.InuArchiveRepeat)
        val fields = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = AndroidUtilities.dp(24f)
            setPadding(pad, 0, pad, 0)
            if (supported && (!restore || encrypted)) {
                if (!restore) addView(encrypt)
                addView(password)
                if (!restore) addView(repeat)
            }
        }
        fun valid() = if (restore) !encrypted || password.text.isNotEmpty()
            else !encrypt.isChecked || (password.text.isNotBlank() && TextUtils.equals(password.text, repeat.text))
        val dialog = AlertDialog.Builder(activity)
            .setTitle(title)
            .setMessage(if (restore) getString(R.string.InuChatImportInfo)
                else getString(R.string.InuArchiveBackupInfo) +
                    if (supported) "" else "\n\n" + getString(R.string.InuArchiveLegacyDevice))
            .apply { if (!restore || encrypted) setView(fields) }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .setPositiveButton(title) { _, _ ->
                if (!valid()) return@setPositiveButton
                clearPendingBackup()
                backupOwner = owner
                backupGeneration = generation
                val secret = if (supported && (if (restore) encrypted else encrypt.isChecked)) {
                    CharArray(password.length()).also { password.text.getChars(0, password.length(), it, 0) }
                } else CharArray(0)
                if (source != null) {
                    createJob(true).start(source, secret, true)
                    backupOwner = 0L
                } else {
                    backupPassword = secret
                    checkBeforePicker()
                }
            }.create()
        showDialog(dialog, android.content.DialogInterface.OnDismissListener {
            password.text.clear()
            repeat.text.clear()
        })
        if ((!restore || encrypted) && supported) {
            val button = dialog.getButton(Dialog.BUTTON_POSITIVE) ?: return
            fun update() {
                button.isEnabled = valid()
                button.alpha = if (button.isEnabled) 1f else 0.5f
            }
            val watcher = object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) = update()
            }
            password.addTextChangedListener(watcher)
            repeat.addTextChangedListener(watcher)
            encrypt.setOnCheckedChangeListener { _, checked ->
                password.visibility = if (checked) View.VISIBLE else View.GONE
                repeat.visibility = password.visibility
                update()
            }
            update()
        }
    }

    private var backupPassword: CharArray? = null

    private fun clearPendingBackup() {
        backupPassword?.fill('\u0000')
        backupPassword = null
        backupOwner = 0L
    }

    override fun onActivityResultFragment(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQUEST_BACKUP && requestCode != REQUEST_RESTORE) {
            super.onActivityResultFragment(requestCode, resultCode, data)
            return
        }
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null || uri.scheme != "content" || backupOwner == 0L) {
            clearPendingBackup()
            job = null
            refresh()
            return
        }
        if (requestCode == REQUEST_RESTORE) {
            inspectBackup(uri)
            return
        }
        val password = backupPassword ?: return
        val task = job ?: run {
            clearPendingBackup()
            return
        }
        backupPassword = null
        status = "…"
        listView?.adapter?.update(true)
        task.start(uri, password, false)
        backupOwner = 0L
    }

}
