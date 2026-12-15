package desu.inugram.ui.settings

import android.view.View
import androidx.core.content.edit
import desu.inugram.InuConfig
import desu.inugram.helpers.UrlCleanerHelper
import desu.inugram.helpers.chat.DoubleTapAction
import desu.inugram.helpers.chat.DoubleTapActionHelper
import desu.inugram.helpers.chat.DoubleTapContext
import desu.inugram.helpers.chat.SideButtonAction
import desu.inugram.helpers.dialogs.RecentChatsHelper
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.TextDetailSettingsCell
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.HintsController
import org.telegram.ui.Components.ItemOptions

internal object SchemasActions {
    private val MENTION_SEPARATORS = listOf(", ", ". ", ": ", "")
    private val DOWNLOAD_DIRECTORIES = listOf("entinyGram", "Telegram")
    private val DOWNLOADS_BUTTON_LABELS = listOf(
        R.string.InuMonetThemeAuto,
        R.string.InuAlwaysShowDownloadsInfo,
        R.string.InuHideDownloadsButtonInfo,
    )

    private val HINT_INTS_99 = arrayOf(
        "channelsuggesthint2", "hidecallshint", "savedsearchhint", "savedhint",
        "voicepausehint", "aihintshown", "voiceoncehint", "viewoncehint",
        "multistorieshint", "taptostoryhighlighthint", "searchpostsnew", "storydualhint",
        "storysvddualhint", "storyhint2", "proximityhint", "transcribeButtonPressed",
        "taptostorysoundhint",
    )

    private val HINT_BOOLS_TRUE = arrayOf(
        "monetizationadshint", "groupEmojiPackHintShown", "seekSpeedHintShowed", "storyprvhint",
        "gifhint", "archivehint_l", "reminderhint", "bganimationhint",
        "themehint", "filterhint", "bizbothint", "privacyAlertShowed",
    )

    private val HINT_BOOLS_FALSE = arrayOf("archivehint", "storyhint", "trimvoicehint")

    fun clearHints(page: SchemaPageActivity) {
        SharedConfig.dayNightWallpaperSwitchHint = 99
        SharedConfig.increaseTextSelectionHintShowed()
        SharedConfig.increaseDayNightWallpaperSiwtchHint()
        SharedConfig.increaseScheduledOrNoSoundHintShowed()
        SharedConfig.increaseScheduledHintShowed()
        SharedConfig.incrementCallEncryptionHintDisplayed(99)
        SharedConfig.forwardingOptionsHintHintShowed()
        SharedConfig.setStickersReorderingHintUsed(true)
        SharedConfig.removeTextSelectionHint()
        SharedConfig.replyingOptionsHintHintShowed()
        SharedConfig.removeScheduledOrNoSoundHint()
        SharedConfig.removeScheduledHint()
        SharedConfig.removeLockRecordAudioVideoHint()
        SharedConfig.setStoriesReactionsLongPressHintUsed(true)
        SharedConfig.setStoriesIntroShown(true)
        SharedConfig.updateMessageSeenHintCount(0)
        SharedConfig.updateEmojiInteractionsHintCount(0)
        SharedConfig.updateDayNightThemeSwitchHintCount(0)
        SharedConfig.updateStealthModeSendMessageConfirm(0)
        MessagesController.getGlobalMainSettings().edit {
            for (key in HINT_INTS_99) putInt(key, 99)
            putInt("showchattagsinfo", 0)
            putInt("speedhint", -15)
            for (key in HINT_BOOLS_TRUE) putBoolean(key, true)
            for (key in HINT_BOOLS_FALSE) putBoolean(key, false)
        }
        HintsController.Hint.ChannelGiftHint.doNotShowAgain()
        HintsController.Hint.AccountSwitchHint.doNotShowAgain()
        HintsController.Hint.RoundHintChannel2.doNotShowAgain()
        HintsController.Hint.ChannelSuggestHint.doNotShowAgain()
        HintsController.Hint.GroupEmojiPackHintShown.doNotShowAgain()
        HintsController.Hint.RoundHint2.doNotShowAgain()
        InuConfig.VOICE_HINT_SHOWN.value = true
        BulletinFactory.of(page)
            .createSimpleBulletin(R.raw.chats_infotip, LocaleController.getString(R.string.InuClearHintsDone))
            .show()
    }

