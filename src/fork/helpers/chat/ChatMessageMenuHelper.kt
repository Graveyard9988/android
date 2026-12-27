package desu.inugram.helpers.chat

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ClickableSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.StickerDownloadHelper
import desu.inugram.helpers.WebAppHelper
import desu.inugram.helpers.ai.AiComposeHelper
import desu.inugram.helpers.ai.AiSummaryHelper
import desu.inugram.helpers.archive.ArchiveChatHistory
import desu.inugram.helpers.archive.ArchiveFiles
import desu.inugram.helpers.archive.DeletedMessagesHelper
import desu.inugram.helpers.archive.EditHistoryHelper
import desu.inugram.helpers.chat.ChatMessageMenuLayout.applyMessageMenuOrder
import desu.inugram.helpers.media.MediaShareHelper
import desu.inugram.helpers.menu.MessageMenuConfig
// #if PLUGINS
import desu.inugram.helpers.plugins.ui.ActionKey
import desu.inugram.helpers.plugins.ui.ActionRow
import desu.inugram.helpers.plugins.ui.ActionSurface
import desu.inugram.helpers.plugins.ui.MessageActionSource
import desu.inugram.helpers.plugins.ui.PluginActions
import desu.inugram.helpers.plugins.ui.PluginChatHistory
import desu.inugram.helpers.plugins.ui.PluginIcons
import desu.inugram.helpers.plugins.ui.RegisteredActionRow
// #endif
import desu.inugram.helpers.restrictions.RestrictedFeaturesHelper
import desu.inugram.helpers.security.GhostHelper
import desu.inugram.helpers.security.SelfDestructHelper
import desu.inugram.helpers.translate.TranslateHelper
import desu.inugram.helpers.translate.TranslationMenu
import java.io.File
import java.util.EnumSet
import kotlin.math.roundToInt
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.BuildVars
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.FileLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.TranslateController
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.messenger.Utilities
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.ActionBarMenuSubItem
import org.telegram.ui.ActionBar.ActionBarPopupWindow
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.BasePermissionsActivity
import org.telegram.ui.Cells.ChatMessageCell
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.AlertsCreator
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.UndoView
import org.telegram.ui.DialogsActivity

