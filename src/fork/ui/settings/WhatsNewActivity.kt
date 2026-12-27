package desu.inugram.ui.settings

import android.content.Context
import android.view.View
import desu.inugram.helpers.update.ReleaseNotes
import desu.inugram.ui.ChangelogView
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.ActionBarMenuItem
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class WhatsNewActivity : SettingsPageActivity() {
    private var loaded = false
    private var failed = false
    private var releases: List<Triple<String, String, ChangelogView>> = emptyList()
    private var showTranslation = false
    private var translateButton: ActionBarMenuItem? = null

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuWhatsNew)

    override fun createView(context: Context): View {
        loaded = false
        failed = false
        releases = emptyList()
        ReleaseNotes.load { list ->
            if (isFinished) return@load
            loaded = true
            failed = list.isNullOrEmpty()
            releases = list.orEmpty().map { release ->
                Triple(
                    release.date,
                    release.lang,
                    ChangelogView(context, currentAccount, release.lines, release.lang, ::onTranslationFailed)
                        .also { it.showTranslation = showTranslation },
                )
            }
            updateTranslateVisibility()
            listView?.adapter?.update(true)
        }
        return super.createView(context).also {
            addTranslateButton()
        }
    }

    private fun addTranslateButton() {
        translateButton = simpleActionBar.createMenu().addItem(MENU_TRANSLATE, R.drawable.msg_translate)
        updateTranslateButton()
        updateTranslateVisibility()
        simpleActionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                when (id) {
                    -1 -> finishFragment()
                    MENU_TRANSLATE -> setShowTranslation(!showTranslation)
                }
            }
        })
    }

    private fun updateTranslateVisibility() {
        val visible = if (loaded) {
            releases.any { ChangelogView.canTranslate(it.second) }
        } else {
            ChangelogView.canTranslate(ReleaseNotes.currentLang())
        }
        translateButton?.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private fun updateTranslateButton() {
        translateButton?.apply {
            setIcon(if (showTranslation) R.drawable.msg_reset else R.drawable.msg_translate)
            contentDescription = LocaleController.getString(
                if (showTranslation) R.string.InuInstantViewShowOriginal else R.string.TranslateMessage,
            )
        }
    }

    private fun setShowTranslation(show: Boolean) {
        showTranslation = show
        updateTranslateButton()
        releases.forEach { it.third.showTranslation = show }
    }

    private fun onTranslationFailed() {
        if (!showTranslation || isFinished) return
        setShowTranslation(false)
        BulletinFactory.of(this)
            .createErrorBulletin(LocaleController.getString(R.string.TranslationFailedAlert1))
            .show()
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        if (!loaded) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.Loading)))
            return
        }
        if (failed) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.ErrorOccurred)))
            return
        }
        for ((date, _, view) in releases) {
            items.add(UItem.asHeader(date))
            items.add(UItem.asCustom(view))
        }
        items.add(UItem.asShadow(null))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) = Unit

    companion object {
        private const val MENU_TRANSLATE = 1
    }
}
