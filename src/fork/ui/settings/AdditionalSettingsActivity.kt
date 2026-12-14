package desu.inugram.ui.settings

import android.content.Context
import android.view.Gravity
import android.view.View
import android.text.TextUtils
import android.widget.FrameLayout
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.badges.BadgeRegistry
import desu.inugram.helpers.InuUtils
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.BuildConfig
import desu.inugram.helpers.update.BuildVariantSwitch
import desu.inugram.helpers.update.UpdateHelper
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.messenger.browser.Browser
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Cells.TextCheckCell
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.IUpdateLayout
import org.telegram.ui.UpdateLayoutWrapper

class AdditionalSettingsActivity : SettingsPageActivity(), NotificationCenter.NotificationCenterDelegate {
    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuAbout)

    private var updateLayout: IUpdateLayout? = null
    private var updateWrapper: UpdateLayoutWrapper? = null
    private var checkingUpdates = false

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(UItem.asCustomShadow(InuSettingsHeader(context, showText = false)))
        items.add(UItem.asShadow(null))
        items.add(
            UItem.asButton(
                BUTTON_CHANNEL_LINK,
                R.drawable.entiny_telegram,
                LocaleController.getString(R.string.InuAboutChannel),
                "@entinyGram"
            )
        )
        items.add(
            UItem.asButton(
                BUTTON_GITHUB,
                R.drawable.entiny_github,
                LocaleController.getString(R.string.InuAboutGitHub),
                "entinyGram/android"
            )
        )
        items.add(UItem.asShadow(null))
        items.add(mkTwoLineEntry(BUTTON_DONATE, R.drawable.entiny_support, LocaleController.getString(R.string.InuDonateRow), LocaleController.getString(R.string.InuDonateRowInfo), chevron = true))
        items.add(UItem.asShadow(null))
        items.add(
            mkTwoLineCheckItem(
                TOGGLE_HIDE_DEV_BADGES,
                R.string.InuHideDevBadges,
                R.string.InuHideDevBadgesInfo,
                InuConfig.HIDE_DEV_BADGES.value,
            )
        )
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuUpdates)))
        items.add(UItem.asCheck(
            TOGGLE_AUTO_UPDATE_CHECK, LocaleController.getString(R.string.InuAutoUpdateCheck),
        ).setChecked(InuConfig.UPDATES_ENABLED.value))
        if (InuConfig.UPDATES_ENABLED.value) {
            items.add(UItem.asCheck(
                TOGGLE_UPDATES_INCLUDE_BETA, LocaleController.getString(R.string.InuUpdatesIncludeBeta),
            ).setChecked(InuConfig.UPDATES_INCLUDE_BETA.value))
        }
        items.add(UItem.asButton(BUTTON_CHECK_UPDATES, LocaleController.getString(R.string.InuUpdateCheckNow)))
        items.add(UItem.asShadow(updateInfoLabel()))
    }

    override fun createView(context: Context): View {
        val root = super.createView(context) as FrameLayout

        val wrapper = UpdateLayoutWrapper(context)
        root.addView(
            wrapper,
            LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT,
                Gravity.BOTTOM,
            ),
        )
        updateWrapper = wrapper

        val ul = ApplicationLoader.applicationLoaderInstance?.takeUpdateLayout(parentActivity, wrapper)
        updateLayout = ul
        ul?.updateAppUpdateViews(UserConfig.selectedAccount, false)
        updateListPadding()

        return root
    }

    override fun onInsets(left: Int, top: Int, right: Int, bottom: Int) {
        updateWrapper?.setPadding(0, 0, 0, bottom)
        super.onInsets(left, top, right, bottom)
    }

    override fun getListExtraBottomPadding(): Int = if (SharedConfig.isAppUpdateAvailable()) dp(44f) else 0

    private fun updateInfoLabel(): CharSequence {
        val checkedAt = InuConfig.UPDATE_LAST_CHECK_MS.value
        val status = when {
            checkingUpdates -> LocaleController.getString(R.string.Checking)
            checkedAt == 0L -> LocaleController.getString(R.string.MessageScheduledRepeatOptionNever)
            else -> LocaleController.formatDateTime(checkedAt / 1000, true)
        }
        val lastChecked = LocaleController.formatString(R.string.InuUpdateLastChecked, status)
        if (BuildConfig.INU_EXTERNAL_ENGINES || BuildConfig.INU_BUILD_TYPE == "debug") return lastChecked
        val build = LocaleController.getString(
            if (BuildConfig.INU_PLUGINLESS) R.string.InuBuildPluginless else R.string.InuBuildFull,
        )
        return TextUtils.concat(
            AndroidUtilities.replaceArrows(AndroidUtilities.replaceSingleTag(build) { confirmBuildSwitch() }, true),
            "\n",
            lastChecked,
        )
    }

    private fun checkUpdates() {
        if (checkingUpdates) return
        checkingUpdates = true
        listView?.adapter?.update(true)
        UpdateHelper.check(manual = true) { result ->
            AndroidUtilities.runOnUIThread {
                checkingUpdates = false
                listView?.adapter?.update(true)
                if (parentActivity == null) return@runOnUIThread
                when (result) {
                    is UpdateHelper.CheckResult.Updated -> UpdateHelper.revealPendingUpdate()
                    UpdateHelper.CheckResult.UpToDate -> BulletinFactory.of(this).createSimpleBulletin(
                        R.raw.chats_infotip, LocaleController.getString(R.string.InuUpdateCurrent),
                    ).show()
                    is UpdateHelper.CheckResult.Error -> BulletinFactory.of(this).createErrorBulletin(
                        LocaleController.getString(R.string.InuUpdateCheckFailed),
                    ).show()
                }
            }
        }
    }

    private fun confirmBuildSwitch() {
        val title = if (BuildConfig.INU_PLUGINLESS) R.string.InuSwitchToFull else R.string.InuSwitchToPluginless
        showDialog(AlertDialog.Builder(context ?: return)
            .setTitle(LocaleController.getString(title))
            .setPositiveButton(LocaleController.getString(R.string.OK)) { _, _ -> BuildVariantSwitch.start(this) }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .create())
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            TOGGLE_AUTO_UPDATE_CHECK -> {
                val new = InuConfig.UPDATES_ENABLED.toggle()
                item.checked = new
                (view as? TextCheckCell)?.isChecked = new
                listView?.adapter?.update(true)
            }

            TOGGLE_UPDATES_INCLUDE_BETA -> {
                val new = InuConfig.UPDATES_INCLUDE_BETA.toggle()
                item.checked = new
                (view as? TextCheckCell)?.isChecked = new
            }

            TOGGLE_HIDE_DEV_BADGES -> {
                view.updateSettingsCheck(InuConfig.HIDE_DEV_BADGES.toggle())
                BadgeRegistry.refreshCached()
            }

            BUTTON_CHECK_UPDATES -> checkUpdates()
            BUTTON_DONATE -> SupporterSheet.show(this)

            BUTTON_CHANNEL_LINK -> Browser.openUrl(context ?: return, "https://t.me/entinyGram")

            BUTTON_GITHUB -> Browser.openUrl(context ?: return, "https://github.com/entinyGram/android")

        }
    }

    override fun onFragmentCreate(): Boolean {
        val ok = super.onFragmentCreate()
        val global = NotificationCenter.getGlobalInstance()
        global.addObserver(this, NotificationCenter.appUpdateAvailable)
        global.addObserver(this, NotificationCenter.appUpdateLoading)
        for (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            val nc = NotificationCenter.getInstance(account)
            nc.addObserver(this, NotificationCenter.fileLoadProgressChanged)
            nc.addObserver(this, NotificationCenter.fileLoaded)
            nc.addObserver(this, NotificationCenter.fileLoadFailed)
        }
        return ok
    }

    override fun onFragmentDestroy() {
        val global = NotificationCenter.getGlobalInstance()
        global.removeObserver(this, NotificationCenter.appUpdateAvailable)
        global.removeObserver(this, NotificationCenter.appUpdateLoading)
        for (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            val nc = NotificationCenter.getInstance(account)
            nc.removeObserver(this, NotificationCenter.fileLoadProgressChanged)
            nc.removeObserver(this, NotificationCenter.fileLoaded)
            nc.removeObserver(this, NotificationCenter.fileLoadFailed)
        }
        super.onFragmentDestroy()
    }

    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        val ul = updateLayout ?: return
        val acct = UserConfig.selectedAccount
        when (id) {
            NotificationCenter.appUpdateAvailable -> {
                val animated = args.getOrNull(0) as? Boolean ?: true
                ul.updateAppUpdateViews(acct, animated)
                updateListPadding()
            }

            NotificationCenter.appUpdateLoading -> {
                ul.updateFileProgress(null)
                ul.updateAppUpdateViews(acct, true)
            }

            NotificationCenter.fileLoadProgressChanged -> {
                ul.updateFileProgress(args)
            }

            NotificationCenter.fileLoaded, NotificationCenter.fileLoadFailed -> {
                val name = args.getOrNull(0) as? String ?: return
                val doc = SharedConfig.pendingAppUpdate?.document ?: return
                if (name == FileLoader.getAttachFileName(doc)) {
                    ul.updateAppUpdateViews(acct, true)
                }
            }
        }
    }

    companion object {
        private val TOGGLE_AUTO_UPDATE_CHECK = InuUtils.generateId()
        private val TOGGLE_UPDATES_INCLUDE_BETA = InuUtils.generateId()
        private val TOGGLE_HIDE_DEV_BADGES = InuUtils.generateId()
        private val BUTTON_CHECK_UPDATES = InuUtils.generateId()
        private val BUTTON_DONATE = InuUtils.generateId()
        private val BUTTON_CHANNEL_LINK = InuUtils.generateId()
        private val BUTTON_GITHUB = InuUtils.generateId()

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "about",
            aliases = listOf("additional"),
            titleRes = R.string.InuAbout,
            iconRes = R.drawable.entiny_about,
            factory = ::AdditionalSettingsActivity,
            entries = listOf(
                SearchRegistry.Entry("channel", R.string.InuAboutChannel, BUTTON_CHANNEL_LINK),
                SearchRegistry.Entry("github", R.string.InuAboutGitHub, BUTTON_GITHUB),
                SearchRegistry.Entry("additional-donate", R.string.InuDonateRow, BUTTON_DONATE),
                SearchRegistry.Entry("hide-dev-badges", R.string.InuHideDevBadges, TOGGLE_HIDE_DEV_BADGES),
                SearchRegistry.Entry("check-updates", R.string.InuUpdateCheckNow, BUTTON_CHECK_UPDATES),
                SearchRegistry.Entry("auto-update-check", R.string.InuAutoUpdateCheck, TOGGLE_AUTO_UPDATE_CHECK),
                SearchRegistry.Entry("updates-include-beta", R.string.InuUpdatesIncludeBeta, TOGGLE_UPDATES_INCLUDE_BETA,
                    visible = { InuConfig.UPDATES_ENABLED.value }),
            ),
        )
    }
}