internal object ChatMessageMenuHelper {
    fun finalizeMessageMenu(
        items: ArrayList<CharSequence>,
        options: ArrayList<Int>,
        icons: ArrayList<Int>,
        activity: ChatActivity,
        selectedObject: MessageObject,
        selectedObjectGroup: MessageObject.GroupedMessages?,
        dialogId: Long,
        noforwards: Boolean,
        allowSendActions: Boolean,
    ) {
        val enabledItems = EnumSet.noneOf(MessageMenuConfig.Item::class.java)
        for (entry in InuConfig.MESSAGE_MENU_ITEMS.value) {
            if (entry.enabled) enabledItems.add(entry.item)
        }
        fun addOption(titleRes: Int, option: Int, iconRes: Int) {
            items.add(LocaleController.getString(titleRes))
            options.add(option)
            icons.add(iconRes)
        }

        if (CurrencyLens.hasPrices(selectedObject)) {
            addOption(R.string.InuCurrencyLensPrices, ChatHelper.OPTION_CONVERT_PRICES, R.drawable.msg_info)
        }
        val disableDeletedReply = DeletedMessagesHelper.isReplyDisabled(selectedObject)
        if (disableDeletedReply) {
            val idx = options.indexOf(ChatActivity.OPTION_REPLY)
            if (idx >= 0) {
                items.removeAt(idx)
                options.removeAt(idx)
                icons.removeAt(idx)
            }
        }
        if (!isReplyInDisabled(activity, selectedObject) && (allowSendActions && !noforwards && activity.currentChat != null && !ChatObject.isChannelAndNotMegaGroup(activity.currentChat)
            // #if PLUGINS
            || PluginChatHistory.showsInChat(activity, selectedObject)
            // #endif
        )) {
            addOption(R.string.InuReplyIn, ChatHelper.OPTION_REPLY_IN, R.drawable.menu_reply)
        }

        if (TranslateHelper.isManuallyAffected(selectedObject, selectedObjectGroup)) {
            val idx = options.indexOf(ChatActivity.OPTION_TRANSLATE)
            if (idx >= 0) {
                items.removeAt(idx)
                options.removeAt(idx)
                icons.removeAt(idx)
            }
            addOption(R.string.ShowOriginalButton, ChatHelper.OPTION_TRANSLATE_REVERT, R.drawable.msg_translate)
        } else if (
            !options.contains(ChatActivity.OPTION_TRANSLATE) &&
            TranslateHelper.hasTranslatableWebPage(selectedObject)
        ) {
            addOption(R.string.TranslateMessage, ChatActivity.OPTION_TRANSLATE, R.drawable.msg_translate)
        }

        if (InuConfig.TRANSLATE_CHAT_CONTROLS.value && !activity.isSecretChat &&
            (options.contains(ChatActivity.OPTION_TRANSLATE) || options.contains(ChatHelper.OPTION_TRANSLATE_REVERT)) &&
            !(selectedObjectGroup?.captionMessage ?: selectedObject).messageOwner?.message.isNullOrBlank()) {
            addOption(R.string.InuTranslateAnother, ChatHelper.OPTION_TRANSLATE_OTHER, R.drawable.msg_translate)
        }

        if (InuConfig.AI_SUMMARY_ENABLED.value && AiComposeHelper.endpointFor(AiComposeHelper.Feature.SUMMARY) != null && AiSummaryHelper.canSummarize(selectedObject)) {
            addOption(R.string.InuAiSummary, ChatHelper.OPTION_AI_SUMMARIZE, R.drawable.magic_stick_solar)
        }

        if (!selectedObject.messageOwner.summarizedOpen && InuConfig.HIDE_MESSAGE_SUMMARY.value && TranslateController.isSummarizable(selectedObject)) {
            addOption(R.string.InuSummarize, ChatHelper.OPTION_SUMMARIZE, R.drawable.magic_stick_solar)
        }

        if (allowSendActions && !noforwards && dialogId != UserConfig.getInstance(activity.currentAccount).clientUserId) {
            addOption(R.string.InuSaveToSavedMessages, ChatHelper.OPTION_SAVE, R.drawable.msg_saved)
        }

        if (allowSendActions && !noforwards && MessageMenuConfig.Item.SET_REMINDER in enabledItems) {
            addOption(R.string.InuSetReminder, ChatHelper.OPTION_SET_REMINDER, R.drawable.msg_notifications)
        }

        if (selectedObject.id > 0 && ChatMessageMetadata.isBookmarkMenuEnabled()) {
            val marked = BookmarksHelper.isBookmarked(activity.currentAccount, dialogId, selectedObject.id)
            addOption(if (marked) R.string.InuBookmarkRemove else R.string.InuBookmarkAdd, ChatHelper.OPTION_BOOKMARK, R.drawable.msg_fave)
        }

        if (InuConfig.BURN_MESSAGE.value && selectedObject.isOut && selectedObject.id > 0 && !selectedObject.scheduled &&
            selectedObjectGroup == null && !DialogObject.isEncryptedDialog(dialogId) && !DeletedMessagesHelper.isKept(selectedObject)
        ) {
            addOption(R.string.InuBurnMessage, ChatHelper.OPTION_BURN, R.drawable.msg_delete)
        }

        if (MessageMenuConfig.Item.LOCAL_EDIT in enabledItems) {
            val localEditTarget = LocalEditHelper.target(selectedObject, selectedObjectGroup)
            if (localEditTarget != null) {
                addOption(R.string.InuLocalEditMessage, ChatHelper.OPTION_LOCAL_EDIT, R.drawable.msg_edit)
                if (LocalEditHelper.has(localEditTarget)) {
                    addOption(R.string.InuLocalEditReset, ChatHelper.OPTION_LOCAL_EDIT_RESET, R.drawable.msg_retry)
                }
            }
        }

        if (MessageMenuConfig.Item.HIDE_MESSAGE in enabledItems) {
            addOption(R.string.InuHideMessage, ChatHelper.OPTION_HIDE_MESSAGE, R.drawable.entiny_eye_off)
        }

        if (BlockedMessagesHelper.isShadowBanEnabled() &&
            MessageMenuConfig.Item.HIDE_SENDER in enabledItems &&
            canShadowBanMessage(activity, selectedObject)
        ) {
            val hidden = BlockedMessagesHelper.isExtraHidden(activity.currentAccount, selectedObject.fromChatId)
            addOption(if (hidden) R.string.InuShadowUnbanUser else R.string.InuShadowBanUser, ChatHelper.OPTION_HIDE_SENDER, R.drawable.entiny_user_x)
        }

        if (MessageMenuGestureHelper.opensOnLongPress() && MessageMenuConfig.Item.SELECT in enabledItems &&
            activity.inu_canSelectMessage(selectedObject)
        ) {
            addOption(R.string.Select, ChatHelper.OPTION_SELECT, R.drawable.msg_select)
        }

        if (options.contains(ChatActivity.OPTION_FORWARD) &&
            !(ForwardProHelper.enabled(ForwardProHelper.Entry.MENU) && InuConfig.FORWARD_PRO_SENDER.value)
        ) {
            addOption(R.string.InuForwardNoQuote, ChatHelper.OPTION_FORWARD_NO_QUOTE, R.drawable.msg_forward_noquote)
        }

        if (allowSendActions && MessageMenuConfig.Item.REPEAT in enabledItems &&
            ChatResendHelper.canRepeatMessage(activity, selectedObject, selectedObjectGroup)
        ) {
            addOption(R.string.InuRepeat, ChatHelper.OPTION_REPEAT, R.drawable.msg_retry)
        }

        val owner = selectedObject.messageOwner
        val statsChat = when {
            owner.fwd_from == null -> activity.currentChat
            owner.fwd_from.saved_from_msg_id != 0 && selectedObject.fromChatId < 0 ->
                activity.messagesController.getChat(-selectedObject.fromChatId)
            else -> null
        }
        if ((owner.views > 0 || owner.forwards > 0) && ChatObject.hasAdminRights(statsChat) &&
            selectedObject.id > 0 && !selectedObject.isStory
        ) {
            addOption(R.string.Statistics, ChatActivity.OPTION_STATISTICS, R.drawable.msg_stats)
        }

        if (activity.isFiltered || activity.chatMode == ChatActivity.inu_MODE_ARCHIVE
            // #if PLUGINS
            || PluginChatHistory.showsInChat(activity, selectedObject)
            // #endif
        ) {
            addOption(R.string.InuShowInChat, ChatHelper.OPTION_SHOW_IN_CHAT, R.drawable.msg_openin)
        }

        if (MessageMenuConfig.Item.REMOVE_FROM_CACHE in enabledItems &&
            hasCachedFile(selectedObject, selectedObjectGroup)
        ) {
            addOption(R.string.InuRemoveFromCache, ChatHelper.OPTION_REMOVE_FROM_CACHE, R.drawable.msg_clear)
        }

        if (MessageMenuConfig.Item.ADD_FILTER in enabledItems &&
            (!selectedObject.messageText.isNullOrBlank() || !selectedObject.caption.isNullOrBlank())
        ) {
            addOption(R.string.InuRegexFilterAddFromMessage, ChatHelper.OPTION_ADD_FILTER, R.drawable.msg_block2)
        }

        if (!noforwards && selectedObject.isVoice() && !selectedObject.isVoiceOnce() && !selectedObject.isSecretMedia() &&
            selectedObject.document != null && !options.contains(ChatHelper.OPTION_SAVE_VOICE_TO_DOWNLOADS)
        ) {
            addOption(R.string.SaveToDownloads, ChatHelper.OPTION_SAVE_VOICE_TO_DOWNLOADS, R.drawable.msg_download)
        }

        // entiny: stock copies only text/caption; add media copy next to it or in place of it when there is no text
        if (!noforwards && mediaFileForCopy(activity.currentAccount, selectedObject) != null) {
            val label = when {
                !options.contains(ChatActivity.OPTION_COPY) -> R.string.Copy
                selectedObject.isPhoto -> R.string.InuCopyPhoto
                else -> R.string.InuCopyFrame
            }
            addOption(label, ChatHelper.OPTION_COPY_MEDIA, R.drawable.msg_copy)
        }

        if (!noforwards &&
            (selectedObject.isSticker || selectedObject.isAnimatedSticker) &&
            selectedObject.messageOwner?.media is TLRPC.TL_messageMediaDocument
        ) {
            val index = options.indexOf(ChatActivity.OPTION_SAVE_TO_DOWNLOADS_OR_MUSIC)
            if (index >= 0) {
                options[index] = ChatHelper.OPTION_SAVE_STICKER_TO_DOWNLOADS
            } else {
                addOption(R.string.SaveToDownloads, ChatHelper.OPTION_SAVE_STICKER_TO_DOWNLOADS, R.drawable.msg_download)
            }
        }

        if (InuConfig.SAVE_EDITED_MESSAGES.value && EditHistoryHelper.hasEditHistory(activity.currentAccount, selectedObject.dialogId, selectedObject.id)) {
            addOption(R.string.InuEditHistory, ChatHelper.OPTION_EDIT_HISTORY, R.drawable.group_edit)
        }

        val isSecretMedia = selectedObject.isSecretMedia()
        val hasTtlMedia = (selectedObject.messageOwner?.media?.ttl_seconds ?: 0) != 0
        val preserveMedia = (isSecretMedia || hasTtlMedia) && SelfDestructHelper.shouldPreserveMedia(dialogId)
        val preserveSecretMedia = isSecretMedia && preserveMedia

        // entiny: gated mode preserves stock blur-gated save; offer direct save here instead
        val oneTimeVoiceOrRound = selectedObject.isVoiceOnce() || selectedObject.isRoundOnce()
        if (preserveSecretMedia && (!InuConfig.VIEW_ONCE_SHOW_NORMAL.value || oneTimeVoiceOrRound)) {
            val toDownloads = selectedObject.isVoice() || selectedObject.isMusic()
            addOption(
                if (toDownloads) R.string.SaveToDownloads else R.string.SaveToGallery,
                ChatHelper.OPTION_SAVE_ONE_TIME,
                if (toDownloads) R.drawable.msg_download else R.drawable.msg_gallery,
            )
        }

        if (allowSendActions && !options.contains(ChatActivity.OPTION_FORWARD) && !selectedObject.isOut() &&
            hasTtlMedia &&
            !DialogObject.isEncryptedDialog(dialogId) &&
            InuConfig.ALLOW_FORWARD_RESTRICTED.value &&
            preserveMedia
        ) {
            addOption(R.string.Forward, ChatHelper.OPTION_FORWARD_ONE_TIME, R.drawable.msg_forward)
        }

        if (preserveSecretMedia) {
            addOption(R.string.ShareFile, ChatHelper.OPTION_SHARE_ONE_TIME, R.drawable.msg_share)
        }

        if (allowSendActions && !noforwards && activity.chatMode != ChatActivity.MODE_SCHEDULED &&
            !options.contains(ChatActivity.OPTION_SHARE) && !options.contains(ChatHelper.OPTION_SHARE_ONE_TIME) &&
            MediaShareHelper.canShareExternally(selectedObject)
        ) {
            addOption(R.string.ShareFile, ChatActivity.OPTION_SHARE, R.drawable.msg_shareout)
        }

        if (InuConfig.ONE_TIME_PEEK.value && preserveSecretMedia && !selectedObject.isOut()) {
            addOption(R.string.InuOneTimeMark, ChatHelper.OPTION_MARK_VIEWED, R.drawable.msg_seen)
        }

        if (GhostHelper.shouldSuppressRead(activity.dialogId, activity.currentAccount) && !DialogObject.isEncryptedDialog(activity.dialogId)) {
            addOption(R.string.InuMarkChatAsRead, ChatHelper.OPTION_MARK_AS_READ, R.drawable.msg_markread)
        }

        if (!options.contains(ChatActivity.OPTION_COPY_LINK) &&
            !selectedObject.isEphemeral && !selectedObject.isSponsored && !activity.isInScheduleMode &&
            ChatObject.isChannel(activity.currentChat) && !ChatObject.isMonoForum(activity.currentChat) &&
            selectedObject.dialogId == dialogId
        ) {
            addOption(R.string.CopyLink, ChatActivity.OPTION_COPY_LINK, R.drawable.msg_link)
        }

        if (!activity.isInScheduleMode && activity.chatMode != ChatActivity.inu_MODE_ARCHIVE &&
            selectedObject.dialogId == dialogId && PollPreview.available(selectedObject)
        ) {
            addOption(R.string.InuPollPreview, ChatHelper.OPTION_POLL_PREVIEW, R.drawable.msg_stats)
        }

        addOption(R.string.InuMessageDetails, ChatHelper.OPTION_DETAILS, R.drawable.msg_info)

        // #if PLUGINS
        if (activity.chatMode == ChatActivity.inu_MODE_PLUGIN_HISTORY) {
            PluginChatHistory.filterMessageMenu(activity, selectedObject, selectedObjectGroup, items, options, icons)
        }

        reservePluginItems(items, options, icons, activity, selectedObject, selectedObjectGroup)
        // #endif
        if (activity.chatMode == ChatActivity.inu_MODE_ARCHIVE) {
            ArchiveChatHistory.filterMessageMenu(activity, selectedObject, items, options, icons)
        }
        applyMessageMenuOrder(items, options, icons)
    }

