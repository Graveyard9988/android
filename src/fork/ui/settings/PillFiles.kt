package desu.inugram.ui.settings

import android.content.Intent
import android.net.Uri
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.helpers.SharePicker
import desu.inugram.helpers.pillstack.custom.CustomPills
import desu.inugram.helpers.pillstack.custom.PillRequest
import desu.inugram.helpers.pillstack.custom.PillSpec
import desu.inugram.helpers.pillstack.custom.readPillText
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import java.io.File
import java.io.InputStream

internal object PillFiles {
    const val IMPORT = 4821
    const val EXPORT = 4822

    fun handles(name: String) = name.endsWith(".pill", ignoreCase = true) && InuConfig.PILL_STACK_ENABLED.value

    fun open(fragment: BaseFragment) {
        launch(fragment, Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type = "*/*" }, IMPORT)
    }

    fun save(fragment: BaseFragment, spec: PillSpec) {
        launch(fragment, Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, filename(spec))
        }, EXPORT)
    }

    private fun launch(fragment: BaseFragment, intent: Intent, code: Int) {
        try {
            fragment.startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE), code)
        } catch (_: Exception) {
            fail(fragment)
        }
    }

    fun read(fragment: BaseFragment, uri: Uri) {
        val ctx = fragment.parentActivity?.applicationContext ?: return
        read(fragment) {
            require(uri.scheme == "content")
            ctx.contentResolver.openInputStream(uri)!!
        }
    }

    fun read(fragment: BaseFragment, file: File) = read(fragment) { file.inputStream() }

    private fun read(fragment: BaseFragment, open: () -> InputStream) {
        if (!CustomPills.canAdd()) {
            BulletinFactory.of(fragment).createErrorBulletin(getString(R.string.InuPillLimit)).show()
            return
        }
        val account = fragment.currentAccount
        val generation = InuHooks.slotGeneration(account)
        Utilities.globalQueue.postRunnable {
            val spec = runCatching {
                val raw = open().use { it.readPillText(PillSpec.MAX_BYTES) }
                val obj = PillRequest.parseJson(raw.removePrefix("\uFEFF")) as Map<*, *>
                PillSpec.parse(JSONObject(obj))
            }.getOrNull()
            AndroidUtilities.runOnUIThread {
                if (!InuConfig.PILL_STACK_ENABLED.value || fragment.isFinished || fragment.parentActivity == null ||
                    account != UserConfig.selectedAccount || !InuHooks.isCurrentSlot(account, generation)) return@runOnUIThread
                if (spec == null) fail(fragment) else fragment.presentFragment(PillEditorActivity(spec, imported = true))
            }
        }
    }

    private fun filename(spec: PillSpec) = spec.name.replace(Regex("""[^\p{L}\p{N}_.-]"""), "_") + ".pill"

    fun write(fragment: BaseFragment, spec: PillSpec, uri: Uri? = null) {
        val ctx = fragment.parentActivity?.applicationContext ?: return
        Utilities.globalQueue.postRunnable {
            val result = runCatching {
                val data = spec.json(false).toString(2).toByteArray()
                require(data.size <= PillSpec.MAX_BYTES)
                if (uri != null) {
                    require(uri.scheme == "content")
                    ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(data) }
                    null
                } else {
                    val dir = File(ctx.cacheDir, "shared_pills").apply { mkdirs() }
                    File(dir, filename(spec)).also { it.writeBytes(data) }
                }
            }
            AndroidUtilities.runOnUIThread {
                if (fragment.isFinished || fragment.parentActivity == null) return@runOnUIThread
                val file = result.getOrNull()
                if (result.isFailure) fail(fragment)
                else if (file != null) SharePicker.showShareSheet(fragment, file, "application/octet-stream")
                else BulletinFactory.of(fragment).createSuccessBulletin(getString(R.string.Done)).show()
            }
        }
    }

    private fun fail(fragment: BaseFragment) {
        BulletinFactory.of(fragment).createErrorBulletin(getString(R.string.InuPillFileError)).show()
    }
}
