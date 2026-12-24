package desu.inugram.ui.settings

import android.content.Context
import android.view.View
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.ai.AiModelCatalog
import desu.inugram.helpers.ai.AiModelsHelper
import desu.inugram.helpers.ai.AiProviderStore
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class AiModelPickerActivity : SettingsPageActivity() {

    var provider: AiProviderStore.Provider? = null
    var voice: Boolean = false
    var current: String = ""

    private val modelsById = HashMap<Int, String>()
    private var models: List<String> = emptyList()
    private var onPicked: ((String) -> Unit)? = null
    private var request = 0
    private var loading = true
    private var error: String? = null
    private var query: String = ""

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuAiModelPickerTitle)

    override fun createView(context: Context): View {
        return super.createView(context).also {
            addSearch {
                query = it
                listView?.adapter?.update(false)
            }
            load()
        }
    }

    private fun load() {
        val p = provider ?: return
        val ticket = ++request
        loading = AiProviderStore.isReady(p)
        if (!loading) {
            listView?.adapter?.update(false)
            return
        }
        AiModelsHelper.fetchProviderModels(p, voice) { result ->
            if (ticket != request || provider != p || onPicked == null) return@fetchProviderModels
            loading = false
            models = result.getOrNull().orEmpty()
            error = result.exceptionOrNull()?.message
            listView?.adapter?.update(true)
        }
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        modelsById.clear()
        items.add(UItem.asButton(BUTTON_MANUAL, LocaleController.getString(R.string.InuAiModelEnterManually)))
        items.add(UItem.asShadow(null))
        if (loading) {
            items.add(UItem.asCenterShadow(LocaleController.getString(R.string.InuAiModelsLoading)))
            return
        }
        error?.let { items.add(UItem.asCenterShadow(LocaleController.formatString(R.string.InuAiTranscribeFetchModelsFailed, it))) }
        val p = provider ?: return
        val (efficient, quality) = AiModelCatalog.suggestions(p.kind, voice)
        val available = models.toSet()
        val shown = mutableSetOf<String>()
        fun section(label: Int, names: List<String>) {
            var header = false
            for (name in names) {
                if (name.isBlank() || !name.contains(query, ignoreCase = true) || !shown.add(name)) continue
                if (!header) {
                    items.add(UItem.asHeader(LocaleController.getString(label)))
                    header = true
                }
                val id = InuUtils.generateId()
                modelsById[id] = name
                items.add(UItem.asRadio(id, name).also { it.checked = name == current })
            }
        }
        fun offered(name: String) = available.isEmpty() || name in available || name == current
        section(R.string.CocoonFeature2Title, efficient.filter(::offered))
        section(R.string.Quality, quality.filter(::offered))
        section(R.string.InuAiProviderModels, listOf(current) + models)
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id == BUTTON_MANUAL) {
            showInputDialog(this, LocaleController.getString(R.string.InuAiModelEnterManually), initialText = current, selectAll = true) { text ->
                if (text.isBlank()) return@showInputDialog false
                pick(text.trim())
                true
            }
            return
        }
        modelsById[item.id]?.let { pick(it) }
    }

    private fun pick(model: String) {
        val callback = onPicked
        onPicked = null
        finishFragment()
        callback?.invoke(model)
    }

    companion object {
        private val BUTTON_MANUAL = InuUtils.generateId()

        @JvmStatic
        fun present(from: BaseFragment, provider: AiProviderStore.Provider, voice: Boolean, current: String, onPicked: (String) -> Unit) {
            val picker = AiModelPickerActivity().apply {
                this.provider = provider
                this.voice = voice
                this.current = current
                this.onPicked = onPicked
            }
            from.presentFragment(picker)
        }
    }
}