    // #if PLUGINS
    // entiny: per-menu state so a late plugin render cannot clobber a newer menu
    private class MessageMenu(
        activity: ChatActivity,
        val surface: ActionSurface,
        val registered: Map<ActionKey, RegisteredActionRow>,
    ) {
        val activityRef = java.lang.ref.WeakReference(activity)
        var rows: List<ActionRow> = emptyList()
        val cells = HashMap<Int, ActionBarMenuSubItem>()
        var actionsCell: ActionBarMenuSubItem? = null
        var done = false
        var pending: Runnable? = null
    }

    private var messageMenu: MessageMenu? = null

    fun onFragmentDestroy(activity: ChatActivity) {
        if (messageMenu?.activityRef?.get() === activity) messageMenu = null
    }

    private fun reservePluginItems(
        items: ArrayList<CharSequence>,
        options: ArrayList<Int>,
        icons: ArrayList<Int>,
        activity: ChatActivity,
        selectedObject: MessageObject,
        selectedObjectGroup: MessageObject.GroupedMessages?,
    ) {
        messageMenu = null

        if (!InuConfig.PLUGINS_ENABLED.value) return
        val registeredRows = PluginActions.registeredRows(PluginActions.KIND_MESSAGE)
            .filter { PluginActions.isEnabled(it.key) }
        val registered = registeredRows.map { it.key }
        if (registered.isEmpty()) return

        val messages = (selectedObjectGroup?.messages ?: listOf(selectedObject))
            .sortedWith(compareBy<MessageObject> { it.messageOwner.date }.thenBy { it.dialogId }.thenBy { it.id })
            .map { it.messageOwner }
        val menu = MessageMenu(
            activity,
            ActionSurface.message(
                activity.currentAccount,
                activity.dialogId,
                activity.topicId,
                MessageActionSource.BUBBLE,
                messages,
            ),
            registeredRows.associateBy { it.key },
        )
        messageMenu = menu
        for (key in registered) {
            if (!PluginActions.isPinned(key)) continue
            items.add(menu.registered[key]?.text ?: "…")
            options.add(PluginActions.optionIdFor(key))
            icons.add(R.drawable.msg_settings_old)
        }
        if (registered.any { !PluginActions.isPinned(it) }) {
            items.add(LocaleController.getString(R.string.InuActions))
            options.add(ChatHelper.OPTION_PLUGIN_ACTIONS)
            icons.add(R.drawable.msg_settings_old)
        }
        PluginActions.render(PluginActions.KIND_MESSAGE, menu.surface) { rows ->
            if (messageMenu !== menu || menu.done) return@render
            menu.rows = rows
            finishPluginItems(menu)
        }
    }

