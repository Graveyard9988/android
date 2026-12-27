package desu.inugram.helpers.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.text.InputType
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.view.View
import androidx.core.content.edit
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.helpers.archive.ArchiveChatHistory
import desu.inugram.helpers.archive.DeletedMessagesHelper
import desu.inugram.helpers.archive.EditHistoryHelper
import desu.inugram.helpers.dialogs.FolderHelper
// #if PLUGINS
import desu.inugram.helpers.plugins.ui.PluginChatHistory
// #endif
import desu.inugram.helpers.security.GhostHelper
import desu.inugram.helpers.security.ParanoiaHelper
import desu.inugram.helpers.translate.TranslateHelper
import desu.inugram.helpers.vibration.HapticFeedbackConstants
import desu.inugram.ui.showInputDialog
import java.io.File
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AppGlobalConfig
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagePreviewParams
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.messenger.utils.tlutils.TLKeyboardHelper
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_keyboard
import org.telegram.ui.ActionBar.ActionBarMenuSubItem
import org.telegram.ui.ActionBar.ActionBarPopupWindow
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.BottomSheet
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.ChatMessageCell
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.AnimatedEmojiSpan
import org.telegram.ui.Components.Bulletin
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ChatActivityEnterView
import org.telegram.ui.Components.ChatScrimPopupContainerLayout
import org.telegram.ui.Components.ColoredImageSpan
import org.telegram.ui.Components.EditTextCaption
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.Reactions.ReactionsLayoutInBubble
import org.telegram.ui.Components.ReactionsContainerLayout
import org.telegram.ui.Components.SizeNotifierFrameLayout
import org.telegram.ui.Components.URLSpanUserMention
import org.telegram.ui.Components.UndoView
import org.telegram.ui.DialogsActivity
import org.telegram.ui.LaunchActivity

object ChatHelper {
    @JvmStatic
    fun keepsPositionAfterReply(message: MessageObject, unreadBelow: Int, threadId: Long): Boolean =
        InuConfig.CHAT_KEEP_POSITION_ON_REPLY.value && unreadBelow > 0 && message.wasJustSent &&
            message.isReply && message.replyMsgId.toLong() != threadId

    @JvmStatic
    fun shouldUseEditedDate(currentAccount: Int): Boolean = when (InuConfig.EDITED_MESSAGE_DATE_MODE.value) {
        InuConfig.EditedMessageDateModeItem.EDIT_DATE -> true
        InuConfig.EditedMessageDateModeItem.SEND_DATE -> false
        else -> AppGlobalConfig.getInstance(currentAccount).messagePrimaryEditedDate.get()
    }

    @JvmStatic
    fun isReplyToInaccessibleChat(currentAccount: Int, msg: MessageObject): Boolean {
        val replyTo = msg.messageOwner?.reply_to ?: return false
        val dialogId = msg.dialogId
        val peerId = replyTo.reply_to_peer_id
        val replyFrom = replyTo.reply_from
        val did = when {
            peerId is TLRPC.TL_peerUser -> if (DialogObject.getPeerDialogId(peerId) != dialogId) return true else dialogId
            peerId != null -> DialogObject.getPeerDialogId(peerId)
            replyFrom == null -> dialogId
            replyFrom.from_id != null -> if (replyFrom.from_id is TLRPC.TL_peerUser) return true else DialogObject.getPeerDialogId(replyFrom.from_id)
            replyFrom.saved_from_peer != null -> DialogObject.getPeerDialogId(replyFrom.saved_from_peer)
            else -> return true
        }
        if (did >= 0 || did == dialogId) return false
        val chat = org.telegram.messenger.MessagesController.getInstance(currentAccount).getChat(-did) ?: return false
        return !ChatObject.isPublic(chat) && (chat.left || chat.kicked)
    }

    private var skipNextReactionConfirm = false

