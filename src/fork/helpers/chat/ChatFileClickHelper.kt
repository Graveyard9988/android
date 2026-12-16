package desu.inugram.helpers.chat

import desu.inugram.helpers.cloud.SettingsBackupHelper
import desu.inugram.helpers.font.FontImportHelper
import desu.inugram.helpers.icons.IconPackHelper
import desu.inugram.ui.settings.PillFiles
// #if PLUGINS
import desu.inugram.helpers.plugins.PluginImportHelper
import desu.inugram.helpers.plugins.PluginManager
import desu.inugram.ui.settings.PluginsActivity
// #else
import desu.inugram.ui.settings.InuSettingsActivity
// #endif
import java.io.File
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ChatActivity
import org.telegram.ui.LaunchActivity

internal object ChatFileClickHelper {
    fun maybeHandleFileClick(fragment: BaseFragment, message: MessageObject): Boolean {
        if (desu.inugram.helpers.media.VideoFileHelper.play(fragment, message)) return true
        val name = message.documentName ?: return false
        val fontAlbum = (fragment as? ChatActivity)?.getValidGroupedMessage(message)?.messages
            ?.filter { it.documentName?.let(FontImportHelper::isFontFileName) == true }
            ?.takeIf { it.size > 1 }
            .orEmpty()
        val resolve = { getMessageFile(fragment.currentAccount, message) }
        if (maybeHandleFile(fragment, name, message.mimeType, fontAlbum, resolve)) return true
        if (!isRecognizedFileName(name)) return false

        // entiny: trigger download manually so stock does not route un-cached file to system open-with chooser
        val doc = message.getDocument() ?: return false
        FileLoader.getInstance(fragment.currentAccount).loadFile(doc, message, FileLoader.PRIORITY_NORMAL, 1)
        pollFileDownload(fragment, message, name)
        return true
    }

    fun getMessageFile(account: Int, message: MessageObject): File? =
        message.messageOwner?.attachPath?.takeIf { it.isNotEmpty() }?.let { File(it) }?.takeIf { it.exists() }
            ?: FileLoader.getInstance(account).getPathToMessage(message.messageOwner)?.takeIf { it.exists() }

    fun maybeHandleRichDocumentClick(document: TLRPC.Document, file: File): Boolean {
        val fragment = LaunchActivity.getSafeLastFragment() ?: return false
        return maybeHandleFile(fragment, FileLoader.getDocumentFileName(document), document.mime_type) { file }
    }

    private fun isRecognizedFileName(name: String): Boolean =
        name.endsWith(SettingsBackupHelper.FILENAME_SUFFIX) ||
            PillFiles.handles(name) ||
            name.endsWith(".inu.js", ignoreCase = true) ||
            FontImportHelper.isFontFileName(name)

    private fun maybeHandleFile(
        fragment: BaseFragment,
        name: String,
        mimeType: String?,
        fontAlbum: List<MessageObject> = emptyList(),
        resolveFile: () -> File?,
    ): Boolean {
        val isSettings = name.endsWith(SettingsBackupHelper.FILENAME_SUFFIX)
        val isPill = PillFiles.handles(name)
        val isPlugin = !isSettings && name.endsWith(".inu.js", ignoreCase = true)
        val isFont = !isSettings && !isPlugin && FontImportHelper.isFontFileName(name)
        val isIconPack = !isSettings && !isPlugin && !isFont && IconPackHelper.isIconPackFileName(name)
        if (!isSettings && !isPlugin && !isFont && !isIconPack && !isPill) return false
        val file = resolveFile()?.takeIf { it.exists() } ?: return false
        when {
            isSettings -> SettingsBackupHelper.startImportFromFile(fragment, file)
            isPill -> PillFiles.read(fragment, file)
            isIconPack -> IconPackHelper.startImportFromFile(fragment, file)
            // #if PLUGINS
            isPlugin && PluginManager.isEngineEnabled() -> PluginImportHelper.startImportFromFile(fragment, file)
            isPlugin -> showPluginsUnavailableDialog(
                fragment,
                R.string.InuPluginsEngineDisabled,
                R.string.InuPluginsOpenSettings,
            ) { PluginsActivity().withHighlight(PluginsActivity.ENGINE_TOGGLE) }
            // #else
            isPlugin -> showPluginsUnavailableDialog(
                fragment,
                R.string.InuPluginsPluginlessBuild,
                R.string.InuPluginsOpenSettings,
            ) { InuSettingsActivity() }
            // #endif
            else -> FontImportHelper.startImportFromFile(fragment, file, name, mimeType, fontAlbum)
        }
        return true
    }

    private fun pollFileDownload(
        fragment: BaseFragment,
        message: MessageObject,
        name: String,
        attempts: Int = 0,
    ) {
        if (attempts > 60) return
        AndroidUtilities.runOnUIThread({
            if (fragment.parentActivity == null) return@runOnUIThread
            val file = getMessageFile(fragment.currentAccount, message)
            if (file != null) {
                maybeHandleFile(fragment, name, message.mimeType) { file }
            } else {
                pollFileDownload(fragment, message, name, attempts + 1)
            }
        }, 500)
    }

    private fun showPluginsUnavailableDialog(
        fragment: BaseFragment,
        message: Int,
        button: Int,
        createTarget: () -> BaseFragment,
    ) {
        val context = fragment.context ?: fragment.parentActivity ?: return
        fragment.showDialog(
            AlertDialog.Builder(context, fragment.resourceProvider)
                .setTitle(LocaleController.getString(R.string.InuPlugins))
                .setMessage(LocaleController.getString(message))
                .setPositiveButton(LocaleController.getString(button)) { _, _ -> fragment.presentFragment(createTarget()) }
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .create()
        )
    }
}