    fun bindMenuCell(cell: ActionBarMenuSubItem, option: Int) {
        if (option == ChatHelper.OPTION_PLUGIN_ACTIONS) {
            val menu = messageMenu ?: return
            cell.setRightIcon(R.drawable.msg_arrowright)
            if (menu.done) bindActionsCell(menu, cell) else menu.actionsCell = cell
            return
        }
        if (option < PluginActions.OPTION_BASE) return
        val menu = messageMenu ?: return
        val key = PluginActions.keyForOption(option)
        val cached = key?.let(menu.registered::get)
        if (cached != null) {
            PluginIcons.setIcon(cell, cached.text ?: "…", cached.icon, cached.owner, R.drawable.msg_settings_old)
        }
        // entiny: bind immediately if budget already settled so late-built cells are not left showing "…"
        if (menu.done) bindRow(menu, option, cell) else menu.cells[option] = cell
    }

    // entiny: park menu show until globalQueue plugin labels arrive or RENDER_BUDGET_MS elapses
    fun gateMessageMenu(showMenu: Runnable): Runnable = Runnable {
        val menu = messageMenu
        if (menu == null || menu.done) {
            showMenu.run()
            return@Runnable
        }
        menu.pending = showMenu
        AndroidUtilities.runOnUIThread({
            if (menu.pending !== showMenu || menu.done) return@runOnUIThread
            finishPluginItems(menu)
        }, PluginActions.RENDER_BUDGET_MS)
    }

    private fun bindRow(menu: MessageMenu, option: Int, cell: ActionBarMenuSubItem) {
        val row = PluginActions.rowAt(menu.rows, option)
        if (row == null || !PluginActions.isEnabled(row.key) || !PluginActions.isPinned(row.key)) {
            cell.visibility = View.GONE
            cell.setOnLongClickListener(null)
            return
        }
        PluginIcons.setIcon(cell, row.text, row.icon, row.owner, R.drawable.msg_settings_old)
        PluginActions.bindSecondaryCallback(cell, row, menu.surface) { menu.activityRef.get()?.closeMenu() }
    }

    private fun bindActionsCell(menu: MessageMenu, cell: ActionBarMenuSubItem) {
        val enabled = menu.rows.filter { PluginActions.isEnabled(it.key) }
        val lone = enabled.singleOrNull()
        if (lone != null && !PluginActions.isPinned(lone.key)) {
            PluginIcons.setIcon(cell, lone.text, lone.icon, lone.owner, R.drawable.msg_settings_old)
            cell.setRightIcon(0)
            PluginActions.bindSecondaryCallback(cell, lone, menu.surface) { menu.activityRef.get()?.closeMenu() }
        } else if (PluginActions.getSubmenuRows(PluginActions.KIND_MESSAGE, enabled).isEmpty()) {
            cell.visibility = View.GONE
        }
    }

    private fun finishPluginItems(menu: MessageMenu) {
        menu.done = true
        for ((option, cell) in menu.cells) bindRow(menu, option, cell)
        menu.actionsCell?.let { bindActionsCell(menu, it) }
        menu.actionsCell = null
        // entiny: release popup cells immediately so a closed popup and its ChatActivity are not retained
        menu.cells.clear()
        val pending = menu.pending ?: return
        menu.pending = null
        pending.run()
    }

    private fun dispatchPluginItem(option: Int): Boolean {
        val menu = messageMenu ?: return true
        val row = PluginActions.rowAt(menu.rows, option) ?: return true
        PluginActions.dispatch(row, menu.surface)
        return true
    }
    // #endif