    // entiny: keep PluginChatHistory LOCAL_MESSAGE_OPTIONS and REAL_MESSAGE_OPTIONS in sync with these IDs
    const val OPTION_SAVE = 501
    const val OPTION_DETAILS = 502
    const val OPTION_REPLY_IN = 503
    const val OPTION_SHOW_IN_CHAT = 505
    const val OPTION_TRANSLATE_REVERT = 508
    const val OPTION_FORWARD_NO_QUOTE = 509
    const val OPTION_REPLY_IN_DMS = 510
    const val OPTION_SUMMARIZE = 511
    const val OPTION_REMOVE_FROM_CACHE = 512
    const val OPTION_COPY_MEDIA = 513
    const val OPTION_REPEAT = 514
    const val OPTION_REPEAT_COPY = 515
    const val OPTION_REPEAT_FORWARD = 516
    const val OPTION_SHOW_JSON = 517
    const val OPTION_EDIT_HISTORY = 518
    const val OPTION_SAVE_STICKER_TO_DOWNLOADS = 521
    const val OPTION_MARK_AS_READ = 522
    const val OPTION_AI_SUMMARIZE = 523
    const val OPTION_ADD_FILTER = 524
    const val OPTION_MARK_VIEWED = 526
    const val OPTION_SAVE_ONE_TIME = 527
    const val OPTION_SHARE_ONE_TIME = 529
    const val OPTION_FORWARD_ONE_TIME = 530
    const val OPTION_SET_REMINDER = 531
    const val OPTION_HIDE_MESSAGE = 532
    const val OPTION_PLUGIN_ACTIONS = 533
    const val OPTION_LOCAL_EDIT = 534
    const val OPTION_LOCAL_EDIT_RESET = 535
    const val OPTION_SAVE_VOICE_TO_DOWNLOADS = 536
    const val OPTION_BOOKMARK = 537
    const val OPTION_SELECT = 538
    const val OPTION_CONVERT_PRICES = 539
    const val OPTION_POLL_PREVIEW = 540
    const val OPTION_HIDE_SENDER = 541
    const val OPTION_BURN = 542
    const val OPTION_TRANSLATE_OTHER = 543

    @JvmStatic
    fun timeAdditionsHash(msg: MessageObject?): Int = ChatMessageMetadata.timeAdditionsHash(msg)

    @JvmStatic
    fun extraTimeWidth(msg: MessageObject?, edited: Boolean = false): Int =
        ChatMessageMetadata.extraTimeWidth(msg, edited)

    @JvmStatic
    fun timeTextSizeDp(): Float = ChatMessageMetadata.timeTextSizeDp()

    @JvmStatic
    fun timePrefix(msg: MessageObject?, time: CharSequence?, edited: Boolean = false): CharSequence? =
        ChatMessageMetadata.timePrefix(msg, time, edited)

    @JvmStatic
    fun deletedMarkIconRes(): Int = ChatMessageMetadata.deletedMarkIconRes()

    @JvmStatic
    fun deletedMarkSizeDp(): Float = ChatMessageMetadata.deletedMarkSizeDp()

    @JvmStatic
    fun appendDeletedMarkText(sb: SpannableStringBuilder) = ChatMessageMetadata.appendDeletedMarkText(sb)

    // entiny: clamped in setAlpha because RecyclerView item animator resets alpha to 1 during animations
    @JvmStatic
    fun deletedAlpha(msg: MessageObject?): Float {
        if (msg == null) return 1f
        if (!InuConfig.DELETED_MESSAGES_TRANSPARENT.value) return 1f
        return if (DeletedMessagesHelper.isKept(msg)) 0.65f else 1f
    }

    @JvmStatic
    fun canClickTime(msg: MessageObject?): Boolean {
        if (msg == null) return false
        if (EditHistoryHelper.isHistoryPreview(msg)) return false
        val dialogId = msg.getDialogId()
        val msgId = msg.id
        if (DeletedMessagesHelper.isKept(msg.currentAccount, dialogId, msgId)) return true
        if (ReadTimeHelper.readAt(msg) != null || ReadTimeHelper.isLoading(msg)) return true
        if (!InuConfig.SAVE_EDITED_MESSAGES.value) return false
        return EditHistoryHelper.isEdited(msg) || EditHistoryHelper.hasEditHistory(msg.currentAccount, dialogId, msgId)
    }

    @JvmStatic
    fun onTimeClick(cell: ChatMessageCell): Boolean {
        val msg = cell.messageObject ?: return false
        val dialogId = msg.getDialogId()
        val msgId = msg.id
        val parentFragment = cell.delegate as? ChatActivity

        if (DeletedMessagesHelper.isKept(msg.currentAccount, dialogId, msgId)) {
            DeletedMessagesHelper.showDeletionTimeBulletin(cell.context, parentFragment, msg)
            return true
        }

        if (InuConfig.SAVE_EDITED_MESSAGES.value &&
            (EditHistoryHelper.isEdited(msg) || EditHistoryHelper.hasEditHistory(msg.currentAccount, dialogId, msgId))
        ) {
            EditHistoryHelper.showEditHistoryDialog(cell.context, parentFragment, msg)
            return true
        }

        fun showReadTime(readAt: Int) {
            val bulletins = if (parentFragment != null) BulletinFactory.of(parentFragment) else BulletinFactory.global()
            val text = LocaleController.formatString(R.string.InuReadAt, LocaleController.formatDateTime(readAt.toLong(), true))
            bulletins?.createSimpleBulletin(R.raw.info, text.replaceFirstChar { it.uppercase() })?.show()
        }
        if (ReadTimeHelper.isLoading(msg)) {
            val account = msg.currentAccount
            val generation = InuHooks.slotGeneration(account)
            MessagesStorage.getInstance(account).storageQueue.postRunnable {
                AndroidUtilities.runOnUIThread {
                    if (InuHooks.isCurrentSlot(account, generation) && cell.isAttachedToWindow && cell.messageObject === msg) {
                        ReadTimeHelper.readAt(msg)?.let(::showReadTime)
                    }
                }
            }
        } else {
            showReadTime(ReadTimeHelper.readAt(msg) ?: return false)
        }
        return true
    }

