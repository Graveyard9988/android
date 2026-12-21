package desu.inugram.ui.settings

import android.content.Context
import android.view.View
import desu.inugram.helpers.update.ReleaseNotes
import desu.inugram.ui.ChangelogView
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.ActionBarMenuSubItem
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class WhatsNewActivity : SettingsPageActivity() {
    private var loaded = false
    private var failed = false
    private var releases: List<Pair<String, ChangelogView>> = emptyList()
    private var showTranslation = false
    private var translateItem: ActionBarMenuSubItem? = null

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuWhatsNew)

    override fun createView(context: Context): View {
        loaded = false
        failed = false
        releases = emptyList()
        ReleaseNotes.load { list ->
            loaded = true
            failed = list.isNullOrEmpty()
            releases = list.orEmpty().map { release ->
                release.date to ChangelogView(context, currentAccount, release.lines, release.lang, ::onTranslationFailed)
                    .also { it.showTranslation = showTranslation }
            }
            listView?.adapter?.update(true)
        }
        return super.createView(context).also {
            if (ChangelogView.canTranslate(ReleaseNotes.currentLang())) addTranslateMenu()
        }
    }

    private fun addTranslateMenu() {
        val otherItem = simpleActionBar.createMenu().addItem(0, R.drawable.ic_ab_other)
        otherItem.contentDescription = LocaleController.getString(R.string.AccDescrMoreOptions)
        translateItem = otherItem.addSubItem(MENU_TRANSLATE, 0, null)
        setShowTranslation(showTranslation)
        simpleActionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                when (id) {
                    -1 -> finishFragment()
                    MENU_TRANSLATE -> setShowTranslation(!showTranslation)
                }
            }
        })
    }

    private fun setShowTranslation(show: Boolean) {
        showTranslation = show
        translateItem?.setTextAndIcon(
            LocaleController.getString(if (show) R.string.InuInstantViewShowOriginal else R.string.TranslateMessage),
            if (show) R.drawable.msg_reset else R.drawable.msg_translate,
        )
        releases.forEach { it.second.showTranslation = show }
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
        for ((date, view) in releases) {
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