    fun processMenuOption(
        option: Int,
        activity: ChatActivity,
        selectedObject: MessageObject,
        selectedObjectGroup: MessageObject.GroupedMessages?,
    ): Boolean {
        if (activity.chatMode == ChatActivity.inu_MODE_ARCHIVE && ArchiveChatHistory.processMenuOption(activity, option, selectedObject, selectedObjectGroup)) return true
        // #if PLUGINS
        if (option >= PluginActions.OPTION_BASE) return dispatchPluginItem(option)
        // #endif
        when (option) {
            ChatHelper.OPTION_POLL_PREVIEW -> PollPreview.open(activity, selectedObject)

            ChatHelper.OPTION_CONVERT_PRICES -> {
                val canCopy = !activity.isPeerNoForwards &&
                    !RestrictedFeaturesHelper.noforwards(selectedObject.messageOwner)
                CurrencyLens.showPrices(activity, selectedObject, canCopy)
            }

            ChatHelper.OPTION_SAVE -> {
                val messages = selectedObjectGroup?.let { ArrayList(it.messages) } ?: arrayListOf(selectedObject)
                // #if PLUGINS
                if (activity.chatMode == ChatActivity.inu_MODE_PLUGIN_HISTORY) {
                    PluginChatHistory.realMessages(messages)
                }
                // #endif
                ChatHelper.forwardToSavedMessages(activity, messages)
            }

            ChatHelper.OPTION_SET_REMINDER -> {
                val messages = selectedObjectGroup?.let { ArrayList(it.messages) } ?: arrayListOf(selectedObject)
                setReminder(activity, messages)
            }

            ChatHelper.OPTION_BOOKMARK -> handleBookmark(activity, selectedObject, selectedObjectGroup)

            ChatHelper.OPTION_LOCAL_EDIT -> LocalEditHelper.target(selectedObject, selectedObjectGroup)?.let { LocalEditHelper.edit(activity, it) }

            ChatHelper.OPTION_LOCAL_EDIT_RESET -> LocalEditHelper.target(selectedObject, selectedObjectGroup)?.let { LocalEditHelper.reset(activity, it) }
            ChatHelper.OPTION_BURN -> burnMessage(activity, selectedObject)

            ChatHelper.OPTION_HIDE_MESSAGE -> {
                val messages = selectedObjectGroup?.messages ?: listOf(selectedObject)
                BlockedMessagesHelper.hideManually(activity.chatAdapter, messages)
                BulletinFactory.of(activity).createSimpleBulletin(
                    R.raw.info,
                    LocaleController.getString(R.string.InuMessageHidden),
                    LocaleController.getString(R.string.Undo),
                ) { BlockedMessagesHelper.unhideManually(activity.chatAdapter, messages) }.show()
            }

            ChatHelper.OPTION_HIDE_SENDER -> toggleShadowBan(activity, selectedObject)

            ChatHelper.OPTION_SELECT -> activity.inu_selectMessage(selectedObject)

            ChatHelper.OPTION_REPLY_IN -> handleReplyIn(activity, selectedObject)

            ChatHelper.OPTION_DETAILS, ChatHelper.OPTION_SHOW_JSON -> {
                WebAppHelper.openTlViewer(activity, selectedObject.currentEvent ?: selectedObject.messageOwner)
            }

            ChatHelper.OPTION_ADD_FILTER -> FilterFromMessageHelper.show(activity, selectedObject)

            ChatHelper.OPTION_FORWARD_NO_QUOTE -> forwardWithoutAuthor(activity, selectedObject, selectedObjectGroup)

            ChatHelper.OPTION_REPLY_IN_DMS -> {
                if (!replyInDms(activity, selectedObject)) {
                    processMenuOption(ChatHelper.OPTION_REPLY_IN, activity, selectedObject, selectedObjectGroup)
                }
            }

            ChatActivity.OPTION_TRANSLATE -> TranslateHelper.triggerTranslate(activity, selectedObject, selectedObjectGroup)

            ChatHelper.OPTION_TRANSLATE_OTHER -> TranslationMenu.alternative(activity, selectedObjectGroup?.captionMessage ?: selectedObject)

            ChatHelper.OPTION_TRANSLATE_REVERT -> TranslateHelper.revert(activity, selectedObjectGroup?.captionMessage ?: selectedObject)

            ChatHelper.OPTION_SUMMARIZE -> {
                val cell = activity.findMessageCell(selectedObject.id, false) as? ChatMessageCell ?: return true
                cell.delegate?.didPressSummarize(cell, false)
            }

            ChatHelper.OPTION_AI_SUMMARIZE -> {
                val context = activity.parentActivity ?: return true
                AiSummaryHelper.summarize(context, selectedObject)
            }

            ChatHelper.OPTION_REMOVE_FROM_CACHE -> {
                val parent = activity.parentActivity
                if (parent != null &&
                    (Build.VERSION.SDK_INT <= 28 || BuildVars.NO_SCOPED_STORAGE) &&
                    parent.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                ) {
                    parent.requestPermissions(
                        arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
                        BasePermissionsActivity.REQUEST_CODE_EXTERNAL_STORAGE,
                    )
                    return true
                }
                val targets = if (selectedObjectGroup != null) ArrayList(selectedObjectGroup.messages) else listOf(selectedObject)
                clearMessageCaches(activity, targets)
            }

            ChatHelper.OPTION_SHOW_IN_CHAT -> {
                val useReal = activity.chatMode == ChatActivity.inu_MODE_ARCHIVE
                    // #if PLUGINS
                    || activity.chatMode == ChatActivity.inu_MODE_PLUGIN_HISTORY
                    // #endif
                if (useReal) {
                    ChatHelper.openInNewChat(activity, selectedObject.dialogId, selectedObject.realId)
                } else {
                    ChatHelper.openInNewChat(activity, activity.dialogId, selectedObject.id)
                }
            }

            ChatHelper.OPTION_REPEAT -> {
                val available = ChatResendHelper.availableRepeatModes(activity, selectedObject, selectedObjectGroup)
                val preferred = InuConfig.REPEAT_MODE.value
                val mode = if (preferred in available) preferred else available.firstOrNull() ?: return true
                ChatResendHelper.repeatMessage(activity, selectedObject, selectedObjectGroup, mode == InuConfig.RepeatModeItem.COPY)
            }

            ChatHelper.OPTION_REPEAT_COPY -> ChatResendHelper.repeatMessage(activity, selectedObject, selectedObjectGroup, true)

            ChatHelper.OPTION_REPEAT_FORWARD -> ChatResendHelper.repeatMessage(activity, selectedObject, selectedObjectGroup, false)

            ChatHelper.OPTION_COPY_MEDIA -> {
                val file = mediaFileForCopy(activity.currentAccount, selectedObject)
                if (file != null && InuUtils.copyFileUriToClipboard(file)) {
                    val bulletinRes = if (selectedObject.isPhoto) R.string.InuPhotoCopied else R.string.InuFrameCopied
                    BulletinFactory.of(activity)
                        .createCopyBulletin(LocaleController.getString(bulletinRes))
                        .show()
                }
            }

            ChatHelper.OPTION_MARK_AS_READ -> {
                if (GhostHelper.markDialogAsRead(activity.currentAccount, activity.dialogId, selectedObject.id)) {
                    BulletinFactory.of(activity).createSimpleBulletin(
                        R.raw.contact_check,
                        LocaleController.getString(R.string.InuMarkChatAsReadDone),
                    ).show()
                } else {
                    BulletinFactory.of(activity).createSimpleBulletin(
                        R.raw.error,
                        LocaleController.getString(R.string.InuMarkChatAsReadFailed),
                    ).show()
                }
            }

            ChatHelper.OPTION_EDIT_HISTORY -> {
                // entiny: pass real MessageObject so history screen does not synthesize stand-in without peer
                EditHistoryHelper.showEditHistoryDialog(activity.parentActivity, activity, selectedObject)
            }

            ChatHelper.OPTION_SAVE_ONE_TIME -> ChatResendHelper.saveOneTimeMedia(activity, selectedObject)

            ChatHelper.OPTION_FORWARD_ONE_TIME -> activity.processSelectedOption(ChatActivity.OPTION_FORWARD)

            ChatHelper.OPTION_SHARE_ONE_TIME -> {
                MediaShareHelper.shareMessage(activity.parentActivity, activity.currentAccount, selectedObject)
            }

            ChatHelper.OPTION_MARK_VIEWED -> SelfDestructHelper.markViewed(selectedObject)

            ChatHelper.OPTION_SAVE_VOICE_TO_DOWNLOADS -> {
                val parent = activity.parentActivity ?: return true
                StickerDownloadHelper.saveVoiceToDownloads(parent, activity.currentAccount, selectedObject, activity.resourceProvider)
            }

            ChatHelper.OPTION_SAVE_STICKER_TO_DOWNLOADS -> {
                val parent = activity.parentActivity ?: return true
                val document = selectedObject.document ?: return true
                StickerDownloadHelper.saveStickerToDownloads(
                    parent,
                    activity.currentAccount,
                    document,
                    selectedObject,
                    activity.resourceProvider,
                )
            }

            else -> return false
        }
        return true
    }