    fun mentionSeparatorLabel(value: String): String = when (value) {
        ", " -> LocaleController.getString(R.string.InuMentionSepComma)
        ". " -> LocaleController.getString(R.string.InuMentionSepPeriod)
        ": " -> LocaleController.getString(R.string.InuMentionSepColon)
        "" -> LocaleController.getString(R.string.InuMentionSepSpace)
        else -> value.trim()
    }

    fun showMentionSeparatorSelector(page: SchemaPageActivity, view: View) {
        val labels = listOf(
            R.string.InuMentionSepComma,
            R.string.InuMentionSepPeriod,
            R.string.InuMentionSepColon,
            R.string.InuMentionSepSpace,
            R.string.InuMentionSepCustom,
        ).map(LocaleController::getString)
        val selected = MENTION_SEPARATORS.indexOf(InuConfig.MENTION_SEPARATOR.value).let { if (it < 0) 4 else it }
        RadioItemOptions.show(page, view, labels, selected) { which ->
            if (which == 4) {
                showInputDialog(
                    page,
                    LocaleController.getString(R.string.InuMentionSeparator),
                    LocaleController.getString(R.string.InuMentionSepCustomHint),
                    InuConfig.MENTION_SEPARATOR.value.ifEmpty { null },
                ) { text ->
                    InuConfig.MENTION_SEPARATOR.value = if (text.isEmpty() || text == " ") "" else text
                    page.refresh()
                    true
                }
            } else {
                InuConfig.MENTION_SEPARATOR.value = MENTION_SEPARATORS[which]
                page.refresh()
            }
        }
    }

    fun showSideButtonActionSelector(page: SchemaPageActivity, view: View) {
        val actions = SideButtonAction.entries.filter {
            it != SideButtonAction.FORWARD_PRO || InuConfig.FORWARD_PRO_ENABLED.value
        }
        RadioItemOptions.show(
            page, view,
            actions.map { it.label() },
            actions.indexOfFirst { it.value == InuConfig.SIDE_BUTTON_ACTION.value }.coerceAtLeast(0),
        ) { which ->
            InuConfig.SIDE_BUTTON_ACTION.value = actions.getOrNull(which)?.value ?: return@show
            page.refresh()
        }
    }

    fun downloadsButtonMode(): Int = when {
        InuConfig.HIDE_DOWNLOADS_BUTTON.value -> 2
        InuConfig.ALWAYS_SHOW_DOWNLOADS.value -> 1
        else -> 0
    }

    fun downloadsButtonLabel(): String = LocaleController.getString(DOWNLOADS_BUTTON_LABELS[downloadsButtonMode()])

    fun showDownloadsButtonSelector(page: SchemaPageActivity, view: View) {
        RadioItemOptions.show(
            page, view,
            DOWNLOADS_BUTTON_LABELS.map(LocaleController::getString),
            downloadsButtonMode(),
        ) { which ->
            InuConfig.ALWAYS_SHOW_DOWNLOADS.value = which == 1
            InuConfig.HIDE_DOWNLOADS_BUTTON.value = which == 2
            page.refresh()
        }
    }

    fun showDownloadDirectorySelector(page: SchemaPageActivity, view: View) {
        RadioItemOptions.show(
            page, view, DOWNLOAD_DIRECTORIES,
            DOWNLOAD_DIRECTORIES.indexOf(InuConfig.DOWNLOAD_DIRECTORY.value),
        ) { which ->
            InuConfig.DOWNLOAD_DIRECTORY.value = DOWNLOAD_DIRECTORIES[which]
            org.telegram.messenger.ImageLoader.getInstance().checkMediaPaths()
            BulletinFactory.of(page)
                .createSimpleBulletin(R.raw.chats_infotip, LocaleController.getString(R.string.InuDownloadDirectoryApplied))
                .show()
        }
    }

    fun confirmClearRecentChats(page: SchemaPageActivity) {
        val ctx = page.parentActivity ?: return
        AlertDialog.Builder(ctx, page.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuClearRecentChats))
            .setMessage(LocaleController.getString(R.string.InuClearRecentChatsAlert))
            .setPositiveButton(LocaleController.getString(R.string.ClearButton).uppercase()) { _, _ ->
                RecentChatsHelper.clearRecentDialogs(page.currentAccount)
                page.refresh()
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .makeRed(AlertDialog.BUTTON_POSITIVE)
            .show()
    }

