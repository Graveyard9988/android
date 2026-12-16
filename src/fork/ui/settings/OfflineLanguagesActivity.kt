package desu.inugram.ui.settings

import android.view.View
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import desu.inugram.helpers.translate.engine.OfflineProvider
import desu.inugram.helpers.translate.engine.TranslationQueue
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.TranslateAlert2
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class OfflineLanguagesActivity : SettingsPageActivity() {
    private val languages by lazy {
        TranslateLanguage.getAllLanguages().filterNot { it == TranslateLanguage.ENGLISH }.sortedBy(::label)
    }
    private val pending = mutableSetOf<String>()
    private var installed: Set<String>? = null
    private var generation = 0

    override fun getTitle() = getString(R.string.InuTranslateOffline)

    private fun label(code: String) = TranslateAlert2.languageName(code) ?: code.uppercase()

    override fun onResume() {
        super.onResume()
        if (OfflineProvider.isConfigured()) reload()
    }

    private fun reload() {
        val token = ++generation
        RemoteModelManager.getInstance().getDownloadedModels(TranslateRemoteModel::class.java).addOnCompleteListener { task ->
            if (token != generation || parentActivity == null) return@addOnCompleteListener
            if (task.isSuccessful) installed = task.result.map { it.language }.toSet()
            else fail(task.exception)
            listView?.adapter?.update(true)
        }
    }

    private fun fail(error: Exception?) {
        BulletinFactory.of(this).createErrorBulletin(error?.localizedMessage ?: getString(R.string.UnknownError)).show()
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        if (!OfflineProvider.isConfigured()) {
            items.add(UItem.asShadow(getString(R.string.InuTranslateOfflineMissing)))
            return
        }
        items.add(UItem.asShadow(getString(R.string.InuTranslateOfflineInfo)))
        val ready = installed ?: run {
            items.add(UItem.asButton(-1, getString(R.string.Retry)))
            return
        }
        languages.forEachIndexed { index, code ->
            val action = when (code) {
                in pending -> R.string.Loading
                in ready -> R.string.Delete
                else -> R.string.BotDownloadFileDownload
            }
            items.add(UItem.asButton(index + 1, label(code), getString(action)))
        }
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id == -1) return reload()
        val code = languages.getOrNull(item.id - 1) ?: return
        if (code in pending) return
        val remove = installed?.contains(code) ?: return
        val action = if (remove) R.string.Delete else R.string.BotDownloadFileDownload
        showDialog(AlertDialog.Builder(view.context, resourceProvider)
            .setTitle(label(code))
            .setMessage(getString(if (remove) R.string.InuTranslateOffline else R.string.InuTranslateOfflineInfo))
            .setNegativeButton(getString(R.string.Cancel), null)
            .setPositiveButton(getString(action)) { _, _ ->
                if (!pending.add(code)) return@setPositiveButton
                listView.adapter.update(true)
                val manager = RemoteModelManager.getInstance()
                val model = TranslateRemoteModel.Builder(code).build()
                val task = if (remove) manager.deleteDownloadedModel(model)
                    else manager.download(model, DownloadConditions.Builder().requireWifi().build())
                task.addOnCompleteListener {
                    pending.remove(code)
                    TranslationQueue.clearCache()
                    if (parentActivity == null) return@addOnCompleteListener
                    if (!it.isSuccessful) fail(it.exception)
                    reload()
                }
            }.create())
    }
}