    fun onMenuOptionClick(
        activity: ChatActivity,
        popupLayout: ActionBarPopupWindow.ActionBarPopupWindowLayout,
        cell: View,
        option: Int,
        message: MessageObject?,
        group: MessageObject.GroupedMessages?,
    ): Boolean {
        if (message == null) return false
        if (option == ChatHelper.OPTION_DETAILS) {
            return MessageDetailsHelper.openDetailsSubmenu(activity, popupLayout, cell, message, group)
        }
        // #if PLUGINS
        if (option == ChatHelper.OPTION_PLUGIN_ACTIONS) {
            val menu = messageMenu ?: return true
            val enabled = menu.rows.filter { PluginActions.isEnabled(it.key) }
            val rows = PluginActions.getSubmenuRows(PluginActions.KIND_MESSAGE, enabled)
            if (rows.isEmpty()) {
                enabled.singleOrNull()?.let {
                    PluginActions.dispatch(it, menu.surface)
                    activity.closeMenu()
                }
                return true
            }
            return openLongTapSubmenu(activity, popupLayout, cell) { submenu ->
                for (row in rows) {
                    PluginIcons.addMenuItem(
                        submenu,
                        row.text,
                        row.icon,
                        row.owner,
                        R.drawable.msg_settings_old,
                    ) {
                        PluginActions.dispatch(row, menu.surface)
                        activity.closeMenu()
                    }
                    submenu.last?.let { PluginActions.bindSecondaryCallback(it, row, menu.surface) { activity.closeMenu() } }
                }
            }
        }
        // #endif
        return false
    }

    fun onMenuOptionLongClick(
        activity: ChatActivity,
        popupLayout: ActionBarPopupWindow.ActionBarPopupWindowLayout,
        cell: View,
        options: List<Int>,
        index: Int,
        message: MessageObject?,
        group: MessageObject.GroupedMessages?,
    ): Boolean {
        if (message == null || index >= options.size) return false
        val option = options[index]
        // #if PLUGINS
        if (option >= PluginActions.OPTION_BASE) {
            val menu = messageMenu ?: return false
            val row = PluginActions.rowAt(menu.rows, option) ?: return false
            if (!PluginActions.dispatch(row, menu.surface, true)) return false
            activity.closeMenu()
            return true
        }
        // #endif
        return when (option) {
            ChatActivity.OPTION_FORWARD -> when (InuConfig.FORWARD_LONG_TAP_ACTION.value) {
                InuConfig.ForwardLongTapItem.WITHOUT_AUTHOR -> {
                    forwardWithoutAuthor(activity, message, group)
                    true
                }
                InuConfig.ForwardLongTapItem.WITHOUT_CAPTION -> {
                    activity.processSelectedOption(ChatActivity.OPTION_FORWARD)
                    if (hasCaption(message, group)) ChatHelper.pendingHideCaption = true else ChatHelper.pendingHideAuthor = true
                    true
                }
                else -> false
            }

            ChatHelper.OPTION_REPEAT -> {
                val opposite = if (InuConfig.REPEAT_MODE.value == InuConfig.RepeatModeItem.COPY) {
                    InuConfig.RepeatModeItem.FORWARD
                } else {
                    InuConfig.RepeatModeItem.COPY
                }
                if (opposite !in ChatResendHelper.availableRepeatModes(activity, message, group)) return false
                activity.processSelectedOption(
                    if (opposite == InuConfig.RepeatModeItem.COPY) ChatHelper.OPTION_REPEAT_COPY else ChatHelper.OPTION_REPEAT_FORWARD
                )
                true
            }

            ChatHelper.OPTION_DETAILS -> {
                activity.processSelectedOption(ChatHelper.OPTION_SHOW_JSON)
                true
            }

            ChatActivity.OPTION_REPLY -> {
                if (DeletedMessagesHelper.isReplyDisabled(message)) return true
                val noforwards = activity.isPeerNoForwards || RestrictedFeaturesHelper.noforwards(message.messageOwner)
                if (noforwards) return false
                when (InuConfig.REPLY_LONG_TAP_ACTION.value) {
                    InuConfig.ReplyLongTapItem.REPLY_IN -> {
                        activity.processSelectedOption(ChatHelper.OPTION_REPLY_IN)
                        true
                    }
                    InuConfig.ReplyLongTapItem.REPLY_IN_DMS -> {
                        val target = if (canReplyInDms(activity, message)) ChatHelper.OPTION_REPLY_IN_DMS else ChatHelper.OPTION_REPLY_IN
                        activity.processSelectedOption(target)
                        true
                    }
                    else -> false
                }
            }

            else -> false
        }
    }