    fun showDoubleTapSelector(page: SchemaPageActivity, anchor: View, context: DoubleTapContext) {
        val actions = DoubleTapAction.available(context)
        val config = when (context) {
            DoubleTapContext.INCOMING -> InuConfig.DOUBLE_TAP_ACTION_INCOMING
            DoubleTapContext.OUTGOING -> InuConfig.DOUBLE_TAP_ACTION_OUTGOING
            DoubleTapContext.CHANNEL -> InuConfig.DOUBLE_TAP_ACTION_CHANNEL
        }
        val inheritable = context == DoubleTapContext.CHANNEL
        val offset = if (inheritable) 1 else 0
        val labels = ArrayList<CharSequence>(actions.size + offset)
        if (inheritable) labels.add(LocaleController.getString(R.string.InuSameAsIncoming))
        actions.mapTo(labels) { it.label() }
        val selected = if (inheritable && config.value == DoubleTapActionHelper.INHERIT_INCOMING) {
            0
        } else {
            actions.indexOfFirst { it.value == config.value }.coerceAtLeast(0) + offset
        }
        RadioItemOptions.show(page, anchor, labels, selected) { which ->
            config.value = if (inheritable && which == 0) {
                DoubleTapActionHelper.INHERIT_INCOMING
            } else {
                actions.getOrNull(which - offset)?.value ?: return@show
            }
        }
    }

    fun channelActionLabel(): CharSequence {
        val value = InuConfig.DOUBLE_TAP_ACTION_CHANNEL.value
        if (value == DoubleTapActionHelper.INHERIT_INCOMING) return LocaleController.getString(R.string.InuSameAsIncoming)
        return DoubleTapAction.fromValue(value, DoubleTapContext.CHANNEL).label()
    }

    fun trackingSourceRow(page: SchemaPageActivity, key: Int): TextDetailSettingsCell {
        val cell = page.remember(key) {
            TextDetailSettingsCell(page.context!!).also { c ->
                c.setBackground(
                    Theme.createSelectorWithBackgroundDrawable(
                        Theme.getColor(Theme.key_windowBackgroundWhite),
                        Theme.getColor(Theme.key_listSelector),
                    )
                )
                c.setOnClickListener { showStripTrackingParamsOptions(page, it) }
                c.setOnLongClickListener { showStripTrackingParamsOptions(page, it); true }
                if (UrlCleanerHelper.lastUpdated == null) {
                    Utilities.globalQueue.postRunnable {
                        UrlCleanerHelper.preload()
                        if (UrlCleanerHelper.lastUpdated != null) AndroidUtilities.runOnUIThread { page.refresh() }
                    }
                }
            }
        }
        cell.setTextAndValue(
            LocaleController.getString(R.string.InuStripTrackingParamsSourceRow),
            LocaleController.formatString(R.string.InuStripTrackingParamsSource, UrlCleanerHelper.lastUpdated ?: "?"),
            false,
        )
        return cell
    }

    private fun showStripTrackingParamsOptions(page: SchemaPageActivity, anchor: View) {
        val scrim = (anchor.parent as? View) ?: anchor
        val opts = ItemOptions.makeOptions(page, scrim)
            .setLongPressSelectionEnabled(false)
            .add(R.drawable.msg_download, LocaleController.getString(R.string.InuStripTrackingParamsUpdate)) {
                fetchLatestStripTrackingParams(page)
            }
        if (UrlCleanerHelper.isUsingOverride) {
            opts.add(R.drawable.msg_delete, LocaleController.getString(R.string.InuStripTrackingParamsRevert)) {
                UrlCleanerHelper.resetToBundled()
                Utilities.globalQueue.postRunnable {
                    UrlCleanerHelper.preload()
                    AndroidUtilities.runOnUIThread { page.refresh() }
                }
            }
        }
        opts.show()
    }