    @JvmStatic
    fun forwardsPrefix(msg: MessageObject?, time: CharSequence?): CharSequence? =
        ChatMessageMetadata.forwardsPrefix(msg, time)

    @JvmStatic
    @JvmOverloads
    fun appendTimeIcon(
        sb: SpannableStringBuilder,
        icon: Int,
        sizeDp: Float = -1f,
        translateYDp: Float = 0f,
        align: Int = ColoredImageSpan.ALIGN_DEFAULT,
        overrideColor: Int = 0,
    ) = ChatMessageMetadata.appendTimeIcon(sb, icon, sizeDp, translateYDp, align, overrideColor)

    @JvmStatic
    fun forwardToSavedMessages(fragment: BaseFragment, messages: ArrayList<MessageObject>) {
        if (messages.isEmpty()) return
        val selfId = UserConfig.getInstance(fragment.currentAccount).clientUserId
        SendMessagesHelper.getInstance(fragment.currentAccount)
            .sendMessage(messages, selfId, false, false, true, 0, 0L)
        if (fragment is ChatActivity) {
            fragment.createUndoView()
            fragment.undoView.showWithAction(selfId, UndoView.ACTION_FWD_MESSAGES, messages.size)
        } else {
            BulletinFactory.createForwardedBulletin(
                fragment.context, fragment, null, 1, selfId, messages.size,
                fragment.getThemedColor(Theme.key_undo_background),
                fragment.getThemedColor(Theme.key_undo_infoColor),
                Bulletin.DURATION_SHORT,
            ).show()
        }
    }

    private fun removeWallpaperKey(currentAccount: Int, dialogId: Long) = "remove_wallpaper:$currentAccount:$dialogId"
    private fun removeThemeKey(currentAccount: Int, dialogId: Long) = "remove_theme:$currentAccount:$dialogId"

    private fun toggleDialogBool(key: String): Boolean {
        val new = !InuConfig.prefs.getBoolean(key, false)
        InuConfig.prefs.edit { if (new) putBoolean(key, true) else remove(key) }
        return new
    }

    @JvmStatic
    fun shouldRemoveWallpaper(currentAccount: Int, dialogId: Long): Boolean =
        InuConfig.DISABLE_CHAT_BACKGROUNDS.value || InuConfig.prefs.getBoolean(removeWallpaperKey(currentAccount, dialogId), false)

    @JvmStatic
    fun toggleRemoveWallpaper(currentAccount: Int, dialogId: Long): Boolean =
        toggleDialogBool(removeWallpaperKey(currentAccount, dialogId))

    @JvmStatic
    fun isRemoveWallpaperSetForDialog(currentAccount: Int, dialogId: Long): Boolean =
        InuConfig.prefs.getBoolean(removeWallpaperKey(currentAccount, dialogId), false)

    @JvmStatic
    fun shouldRemoveTheme(currentAccount: Int, dialogId: Long): Boolean =
        InuConfig.DISABLE_CHAT_THEMES.value || InuConfig.prefs.getBoolean(removeThemeKey(currentAccount, dialogId), false)

    @JvmStatic
    fun toggleRemoveTheme(currentAccount: Int, dialogId: Long): Boolean =
        toggleDialogBool(removeThemeKey(currentAccount, dialogId))

    @JvmStatic
    fun isRemoveThemeSetForDialog(currentAccount: Int, dialogId: Long): Boolean =
        InuConfig.prefs.getBoolean(removeThemeKey(currentAccount, dialogId), false)