    private fun handleBookmark(
        activity: ChatActivity,
        selectedObject: MessageObject,
        selectedObjectGroup: MessageObject.GroupedMessages?,
    ) {
        if (!InuConfig.BOOKMARKS_ENABLED.value) return
        val messages = selectedObjectGroup?.messages ?: listOf(selectedObject)
        val dialogId = selectedObject.getDialogId()
        val result = BookmarksHelper.toggle(activity.currentAccount, dialogId, messages.map { it.id })
        if (result == BookmarksHelper.Result.NOT_READY) {
            InuHooks.showSlotLoading(activity.currentAccount)
            return
        }
        val bulletins = BulletinFactory.of(activity)
        val bulletin = when (result) {
            BookmarksHelper.Result.LIMIT -> bulletins.createSimpleBulletin(
                R.raw.error,
                LocaleController.formatString(R.string.InuBookmarksLimit, BookmarksHelper.MAX_PER_CHAT),
            )
            BookmarksHelper.Result.ADDED -> {
                val text = LocaleController.getString(R.string.InuBookmarkAdded)
                val label = LocaleController.getString(R.string.InuBookmarks)
                val spannable = SpannableStringBuilder(text)
                var start = text.indexOf(label)
                var length = label.length
                if (start < 0) {
                    start = text.lastIndexOf(' ') + 1
                    length = text.length - start
                }
                if (length > 0) {
                    spannable.setSpan(object : ClickableSpan() {
                        override fun onClick(widget: View) {
                            activity.presentFragment(desu.inugram.ui.BookmarksActivity(dialogId))
                        }
                        override fun updateDrawState(ds: android.text.TextPaint) {
                            super.updateDrawState(ds)
                            ds.color = Theme.getColor(Theme.key_undo_cancelColor)
                            ds.isUnderlineText = true
                        }
                    }, start, start + length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                bulletins.createSimpleBulletin(R.raw.saved_messages, if (length > 0) spannable else text)
            }
            else -> bulletins.createSimpleBulletin(R.raw.saved_messages, LocaleController.getString(R.string.InuBookmarkRemoved))
        }
        bulletin.show()
        for (m in messages) activity.chatAdapter?.updateRowWithMessageObject(m, false, false)
    }

    private fun toggleShadowBan(activity: ChatActivity, selectedObject: MessageObject) {
        val senderId = selectedObject.fromChatId
        if (senderId == 0L) return
        val account = activity.currentAccount
        val name = peerDisplayName(account, senderId)
        val wasHidden = BlockedMessagesHelper.isExtraHidden(account, senderId)
        if (wasHidden) BlockedMessagesHelper.removeExtraHidden(account, senderId)
        else BlockedMessagesHelper.addExtraHidden(account, senderId)
        val msgRes = if (wasHidden) R.string.InuShadowBanRemoved else R.string.InuShadowBanAdded
        BulletinFactory.of(activity).createSimpleBulletin(
            R.raw.info,
            LocaleController.formatString(msgRes, name),
            LocaleController.getString(R.string.Undo),
        ) {
            if (wasHidden) BlockedMessagesHelper.addExtraHidden(account, senderId)
            else BlockedMessagesHelper.removeExtraHidden(account, senderId)
        }.show()
    }

    private fun resolveReplyTarget(activity: ChatActivity, selected: MessageObject): MessageObject {
        if (selected.groupId == 0L) return selected
        return activity.getGroup(selected.groupId)?.captionMessage ?: selected
    }

    private fun realReplyTarget(activity: ChatActivity, target: MessageObject): MessageObject {
        // #if PLUGINS
        if (activity.chatMode == ChatActivity.inu_MODE_PLUGIN_HISTORY) return PluginChatHistory.realMessage(target)
        // #endif
        return target
    }

    private fun isReplyInDisabled(activity: ChatActivity, selected: MessageObject): Boolean =
        DeletedMessagesHelper.isReplyDisabled(realReplyTarget(activity, resolveReplyTarget(activity, selected)))

    private fun handleReplyIn(activity: ChatActivity, selectedObject: MessageObject) {
        var replyMsg = resolveReplyTarget(activity, selectedObject)
        replyMsg = realReplyTarget(activity, replyMsg)
        if (DeletedMessagesHelper.isReplyDisabled(replyMsg)) return
        val args = Bundle().apply {
            putBoolean("onlySelect", true)
            putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_FORWARD)
            putBoolean("quote", true)
            putBoolean("reply_to", true)
            val author = DialogObject.getPeerDialogId(selectedObject.fromPeer)
            if (author != 0L && author != activity.dialogId && author != UserConfig.getInstance(activity.currentAccount).clientUserId && author > 0) {
                putLong("reply_to_author", author)
            }
            putInt("messagesCount", 1)
            putBoolean("canSelectTopics", true)
        }
        val fragment = DialogsActivity(args)
        // entiny: set replyingMessageObject only after dialog selection so panel doesn't linger on back
        val capturedReply = replyMsg
        fragment.setDelegate { dlg, dids, message, param, notifyFlag, scheduleDate, scheduleRepeatPeriod, topicsFragment ->
            activity.replyingMessageObject = capturedReply
            val result = activity.didSelectDialogs(
                dlg,
                dids,
                message,
                param,
                notifyFlag,
                scheduleDate,
                scheduleRepeatPeriod,
                topicsFragment,
            )
            activity.replyingMessageObject = null
            result
        }
        activity.presentFragment(fragment)
    }

    @Suppress("DEPRECATION")
    private fun setReminder(activity: ChatActivity, messages: ArrayList<MessageObject>) {
        val context = activity.parentActivity ?: return
        val selfId = UserConfig.getInstance(activity.currentAccount).clientUserId
        val builder = AlertsCreator.createScheduleDatePickerDialog(context, selfId) { notify, scheduleDate, _ ->
            if (!notify) return@createScheduleDatePickerDialog
            SendMessagesHelper.getInstance(activity.currentAccount).sendMessage(messages, selfId, false, false, true, scheduleDate, 0L)
            activity.createUndoView()
            activity.undoView.showWithAction(selfId, UndoView.ACTION_FWD_MESSAGES, messages.size)
        }
        activity.showDialog(builder.create())
    }

    private fun forwardWithoutAuthor(activity: ChatActivity, message: MessageObject, group: MessageObject.GroupedMessages?) {
        if (ForwardProHelper.enabled(ForwardProHelper.Entry.MENU)) {
            ChatHelper.clearForwardFlags()
            if (ForwardProHelper.open(activity, ForwardProHelper.Entry.MENU, group?.messages ?: listOf(message), true, null)) return
        }
        activity.processSelectedOption(ChatActivity.OPTION_FORWARD)
        ChatHelper.pendingHideAuthor = true
    }

    // #if PLUGINS
    private inline fun openLongTapSubmenu(
        activity: ChatActivity,
        popupLayout: ActionBarPopupWindow.ActionBarPopupWindowLayout,
        anchorCell: View,
        fill: (ItemOptions) -> Unit,
    ): Boolean {
        val swipeBack = popupLayout.swipeBack ?: return false
        val rp = activity.resourceProvider
        val swb = ItemOptions.swipeback(popupLayout, rp)
        val scroll = ScrollView(activity.context).apply {
            isVerticalScrollBarEnabled = false
            addView(swb.linearLayout)
        }
        val foregroundIndex = popupLayout.addViewToSwipeBack(scroll)
        (scroll.layoutParams as? FrameLayout.LayoutParams)?.gravity = Gravity.TOP
        swipeBack.inu_pinnedScrimForegroundIndex = foregroundIndex

        // entiny: size submenu to full menu width when anchor is a narrow bottom-row button
        val menuWidthPx = popupLayout.measuredWidth - popupLayout.paddingLeft - popupLayout.paddingRight
        swb.setMinWidth((menuWidthPx / AndroidUtilities.density).roundToInt())
        swb.add(R.drawable.ic_ab_back, LocaleController.getString(R.string.Back)) { swipeBack.closeForeground() }
        fill(swb)

        val overlapBelow = ChatMessageMenuLayout.reserveSubmenuRoom(popupLayout, swipeBack, swb.linearLayout)
        swipeBack.inu_onForegroundClosed = Runnable {
            swipeBack.removeView(scroll)
            swipeBack.inu_pinnedScrimForegroundIndex = -1
            if (overlapBelow > 0) {
                popupLayout.layoutParams = (popupLayout.layoutParams as ViewGroup.MarginLayoutParams).apply { bottomMargin += overlapBelow }
                swipeBack.inu_onVisibleBottomUpdate?.run()
            }
        }
        swipeBack.inu_setForegroundOffsetY(foregroundIndex, ChatMessageMenuLayout.computeSubmenuOffsetY(swipeBack, anchorCell, swb.linearLayout))
        swipeBack.openForeground(foregroundIndex)
        return true
    }
    // #endif

    // entiny: returns full photo file or cached poster thumb matching photo viewer copy frame intent
    private fun mediaFileForCopy(currentAccount: Int, message: MessageObject): File? {
        if (message.isSticker || message.isAnimatedSticker) return null
        val loader = FileLoader.getInstance(currentAccount)
        if (message.isPhoto) {
            return loader.getPathToMessage(message.messageOwner)?.takeIf { it.exists() }
        }
        if (message.isVideo || message.isGif || message.isRoundVideo) {
            val thumb = FileLoader.getClosestPhotoSizeWithSize(message.photoThumbs, AndroidUtilities.getPhotoSize(true))
                ?: return null
            return loader.getPathToAttach(thumb, true)?.takeIf { it.exists() }
        }
        return null
    }

    private fun messageDocuments(message: MessageObject): List<TLRPC.Document> {
        val out = ArrayList<TLRPC.Document>(2)
        message.getDocument()?.let { out.add(it) }
        message.messageOwner?.media?.alt_documents?.let { out.addAll(it) }
        return out
    }

    private fun partialDownloadFiles(doc: TLRPC.Document): List<File> {
        val cacheDir = FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE) ?: return emptyList()
        val base = "${doc.dc_id}_${doc.id}"
        return listOf(
            File(cacheDir, "$base.temp"),
            File(cacheDir, "$base.temp.enc"),
            File(cacheDir, "${base}_64.pt"),
            File(cacheDir, "${base}_64.preload"),
            File(cacheDir, "${base}_64.iv"),
            File(cacheDir, "${base}_64.iv.enc"),
        )
    }