    private fun fetchLatestStripTrackingParams(page: SchemaPageActivity) {
        Utilities.globalQueue.postRunnable {
            val result = runCatching { UrlCleanerHelper.fetchLatest() }
            UrlCleanerHelper.preload()
            AndroidUtilities.runOnUIThread {
                page.refresh()
                val bulletin = BulletinFactory.of(page)
                result.fold(
                    onSuccess = { updated ->
                        val msg = if (updated) R.string.InuStripTrackingParamsUpdated else R.string.InuStripTrackingParamsAlreadyLatest
                        bulletin.createSimpleBulletin(R.raw.contact_check, LocaleController.getString(msg)).show()
                    },
                    onFailure = { err ->
                        bulletin.createSimpleBulletin(
                            R.raw.error,
                            LocaleController.getString(R.string.InuStripTrackingParamsUpdateFailed),
                            err.message ?: "",
                        ).show()
                    },
                )
            }
        }
    }

    fun performanceClassLabel(value: Int): String = when (value) {
        SharedConfig.PERFORMANCE_CLASS_HIGH -> LocaleController.getString(R.string.InuPerformanceClassHigh)
        SharedConfig.PERFORMANCE_CLASS_AVERAGE -> LocaleController.getString(R.string.InuPerformanceClassAverage)
        else -> LocaleController.getString(R.string.InuPerformanceClassLow)
    }

    fun textClassifierModeLabel(value: Int): String = when (value) {
        InuConfig.TextClassifierModeItem.NATIVE -> LocaleController.getString(R.string.InuTextClassifierModeNative)
        InuConfig.TextClassifierModeItem.OFF -> LocaleController.getString(R.string.InuTextClassifierModeOff)
        else -> LocaleController.getString(R.string.InuTextClassifierModeImproved)
    }

    fun showPerformanceClassSelector(page: SchemaPageActivity) {
        val context = page.context ?: return
        val measuredClass = SharedConfig.measureDevicePerformanceClass()
        val values = intArrayOf(
            SharedConfig.PERFORMANCE_CLASS_HIGH,
            SharedConfig.PERFORMANCE_CLASS_AVERAGE,
            SharedConfig.PERFORMANCE_CLASS_LOW,
        )
        page.showDialog(
            RadioDialogBuilder(context, page.resourceProvider)
                .setTitle(LocaleController.getString(R.string.InuPerformanceClass))
                .setSubtitle(LocaleController.getString(R.string.InuPerformanceClassInfo))
                .setItems(
                    values.map {
                        RadioDialogBuilder.Item(
                            performanceClassLabel(it),
                            if (it == measuredClass) LocaleController.getString(R.string.InuPerformanceClassMeasured) else null,
                        )
                    },
                    values.indexOf(SharedConfig.getDevicePerformanceClass()),
                ) { _, which ->
                    val newClass = values[which]
                    SharedConfig.overrideDevicePerformanceClass(if (newClass == measuredClass) -1 else newClass)
                    page.refresh()
                }.create()
        )
    }

    fun showTextClassifierModeSelector(page: SchemaPageActivity) {
        val context = page.context ?: return
        val values = intArrayOf(
            InuConfig.TextClassifierModeItem.NATIVE,
            InuConfig.TextClassifierModeItem.IMPROVED,
            InuConfig.TextClassifierModeItem.OFF,
        )
        val items = listOf(
            RadioDialogBuilder.Item(LocaleController.getString(R.string.InuTextClassifierModeNative)),
            RadioDialogBuilder.Item(
                LocaleController.getString(R.string.InuTextClassifierModeImproved),
                LocaleController.getString(R.string.InuTextClassifierModeImprovedInfo),
            ),
            RadioDialogBuilder.Item(
                LocaleController.getString(R.string.InuTextClassifierModeOff),
                LocaleController.getString(R.string.InuTextClassifierModeOffInfo),
            ),
        )
        page.showDialog(
            RadioDialogBuilder(context, page.resourceProvider)
                .setTitle(LocaleController.getString(R.string.InuTextClassifierMode))
                .setSubtitle(LocaleController.getString(R.string.InuTextClassifierModeInfo))
                .setItems(items, values.indexOf(InuConfig.TEXT_CLASSIFIER_MODE.value).coerceAtLeast(0)) { _, which ->
                    val newValue = values[which]
                    if (InuConfig.TEXT_CLASSIFIER_MODE.value == newValue) return@setItems
                    InuConfig.TEXT_CLASSIFIER_MODE.value = newValue
                    page.refresh()
                    page.showRestart()
                }.create()
        )
    }
}