    @JvmStatic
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
    ) = ChatMessageMenuHelper.finalizeMessageMenu(
        items, options, icons, activity, selectedObject, selectedObjectGroup, dialogId, noforwards, allowSendActions,
    )

    // #if PLUGINS
    @JvmStatic
    fun bindMenuCell(cell: ActionBarMenuSubItem, option: Int) =
        ChatMessageMenuHelper.bindMenuCell(cell, option)

    @JvmStatic
    fun gateMessageMenu(showMenu: Runnable): Runnable =
        ChatMessageMenuHelper.gateMessageMenu(showMenu)
    // #endif

    @JvmStatic
    fun extractBottomMenu(
        items: ArrayList<CharSequence>,
        options: ArrayList<Int>,
        icons: ArrayList<Int>,
    ): ArrayList<IntArray> = ChatMessageMenuLayout.extractBottomMenu(items, options, icons)

    @JvmStatic
    fun addBottomRegion(
        activity: ChatActivity,
        popupLayout: ActionBarPopupWindow.ActionBarPopupWindowLayout,
        context: Context,
        resourcesProvider: Theme.ResourcesProvider?,
        bottom: List<IntArray>,
        viewsAdder: Runnable?,
        selectedObject: MessageObject?,
        selectedObjectGroup: MessageObject.GroupedMessages?,
    ): Boolean = ChatMessageMenuLayout.addBottomRegion(
        activity, popupLayout, context, resourcesProvider, bottom, viewsAdder, selectedObject, selectedObjectGroup,
    )

    @JvmStatic
    fun moveQuickRowToTop() = ChatMessageMenuLayout.moveQuickRowToTop()

    @JvmStatic
    fun addTopRow(
        activity: ChatActivity,
        popupLayout: ActionBarPopupWindow.ActionBarPopupWindowLayout,
        context: Context,
        resourcesProvider: Theme.ResourcesProvider?,
        bottom: List<IntArray>,
        selectedObject: MessageObject?,
        selectedObjectGroup: MessageObject.GroupedMessages?,
    ) = ChatMessageMenuLayout.addTopRow(
        activity, popupLayout, context, resourcesProvider, bottom, selectedObject, selectedObjectGroup,
    )

    @JvmStatic
    fun processMenuOption(
        option: Int,
        activity: ChatActivity,
        selectedObject: MessageObject,
        selectedObjectGroup: MessageObject.GroupedMessages?,
    ): Boolean = ChatMessageMenuHelper.processMenuOption(option, activity, selectedObject, selectedObjectGroup)

    @JvmStatic
    fun autoSaveOneTime(activity: ChatActivity, message: MessageObject) =
        ChatResendHelper.autoSaveOneTime(activity, message)

    @JvmStatic
    fun openInNewChat(activity: ChatActivity, dialogId: Long, messageId: Int) {
        val args = Bundle()
        if (dialogId > 0) {
            args.putLong("user_id", dialogId)
        } else {
            args.putLong("chat_id", -dialogId)
        }
        args.putInt("message_id", messageId)
        args.putBoolean("need_remove_previous_same_chat_activity", false)
        activity.presentFragment(ChatActivity(args))
    }

    @JvmStatic
    fun maybeConfirmReaction(
        fragment: ChatActivity,
        cell: View?,
        message: MessageObject,
        reactionsLayout: ReactionsContainerLayout?,
        fromView: View?,
        x: Float,
        y: Float,
        visibleReaction: ReactionsLayoutInBubble.VisibleReaction,
        fromDoubleTap: Boolean,
        bigEmoji: Boolean,
        addToRecent: Boolean,
        withoutAnimation: Boolean,
    ): Boolean {
        if (!InuConfig.CONFIRM_REACTION_NON_MEMBER.value) return false
        if (skipNextReactionConfirm) {
            skipNextReactionConfirm = false
            return false
        }

        val chat = fragment.currentChat ?: return false
        if (ChatObject.isChannelAndNotMegaGroup(chat)) return false
        if (!ChatObject.isNotInChat(chat)) return false
        if (message.hasChosenReaction(visibleReaction)) return false
        if (message.messageOwner?.fwd_from?.channel_post != null && message.messageOwner?.fwd_from?.saved_from_msg_id != null) return false

        AlertDialog.Builder(fragment.context)
            .setTitle(LocaleController.getString(R.string.InuConfirmReactionTitle))
            .setMessage(run {
                val emojiToken = "🐶"
                val emojiText = visibleReaction.emojicon ?: emojiToken
                val raw = LocaleController.formatString(R.string.InuConfirmReactionText, emojiText, chat.title ?: "")
                val text = AndroidUtilities.replaceTags(raw)
                if (visibleReaction.emojicon == null && visibleReaction.documentId != 0L) {
                    val idx = text.toString().indexOf(emojiToken)
                    if (idx >= 0) {
                        text.setSpan(
                            AnimatedEmojiSpan(visibleReaction.documentId, null),
                            idx,
                            idx + emojiToken.length,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                        )
                    }
                }
                text
            })
            .setPositiveButton(LocaleController.getString(R.string.OK)) { _, _ ->
                skipNextReactionConfirm = true
                fragment.selectReaction(
                    cell,
                    message,
                    reactionsLayout,
                    fromView,
                    x,
                    y,
                    visibleReaction,
                    fromDoubleTap,
                    bigEmoji,
                    addToRecent,
                    withoutAnimation,
                )
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
        return true
    }

    @JvmStatic
    fun isEffectivelyInChat(chat: TLRPC.Chat?): Boolean {
        if (chat == null) return false
        if (!ChatObject.isNotInChat(chat)) return true
        if (!InuConfig.SEND_TO_DISCUSS_WITHOUT_JOIN.value) return false
        if (chat.join_to_send) return false
        return chat.megagroup && chat.has_link
    }

    @JvmStatic
    fun shouldForceHideBottomBar(activity: ChatActivity?): Boolean {
        if (activity == null) return false
        if (activity.isReport || ChannelPreviewHelper.isPreview(activity)) return false
        val chatMode = activity.chatMode
        if (chatMode == ChatActivity.MODE_PINNED) return InuConfig.HIDE_BOTTOM_BAR_PINNED.value
        if (chatMode == ChatActivity.inu_MODE_ARCHIVE) return ArchiveChatHistory.buttonText(activity) == null
        // #if PLUGINS
        if (chatMode == ChatActivity.inu_MODE_PLUGIN_HISTORY) return PluginChatHistory.buttonText(activity) == null
        // #endif

        val user = activity.currentUser
        if (user != null && UserObject.isReplyUser(user) && InuConfig.HIDE_BOTTOM_BAR_REPLIES.value) return true

        val chat = activity.currentChat ?: return false
        if (ChatObject.isMonoForum(chat)) return false
        // entiny: don't force-hide in non-forum threads without join_to_send to avoid hiding chat input
        if (activity.isThreadChat && !chat.join_to_send && !ChatObject.isForum(chat)) return false
        val member = ChatObject.isInChat(chat)
        if (
            ChatObject.canSendMessages(chat) &&
            // entiny: stock still shows JOIN bar for non-members unless discuss-without-join applies
            (member || isEffectivelyInChat(chat))
        ) return false

        if (ChatObject.isChannelAndNotMegaGroup(chat)) {
            return if (member) InuConfig.HIDE_BOTTOM_BAR_JOINED.value else InuConfig.HIDE_BOTTOM_BAR_NON_JOINED.value
        }
        return !member && InuConfig.HIDE_BOTTOM_BAR_NON_JOINED_GROUPS.value
    }

    @JvmStatic
    fun maybeHandleFileClick(fragment: BaseFragment, message: MessageObject): Boolean =
        ChatFileClickHelper.maybeHandleFileClick(fragment, message)

    fun getMessageFile(account: Int, message: MessageObject): File? =
        ChatFileClickHelper.getMessageFile(account, message)

    @JvmStatic
    fun maybeHandleRichDocumentClick(document: TLRPC.Document, file: File): Boolean =
        ChatFileClickHelper.maybeHandleRichDocumentClick(document, file)

    @JvmStatic
    fun maybeHandleInlineButtonLongTap(
        activity: ChatActivity,
        cell: ChatMessageCell,
        button: TL_keyboard.KeyboardButtonProto,
    ): Boolean {
        val callback = TLKeyboardHelper.getType(button, TL_keyboard.TL_inlineButtonTypeCallback::class.java)
            ?: return false
        if (activity.parentActivity == null) return false

        val text = button.text ?: ""
        val data = callback.data?.let { String(it, Charsets.UTF_8) } ?: ""
        runCatching {
            cell.performHapticFeedback(
                HapticFeedbackConstants.LONG_PRESS,
                HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
            )
        }
        val items = arrayOf<CharSequence>(
            LocaleController.formatString(R.string.InuCopyButtonText, text),
            LocaleController.getString(R.string.InuCopyCallbackData),
        )
        BottomSheet.Builder(activity.parentActivity, false, activity.themeDelegate).apply {
            setTitle(data)
            setTitleMultipleLines(true)
            setItems(items) { _, which ->
                val (payload, toast) = when (which) {
                    0 -> text to R.string.TextCopied
                    else -> data to R.string.InuCallbackDataCopied
                }
                AndroidUtilities.addToClipboard(payload)
                BulletinFactory.of(activity)
                    .createCopyBulletin(LocaleController.getString(toast))
                    .show()
            }
            activity.showDialog(create())
        }

        return true
    }

    @JvmStatic
    fun maybeHandleMentionLongTap(
        activity: ChatActivity,
        enterView: ChatActivityEnterView?,
        user: TLRPC.User,
        start: Int,
        len: Int,
    ): Boolean {
        if (enterView?.editField == null || user.bot_inline_placeholder != null) return false
        val userId = user.id

        showInputDialog(
            fragment = activity,
            title = LocaleController.getString(R.string.InuMentionInsertTitle),
            initialText = UserObject.getUserName(user),
            selectAll = true,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
        ) { text ->
            if (text.isEmpty()) return@showInputDialog false
            val spannable = SpannableString("$text ")
            spannable.setSpan(
                URLSpanUserMention("$userId", 3),
                0,
                text.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            enterView.replaceWithText(start, len, spannable, false)
            true
        }
        return true
    }

    @JvmStatic
    fun formatForwardHeaderLine(line: CharSequence, messageObject: MessageObject): CharSequence =
        ChatForwardHeaderHelper.formatForwardHeaderLine(line, messageObject)

    @JvmStatic
    fun isCompactForward(messageObject: MessageObject?): Boolean =
        ChatForwardHeaderHelper.isCompactForward(messageObject)

    @JvmStatic
    fun getForwardLineCount(messageObject: MessageObject?): Int =
        ChatForwardHeaderHelper.getForwardLineCount(messageObject)

    @JvmStatic
    fun getCompactForwardPrefixWidth(messageObject: MessageObject?): Int =
        ChatForwardHeaderHelper.getCompactForwardPrefixWidth(messageObject)

    @JvmStatic
    fun maybeCompactForwardLine(name: CharSequence, maxWidth: Int, messageObject: MessageObject): CharSequence =
        ChatForwardHeaderHelper.maybeCompactForwardLine(name, maxWidth, messageObject)

    @JvmStatic
    fun maybeCompactForwardLayouts(layouts: Array<StaticLayout>, width: Int, messageObject: MessageObject) =
        ChatForwardHeaderHelper.maybeCompactForwardLayouts(layouts, width, messageObject)

    @JvmStatic
    fun getCompactForwardHintShift(messageObject: MessageObject?): Int =
        ChatForwardHeaderHelper.getCompactForwardHintShift(messageObject)

    @JvmStatic
    fun getForwardAccessibilityPrefix(messageObject: MessageObject?): String =
        ChatForwardHeaderHelper.getForwardAccessibilityPrefix(messageObject)

    @JvmStatic
    fun shouldHideFadeView(): Boolean = InuConfig.HIDE_FADE_VIEW.value

    @JvmStatic
    fun shouldForceHideBotCommands(activity: ChatActivity?): Boolean {
        if (activity == null) return false
        val chat = activity.currentChat
        val user = activity.currentUser

        if (chat != null && !ChatObject.isChannelAndNotMegaGroup(chat) && InuConfig.HIDE_BOT_SLASH_GROUPS.value) return true
        return user != null && UserObject.isBot(user) && InuConfig.HIDE_BOT_SLASH_BOTS.value
    }

    @JvmStatic
    fun handleCalendarJumpToBeginning(fallback: MessagesStorage.IntCallback, dismiss: Runnable) {
        dismiss.run()
        val activity = LaunchActivity.getLastFragment() as? ChatActivity
        if (activity == null) {
            // entiny: non-ChatActivity callsites ignore date in callback anyway
            fallback.run(0)
            return
        }
        jumpToBeginning(activity)
    }

    @JvmStatic
    fun jumpToBeginning(activity: ChatActivity) {
        if (activity.isThreadChat || activity.isTopic) {
            activity.scrollToMessageId(activity.threadMessageId.toInt(), 0, false, 0, true, 0)
            return
        }
        if (DialogObject.isEncryptedDialog(activity.dialogId)) return
        // entiny: date=1 routes through stock loadMessages-by-date to handle merged dialogs and loading state
        activity.jumpToDate(1)
    }

    @JvmStatic
    fun showChannelBottomDiscuss(chat: TLRPC.Chat?, chatInfo: TLRPC.ChatFull?): Boolean =
        InuConfig.CHANNEL_BOTTOM_DISCUSS.value &&
            chat != null &&
            ChatObject.isChannelAndNotMegaGroup(chat) &&
            !ChatObject.isNotInChat(chat) &&
            chatInfo != null &&
            chatInfo.linked_chat_id != 0L

    @JvmStatic
    fun openChannelBottomDiscuss(activity: ChatActivity, chat: TLRPC.Chat?, chatInfo: TLRPC.ChatFull?): Boolean {
        if (!showChannelBottomDiscuss(chat, chatInfo)) return false
        val args = android.os.Bundle()
        args.putLong("chat_id", chatInfo!!.linked_chat_id)
        activity.presentFragment(ChatActivity(args))
        return true
    }

    @JvmStatic
    fun onFragmentDestroy(activity: ChatActivity) {
        // entiny: cancel in-flight translations and clear per-dialog cooldown state so entries don't grow forever
        desu.inugram.helpers.translate.engine.TranslationQueue.cancel(activity.currentAccount, activity.dialogId, includeDrafts = true)
        desu.inugram.helpers.translate.engine.EntinyTranslate.resetDialog(activity.currentAccount, activity.dialogId)
        ChatActionsHelper.onFragmentDestroy(activity)
        // #if PLUGINS
        ChatMessageMenuHelper.onFragmentDestroy(activity)
        // #endif
        TranslateHelper.resetForDialog(activity.currentAccount, activity.dialogId)
        TypingSpoofHelper.stop(activity.currentAccount, activity.dialogId)
        activity.chatAdapter?.let(BlockedMessagesHelper::releaseVisibleState)
        BlockedMessagesHelper.forgetManual(activity.currentAccount, activity.dialogId)
    }

    @JvmField
    var pendingHideAuthor: Boolean = false

    @JvmField
    var pendingHideCaption: Boolean = false

    @JvmStatic
    fun clearForwardFlags() {
        pendingHideAuthor = false
        pendingHideCaption = false
    }

    @JvmStatic
    fun prepareForward(hideAuthor: Boolean) {
        clearForwardFlags()
        pendingHideAuthor = hideAuthor
    }

    @JvmStatic
    fun applyForwardOptionsToPreview(params: MessagePreviewParams?) {
        if (params == null) return
        if (pendingHideCaption || pendingHideAuthor) params.hideForwardSendersName = true
        if (pendingHideCaption) params.hideCaption = true
        clearForwardFlags()
    }

    @JvmStatic
    fun cycleForwardModeOnBar(activity: ChatActivity): Boolean {
        val params = activity.messagePreviewParams ?: return false
        val messages = params.forwardMessages?.messages ?: return false
        if (messages.isEmpty()) return false

        val nextHideAuthor = !params.hideForwardSendersName || (!params.hideCaption && params.hasCaption)
        val nextHideCaption = params.hideForwardSendersName && !params.hideCaption && params.hasCaption
        params.hideForwardSendersName = nextHideAuthor
        params.hideCaption = nextHideCaption
        activity.showFieldPanelForForward(true, messages)
        return true
    }

    @JvmStatic
    fun forwardBarTitle(params: MessagePreviewParams?, fallback: CharSequence): CharSequence {
        if (params == null) return fallback
        val res = when {
            params.hideForwardSendersName && params.hideCaption -> R.string.InuHiddenSendersAndCaptionDescription
            params.hideCaption -> R.string.InuHiddenCaptionDescription
            params.hideForwardSendersName -> R.string.HiddenSendersNameDescription
            else -> return fallback
        }
        return LocaleController.getString(res)
    }

    @JvmStatic
    fun onMenuOptionClick(
        activity: ChatActivity,
        popupLayout: ActionBarPopupWindow.ActionBarPopupWindowLayout,
        cell: View,
        option: Int,
        message: MessageObject?,
        group: MessageObject.GroupedMessages?,
    ): Boolean = ChatMessageMenuHelper.onMenuOptionClick(activity, popupLayout, cell, option, message, group)

    @JvmStatic
    fun onMenuOptionLongClick(
        activity: ChatActivity,
        popupLayout: ActionBarPopupWindow.ActionBarPopupWindowLayout,
        cell: View,
        options: List<Int>,
        index: Int,
        message: MessageObject?,
        group: MessageObject.GroupedMessages?,
    ): Boolean = ChatMessageMenuHelper.onMenuOptionLongClick(activity, popupLayout, cell, options, index, message, group)

    @JvmStatic
    fun reserveMenuRoomAbove(container: ChatScrimPopupContainerLayout, popupY: Int): Int =
        ChatMessageMenuLayout.reserveMenuRoomAbove(container, popupY)

    @JvmStatic
    fun fitClassicMessageMenu(
        container: ChatScrimPopupContainerLayout,
        popupLayout: ActionBarPopupWindow.ActionBarPopupWindowLayout,
        contentView: SizeNotifierFrameLayout,
        chatListView: View,
        navBarBottom: Int,
        popupY: Int,
        inBubbleMode: Boolean,
        isInsideContainer: Boolean,
    ): Int = ChatMessageMenuLayout.fitClassicMessageMenu(
        container, popupLayout, contentView, chatListView, navBarBottom, popupY, inBubbleMode, isInsideContainer,
    )

    @JvmStatic
    fun shrinkMenuForIme(container: ChatScrimPopupContainerLayout, availHeight: Int) =
        ChatMessageMenuLayout.shrinkMenuForIme(container, availHeight)

    @JvmStatic
    fun maybeHandleEditDoneLongTap(
        fragment: ChatActivity?,
        anchor: View,
        editTextCaption: EditTextCaption?,
        messageObject: MessageObject?,
        groupedMessages: MessageObject.GroupedMessages?,
    ): Boolean {
        if (fragment == null || messageObject == null) return false
        val text = editTextCaption?.text
        if (!messageObject.isMediaEmpty || groupedMessages != null) return false
        if (text.isNullOrEmpty() || !WebPreviewHelper.hasUrl(text)) return false

        ItemOptions.makeOptions(fragment, anchor, false, false, true)
            .forceTop(true)
            .add(R.drawable.msg_retry, LocaleController.getString(R.string.InuRefetchWebPreview)) {
                fragment.inu_refetchWebPreview()
            }
            .show()
        return true
    }

    @JvmStatic
    fun getChatInputTextSize(): Float = ChatInputSizeHelper.clamp(InuConfig.CHAT_INPUT_TEXT_SIZE.value.toFloat())

    @JvmStatic
    fun getDialogsTitle(fragment: BaseFragment?, account: Int): CharSequence {
        val user = UserConfig.getInstance(account).getCurrentUser()
        val baseTitle = when (InuConfig.DIALOGS_TITLE_TEXT.value) {
            InuConfig.DialogsTitleTextItem.USERNAME -> {
                val username = UserObject.getPublicUsername(user)
                if (username.isNullOrEmpty()) getFirstNameOrDefault(user) else "@$username"
            }

            InuConfig.DialogsTitleTextItem.FIRST_NAME -> getFirstNameOrDefault(user)
            InuConfig.DialogsTitleTextItem.CHATS -> LocaleController.getString(R.string.FilterChats)
            InuConfig.DialogsTitleTextItem.FOLDER -> folderTitleOf(fragment)
                ?: LocaleController.getString(R.string.AppName)
            InuConfig.DialogsTitleTextItem.CUSTOM -> InuConfig.DIALOGS_TITLE_TEXT_CUSTOM_TEXT.value.ifBlank {
                LocaleController.getString(R.string.AppName)
            }

            else -> LocaleController.getString(R.string.AppName)
        }
        if (GhostHelper.isHidingActivity() && !InuConfig.GHOST_HIDE_APP_BAR_ICON.value) {
            val ssb = SpannableStringBuilder("  ").append(baseTitle)
            val span = ColoredImageSpan(R.drawable.inu_ghost_filled, ColoredImageSpan.ALIGN_CENTER).apply {
                setSize(AndroidUtilities.dp(20f))
                setTranslateX(AndroidUtilities.dp(-2f).toFloat())
                setOverrideColor(Theme.getColor(Theme.key_actionBarDefaultSubtitle))
            }
            ssb.setSpan(span, 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            return ssb
        }
        return baseTitle
    }

    @JvmStatic
    fun overridesStoriesTitle(): Boolean =
        InuConfig.DIALOGS_TITLE_TEXT.value != InuConfig.DialogsTitleTextItem.ENTINYGRAM && !ParanoiaHelper.isDisguised()

    // entiny: read the settled page live — a cached title goes stale on folder rename
    private fun folderTitleOf(fragment: BaseFragment?): CharSequence? {
        val filter = (fragment as? DialogsActivity)?.inu_getCurrentFilter() ?: return null
        return if (filter.isDefault) null else FolderHelper.getTabInfo(filter).first
    }

    @JvmStatic
    fun sanitizeMessageText(text: String): String {
        var out: CharArray? = null
        var allowMarks = false
        var marks = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val width = Character.charCount(cp)
            val type = Character.getType(cp).toByte()
            // entiny: marks of real scripts (Burmese, Arabic, Tibetan) stack past two, so only generic diacritics count
            val isMark = width == 1 && ZalgoFilter.isCombining(cp.toChar())
            val drop = if (isMark) !allowMarks || ++marks > 2 else cp == 0x2066 || cp == 0x2067
            if (!isMark) marks = 0
            allowMarks = !drop && (isMark || cp > 32 && !Character.isWhitespace(cp) && type != Character.CONTROL &&
                type != Character.FORMAT && type != Character.PRIVATE_USE && type != Character.SURROGATE && type != Character.UNASSIGNED)
            if (drop) {
                if (out == null) out = text.toCharArray()
                out.fill('\u200C', i, i + width)
            }
            i += width
        }
        return if (out == null) text else String(out)
    }

    @JvmStatic
    fun hideServicePaints(fragment: ChatActivity): IntArray {
        val paints = getServicePaints(fragment)
        return IntArray(paints.size) { i -> paints[i].alpha.also { paints[i].alpha = 0 } }
    }

    @JvmStatic
    fun restoreServicePaints(fragment: ChatActivity, alphas: IntArray?) {
        alphas ?: return
        getServicePaints(fragment).forEachIndexed { i, paint -> paint.alpha = alphas[i] }
    }

    // entiny: draw directly instead of render node because the node can re-record outside parent drawChild
    @JvmStatic
    fun drawScrimChildCopy(canvas: Canvas, child: View) {
        val count = canvas.save()
        canvas.translate(child.left.toFloat(), child.top.toFloat())
        canvas.concat(child.matrix)
        if (child.alpha < 1f) {
            canvas.saveLayerAlpha(0f, 0f, child.width.toFloat(), child.height.toFloat(), (255 * child.alpha).toInt())
        }
        child.draw(canvas)
        canvas.restoreToCount(count)
    }

    private fun getServicePaints(fragment: ChatActivity): Array<Paint> = arrayOf(
        fragment.getThemedPaint(Theme.key_paint_chatActionBackground),
        fragment.getThemedPaint(Theme.key_paint_chatActionBackgroundSelected),
        fragment.getThemedPaint(Theme.key_paint_chatActionBackgroundDarken),
    )

    private fun getFirstNameOrDefault(user: TLRPC.User?): String {
        if (user == null) return LocaleController.getString(R.string.AppName)
        val name = UserObject.getFirstName(user)
        return if (name.isNullOrBlank()) LocaleController.getString(R.string.AppName) else name
    }
}