    private fun hasPartialDownload(message: MessageObject): Boolean {
        val cacheDir = FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE) ?: return false
        return messageDocuments(message).any { doc ->
            val base = "${doc.dc_id}_${doc.id}"
            File(cacheDir, "$base.temp").exists() || File(cacheDir, "$base.temp.enc").exists()
        }
    }

    private fun hasCachedFile(selected: MessageObject, group: MessageObject.GroupedMessages?): Boolean {
        val list = group?.messages ?: listOf(selected)
        return list.any { it.mediaExists || it.attachPathExists || hasPartialDownload(it) }
    }

    private fun cachedFilesForMessage(currentAccount: Int, message: MessageObject): List<File> {
        val owner = message.messageOwner ?: return emptyList()
        val loader = FileLoader.getInstance(currentAccount)
        val out = ArrayList<File>(8)
        owner.attachPath?.takeIf { it.isNotEmpty() }?.let { out.add(File(it)) }
        loader.getPathToMessage(owner)?.let { out.add(it) }
        for (doc in messageDocuments(message)) {
            loader.getPathToAttach(doc, false)?.let { out.add(it) }
            loader.getPathToAttach(doc, true)?.let { out.add(it) }
            out.addAll(partialDownloadFiles(doc))
        }
        return out.filterNot(ArchiveFiles::isOwned)
    }

    private fun clearMessageCaches(activity: ChatActivity, messages: List<MessageObject>) {
        val account = activity.currentAccount
        val loader = FileLoader.getInstance(account)
        // entiny: cancel active downloads on UI thread so loader does not race deletion
        for (msg in messages) {
            msg.getDocument()?.let { loader.cancelLoadFile(it, true) }
            FileLoader.getClosestPhotoSizeWithSize(msg.photoThumbs, AndroidUtilities.getPhotoSize(true))
                ?.let { loader.cancelLoadFile(it, true) }
        }
        Utilities.globalQueue.postRunnable {
            for (msg in messages) {
                for (file in cachedFilesForMessage(account, msg)) {
                    runCatching {
                        if (file.exists() && !file.delete()) file.deleteOnExit()
                    }
                }
                msg.checkMediaExistance()
            }
            AndroidUtilities.runOnUIThread {
                for (msg in messages) {
                    msg.loadingCancelled = true
                    val cell = activity.findMessageCell(msg.id, false) as? ChatMessageCell ?: continue
                    cell.updateButtonState(false, true, false)
                }
                BulletinFactory.of(activity)
                    .createSimpleBulletin(R.raw.ic_delete, LocaleController.getString(R.string.InuCacheRemoved))
                    .show()
            }
        }
    }

    private fun hasCaption(selected: MessageObject, group: MessageObject.GroupedMessages?): Boolean =
        group?.messages?.any { !it.caption.isNullOrEmpty() } ?: !selected.caption.isNullOrEmpty()

    private fun canReplyInDms(activity: ChatActivity, selected: MessageObject): Boolean {
        val authorId = DialogObject.getPeerDialogId(selected.fromPeer)
        if (authorId <= 0) return false
        val selfId = UserConfig.getInstance(activity.currentAccount).clientUserId
        if (authorId == selfId) return false
        if (authorId == activity.dialogId) return false
        return activity.currentChat != null
    }

    private fun replyInDms(activity: ChatActivity, selected: MessageObject): Boolean {
        val authorId = DialogObject.getPeerDialogId(selected.fromPeer)
        if (authorId <= 0) return false
        val selfId = UserConfig.getInstance(activity.currentAccount).clientUserId
        if (authorId == selfId) return false

        val replyTarget = resolveReplyTarget(activity, selected)
        if (DeletedMessagesHelper.isReplyDisabled(realReplyTarget(activity, replyTarget))) return true
        val args = Bundle().apply { putLong("user_id", authorId) }
        val chat = ChatActivity(args)
        if (!activity.presentFragment(chat, false)) return false
        chat.replyingMessageObject = replyTarget
        chat.showFieldPanelForReply(replyTarget)
        return true
    }

    private fun canShadowBanMessage(activity: ChatActivity, message: MessageObject): Boolean {
        if (message.messageOwner == null || message.isForwardedChannelPost) return false
        val senderId = message.fromChatId
        if (senderId == 0L || senderId == activity.dialogId) return false
        return senderId != UserConfig.getInstance(activity.currentAccount).clientUserId
    }

    private fun peerDisplayName(account: Int, peerId: Long): String {
        val controller = MessagesController.getInstance(account)
        val name = when {
            peerId > 0 -> controller.getUser(peerId)?.let(UserObject::getUserName)
            peerId < 0 -> controller.getChat(-peerId)?.title
            else -> null
        }
        return if (name.isNullOrBlank()) "ID $peerId" else name
    }

    private fun burnMessage(activity: ChatActivity, message: MessageObject) {
        val context = activity.parentActivity ?: return
        AlertDialog.Builder(context, activity.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuBurnMessage))
            .setMessage(LocaleController.getString(R.string.InuBurnConfirm))
            .setPositiveButton(LocaleController.getString(R.string.InuBurnDo)) { _, _ ->
                val account = message.currentAccount
                val dialogId = message.getDialogId()
                desu.inugram.helpers.archive.BurnHelper.mark(account, dialogId, message.id)
                DeletedMessagesHelper.markAsPreview(message)
                MessagesController.getInstance(account).deleteMessages(arrayListOf(message.id), null, null, dialogId, activity.topicId.toInt(), true, 0)
                BulletinFactory.of(activity).createSimpleBulletin(R.raw.ic_delete, LocaleController.getString(R.string.InuBurnDone)).show()
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }
}
