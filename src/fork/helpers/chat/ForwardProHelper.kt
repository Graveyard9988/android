package desu.inugram.helpers.chat

import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.util.Patterns
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.collection.LongSparseArray
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.helpers.archive.BurnHelper
import desu.inugram.helpers.dialogs.FolderHelper
import desu.inugram.helpers.feed.FeedMessageUtils
import desu.inugram.helpers.menu.ForwardProButtonsConfig
import desu.inugram.helpers.restrictions.ForwardTransfers
import desu.inugram.helpers.restrictions.RestrictedFeaturesHelper
import desu.inugram.helpers.security.PasscodeHelper
import desu.inugram.helpers.vibration.VibrationHelper
import desu.inugram.ui.MessageEditorFragment
import org.telegram.messenger.AccountInstance
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.tgnet.SerializedData
import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.*
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.AccountSelectCell
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.AlertsCreator
import org.telegram.ui.Components.AvatarDrawable
import org.telegram.ui.Components.BackupImageView
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.ShareAlert
import org.telegram.ui.Components.TextStyleSpan
import org.telegram.ui.Components.URLSpanReplacement
import org.telegram.ui.iv.RichEditor

object ForwardProHelper {
    enum class Entry(val setting: InuConfig.BoolItem) {
        SIDE(InuConfig.FORWARD_PRO_ENABLED),
        MENU(InuConfig.FORWARD_PRO_MENU),
        SELECTION_BOTTOM(InuConfig.FORWARD_PRO_SELECTION_BOTTOM),
        SELECTION_TOP(InuConfig.FORWARD_PRO_SELECTION_TOP),
        PROFILE(InuConfig.FORWARD_PRO_PROFILE),
        SEARCH(InuConfig.FORWARD_PRO_SEARCH),
    }

    private fun unrestricted(controller: MessagesController, user: TLGen_User): Boolean {
        if (user.min || user.deleted || user.contact_require_premium || user.send_paid_messages_stars != 0L) return false
        if (controller.blockePeers.indexOfKey(user.id) >= 0) return false
        val full = controller.getUserFull(user.id)
        if (full != null && (full.blocked || full.contact_require_premium || full.send_paid_messages_stars != 0L)) return false
        val requirement = controller.isUserContactBlocked(user.id)
        return !DialogObject.isPremiumBlocked(requirement) && DialogObject.getMessagesStarsPrice(requirement) == 0L
    }

    @JvmStatic
    fun canSchedule(account: Int, did: Long, hasTopic: Boolean): Boolean {
        if (!InuConfig.FORWARD_PRO_ENABLED.value || !InuHooks.isSlotReady(account)) return false
        val controller = MessagesController.getInstance(account)
        if (DialogObject.isEncryptedDialog(did) || controller.isMonoForum(did) || controller.isForum(did) && !hasTopic) return false
        if (controller.getSendPaidMessagesStars(did) > 0) return false
        if (DialogObject.isUserDialog(did)) {
            val user = controller.getUser(did) ?: return false
            return !user.bot && unrestricted(controller, user)
        }
        if (!DialogObject.isChatDialog(did)) return false
        val chat = controller.getChat(-did) ?: return false
        return !chat.min && chat.send_paid_messages_stars == 0L && ChatObject.canWriteToChat(chat)
    }

    @JvmStatic
    fun enabled(entry: Entry) = InuConfig.FORWARD_PRO_ENABLED.value && entry.setting.value

    // entiny: the stock shared media hook passes a fixed false, so its No-Quote entry raises this flag around the call
    @JvmField
    var hideAuthorNext = false

    // entiny: counts opened sheets, so a caller can tell whether its forward went to the sheet or to the classic picker
    @JvmField
    var openCount = 0

    @JvmStatic
    fun open(
        owner: BaseFragment,
        entry: Entry,
        messages: Collection<MessageObject>,
        hideAuthor: Boolean,
        onSend: Runnable?,
    ): Boolean {
        val hide = hideAuthor || hideAuthorNext
        hideAuthorNext = false
        if (!enabled(entry) || messages.isEmpty()) return false
        val controller = owner.messagesController
        val context = owner.context ?: return false
        if (controller.isFrozen || messages.any {
                it.currentAccount != owner.currentAccount || it.id <= 0 || !it.canForwardMessage() ||
                    DialogObject.isEncryptedDialog(it.dialogId) || (it.messageOwner.media?.ttl_seconds ?: 0) != 0 ||
                    (!InuConfig.ALLOW_FORWARD_RESTRICTED.value && RestrictedFeaturesHelper.isSourceNoForwards(controller, it))
            }) return false
        val sources = if (owner is ChatActivity && owner.isFeedSearch()) {
            ArrayList(messages).also { FeedMessageUtils.resolveForForward(owner.currentAccount, it) }
        } else messages
        val units = sources.sortedWith(compareBy<MessageObject>({ it.messageOwner.date }, { it.dialogId }, { it.id }))
            .groupBy { Triple(it.dialogId, it.groupId, if (it.groupId == 0L) it.id else 0) }
        val ordered = ArrayList(units.values.flatten())
        val shown = show(Sheet(owner, ordered, hide, onSend)) != null
        if (shown) openCount++
        return shown
    }

    private fun show(sheet: Sheet): ShareAlert? {
        val owner = sheet.owner
        val context = owner.context ?: return null
        val alert = ShareAlert(
            context, owner as? ChatActivity, sheet.messages, null, null, false,
            null, null, false, false, false, null, owner.resourceProvider, sheet,
        )
        return alert.takeIf { owner.showDialog(it) != null }
    }

    class Sheet(
        val owner: BaseFragment,
        val messages: ArrayList<MessageObject>,
        var hideAuthor: Boolean,
        private val onSend: Runnable?,
        val account: Int = owner.currentAccount,
    ) {
        private val across = account != owner.currentAccount
        private val accounts = (0 until UserConfig.MAX_ACCOUNT_COUNT).filter {
            UserConfig.getInstance(it).isClientActivated && (it == owner.currentAccount || !PasscodeHelper.isAccountHidden(it))
        }.sortedBy { UserConfig.getInstance(it).loginTime }
        private val generation = InuHooks.slotGeneration(account)
        private var sendCommentLast = false
        val commentAfter get() = if (InuConfig.FORWARD_PRO_COMMENT_ORDER.value) sendCommentLast else InuConfig.FORWARD_COMMENT_AFTER.value
        private val edits = HashMap<Int, CharSequence>()
        private val folders = MessagesController.getInstance(account).getDialogFilters().filterNot { it.isDefault || it.locked }
        private val destinations = if (InuConfig.FORWARD_PRO_DESTINATIONS.value) ForwardDestinations(account) else null
        private var tabKey = destinations?.last()?.takeIf { key ->
            destinations != null && key in destinations.tabs || folders.any { key == "folder:${it.id}" }
        } ?: "all"
        private var silent = InuConfig.FORWARD_PRO_SILENT.value && destinations?.saved("silent") == true
        private var hideCaption = InuConfig.FORWARD_PRO_CAPTION.value && destinations?.saved("caption") == true
        private var stripLinks = InuConfig.FORWARD_PRO_LINKS.value && destinations?.saved("links") == true
        init {
            sendCommentLast = destinations?.let {
                if (it.enabled("buttons")) it.enabled("commentLast") else InuConfig.FORWARD_COMMENT_AFTER.value
            } ?: InuConfig.FORWARD_COMMENT_AFTER.value
            if (InuConfig.FORWARD_PRO_SENDER.value && destinations?.saved("sender") == true) hideAuthor = true
        }
        private var refreshEditButton: (() -> Unit)? = null
        private val controller get() = MessagesController.getInstance(account)
        // entiny: a single rich post has no text to edit, so it opens the rich editor and goes out as a copy
        private val richSource = messages.singleOrNull()?.takeIf { it.messageOwner?.rich_message != null }
        private var richEdit: TLGen_RichMessage? = null
        private val canEdit = !across && (richSource != null || messages.any { editable(it) })
        private val accountPrefs = MessagesController.getMainSettings(account)
        private val optionPrefix = "forward_pro_${UserConfig.getInstance(account).clientUserId}_"
        private fun rememberButtons() = InuHooks.isCurrentSlot(account, generation) &&
            UserConfig.selectedAccount == owner.currentAccount && InuConfig.prefs.getBoolean("forward_pro_destinations", false) &&
            accountPrefs.getBoolean(optionPrefix + "buttons", false)
        private fun saveOption(key: String, value: Boolean) {
            if (rememberButtons()) accountPrefs.edit().putBoolean(optionPrefix + key, value).apply()
        }
        private var noPreview = !across && InuConfig.FORWARD_PRO_NO_PREVIEW.value && rememberButtons() &&
            accountPrefs.getBoolean(optionPrefix + "noPreview", false)
        private val singleAlbum = messages.first().groupId != 0L && messages.all { it.groupId == messages.first().groupId }
        private fun canRegroup() = InuConfig.FORWARD_PRO_ALBUM.value && messages.size in 2..10 && messages.all {
            it.dialogId == messages.first().dialogId && editable(it) && !it.isGif && !it.isRoundVideo &&
                (it.messageOwner.media is TLRPC.TL_messageMediaPhoto ||
                    it.messageOwner.media is TLRPC.TL_messageMediaDocument && it.isVideo) &&
                !RestrictedFeaturesHelper.isSourceNoForwards(controller, it)
        }
        private val showAlbum = !across && canRegroup()
        private val albumOption = if (singleAlbum) "separate" else "album"
        private var regroup = showAlbum && rememberButtons() && accountPrefs.getBoolean(optionPrefix + albumOption, false)
        private val hasButtons =
            accounts.size > 1 || showAlbum || InuConfig.FORWARD_PRO_NO_PREVIEW.value && !across ||
            InuConfig.FORWARD_PRO_SENDER.value || InuConfig.FORWARD_PRO_CAPTION.value ||
            InuConfig.FORWARD_PRO_LINKS.value || InuConfig.FORWARD_PRO_SILENT.value ||
            InuConfig.FORWARD_PRO_COMMENT_ORDER.value || InuConfig.FORWARD_PRO_COMMENT_FORMAT.value ||
            InuConfig.FORWARD_PRO_EDIT.value && canEdit
        private val showTabs = destinations != null || folders.isNotEmpty()
        val headerHeight = (if (showTabs) 48 else 0) + (if (hasButtons) 48 else 0)

        fun activeFor(accountId: Int): Boolean =
            accountId == account && owner.currentAccount == UserConfig.selectedAccount &&
                InuHooks.isCurrentSlot(account, generation) && InuConfig.FORWARD_PRO_ENABLED.value

        fun bulkEnabled() = destinations != null && InuConfig.FORWARD_PRO_DESTINATIONS.value

        fun allowsBulkUser(user: TLGen_User) = unrestricted(controller, user)

        fun allowsBulkChat(chat: TLGen_Chat): Boolean =
            !chat.min && chat.send_paid_messages_stars == 0L &&
                messages.all { SendMessagesHelper.canSendMessageToChat(chat, it) == 0 }

        fun controls(alert: ShareAlert, refreshDialogs: Runnable): View {
            val context = alert.context
            val provider = owner.resourceProvider
            val accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText, provider)
            val textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, provider)
            val activeBackground = (accent and 0x00ffffff) or 0x24000000
            val controls = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            if (showTabs) {
                val tabs = row(context, controls)
                fun styleTab(tab: TextView, selected: Boolean) {
                    tab.isSelected = selected
                    tab.setTextColor(if (selected) accent else textColor)
                    tab.background = if (selected) Theme.createRoundRectDrawable(dp(18f), activeBackground) else null
                }
                var selectedTab: TextView? = null
                val refreshTitles = mutableListOf<() -> Unit>()
                fun addTab(key: String, icon: String, name: CharSequence) {
                    val tab = TextView(context).apply {
                        text = destinations?.title(icon, name) ?: name
                        contentDescription = name
                        textSize = 14f
                        gravity = Gravity.CENTER
                        setSingleLine()
                        setPadding(dp(12f), 0, dp(12f), 0)
                        styleTab(this, key == tabKey)
                        if (isSelected) selectedTab = this
                        setOnClickListener {
                            if (tabKey == key || !alert.inu_canChangeForwardTab()) return@setOnClickListener
                            tabKey = key
                            destinations?.remember(key)
                            haptic(this)
                            selectedTab?.let { styleTab(it, false) }
                            selectedTab = this
                            styleTab(this, true)
                            refreshDialogs.run()
                        }
                    }
                    if (destinations != null) refreshTitles.add { tab.text = destinations.title(icon, name) }
                    tabs.addView(tab, if (LocaleController.isRTL) 0 else -1, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 36))
                }
                addTab("all", "💬", getString(R.string.FilterAllChats))
                if (destinations != null) for ((key, pair) in destinations.tabs) addTab(key, pair.first, pair.second)
                for (filter in folders) addTab("folder:${filter.id}", "📁", FolderHelper.getTabInfo(filter).first)
                fun revealSelection() {
                    selectedTab?.let { tab ->
                        tab.post { tab.requestRectangleOnScreen(android.graphics.Rect(0, 0, tab.width, tab.height), true) }
                    }
                }
                revealSelection()
                fun action(label: String, description: String, callback: () -> Unit) {
                    val view = TextView(context).apply {
                        text = label
                        contentDescription = description
                        setTextColor(accent)
                        gravity = Gravity.CENTER
                        textSize = 18f
                        setOnClickListener {
                            if (activeFor(account) && !alert.isDismissed()) {
                                haptic(this)
                                callback()
                            }
                        }
                    }
                    tabs.addView(view, if (LocaleController.isRTL) -1 else 0, LayoutHelper.createLinear(44, 36))
                }
                if (destinations != null) action("☑", destinations.bulkLabel) { alert.inu_toggleForwardTab(destinations.bulkPrompt) }
                if (destinations != null) action("⚙", destinations.settingsLabel) {
                    val hadHistory = destinations.enabled("history")
                    val sendOptions = mapOf(
                        "sender" to hideAuthor, "caption" to hideCaption,
                        "links" to stripLinks, "silent" to silent, "commentLast" to sendCommentLast,
                    )
                    destinations.settings(context, provider, sendOptions, {
                        activeFor(account) && bulkEnabled() && !alert.isDismissed()
                    }) {
                        refreshTitles.forEach { it() }
                        revealSelection()
                        destinations.remember(tabKey)
                        if (tabKey == "recent" && hadHistory != destinations.enabled("history") && alert.inu_canChangeForwardTab()) {
                            refreshDialogs.run()
                        }
                    }
                }
            }
            if (!hasButtons) return controls
            val buttons = row(context, controls)
            var refreshPreview: (() -> Unit)? = null
            fun button(
                visible: Boolean,
                label: Int,
                icon: Int,
                active: () -> Boolean,
                toggle: () -> Unit,
            ): (() -> Unit)? {
                if (!visible) return null
                val glyph = context.getDrawable(icon)?.mutate()?.apply {
                    setBounds(0, 0, dp(20f), dp(20f))
                }
                val button = TextView(context).apply {
                    text = getString(label)
                    textSize = 14f
                    gravity = Gravity.CENTER
                    setSingleLine()
                    includeFontPadding = false
                    setPadding(dp(12f), 0, dp(12f), 0)
                    compoundDrawablePadding = dp(6f)
                    if (LocaleController.isRTL) setCompoundDrawables(null, null, glyph, null)
                    else setCompoundDrawables(glyph, null, null, null)
                }
                val refreshState = {
                    if (label == R.string.InuForwardProNoPreview) {
                        button.isEnabled = !stripLinks
                        button.alpha = if (stripLinks) 0.45f else 1f
                    }
                    button.isSelected = active()
                    val color = if (button.isSelected) accent else textColor
                    glyph?.setTint(color)
                    button.setTextColor(color)
                    val fill = if (button.isSelected) activeBackground else ((textColor and 0x00ffffff) or 0x10000000)
                    button.background = Theme.createRoundRectDrawable(dp(18f), fill)
                }
                button.setOnClickListener {
                    if (!activeFor(account) || alert.isDismissed()) return@setOnClickListener
                    haptic(button)
                    toggle()
                    if (label == R.string.InuForwardProLinks) refreshPreview?.invoke()
                    refreshState()
                }
                refreshState()
                buttons.addView(button, if (LocaleController.isRTL) 0 else -1, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 36, 3f, 0f, 3f, 0f))
                return refreshState
            }

            for (entry in InuConfig.FORWARD_PRO_BUTTONS.value) {
                when (entry.item) {
                    ForwardProButtonsConfig.Item.SENDER -> {
                        button(InuConfig.FORWARD_PRO_SENDER.value, R.string.InuForwardWithoutAuthor, R.drawable.msg_contact, { hideAuthor }) { hideAuthor = !hideAuthor; destinations?.save("sender", hideAuthor) }
                    }
                    ForwardProButtonsConfig.Item.CAPTION -> {
                        button(InuConfig.FORWARD_PRO_CAPTION.value, R.string.InuForwardWithoutCaption, R.drawable.msg_photos, { hideCaption }) { hideCaption = !hideCaption; destinations?.save("caption", hideCaption) }
                    }
                    ForwardProButtonsConfig.Item.EDIT -> {
                        refreshEditButton = button(InuConfig.FORWARD_PRO_EDIT.value && canEdit, R.string.Edit, R.drawable.msg_edit, { edits.isNotEmpty() || richEdit != null }) { edit(alert) }
                    }
                    ForwardProButtonsConfig.Item.ACCOUNT -> {
                        if (accounts.size > 1) {
                            buttons.addView(accountChip(alert, textColor), if (LocaleController.isRTL) 0 else -1, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 36, 3f, 0f, 3f, 0f))
                        }
                    }
                    ForwardProButtonsConfig.Item.LINKS -> {
                        button(InuConfig.FORWARD_PRO_LINKS.value && !across, R.string.InuForwardProLinks, R.drawable.msg_link, { stripLinks }) { stripLinks = !stripLinks; destinations?.save("links", stripLinks) }
                    }
                    ForwardProButtonsConfig.Item.NO_PREVIEW -> {
                        refreshPreview = button(InuConfig.FORWARD_PRO_NO_PREVIEW.value && !across, R.string.InuForwardProNoPreview, R.drawable.msg_link, { noPreview }) {
                            noPreview = !noPreview
                            saveOption("noPreview", noPreview)
                        }
                    }
                    ForwardProButtonsConfig.Item.ALBUM -> {
                        button(showAlbum, if (singleAlbum) R.string.InuForwardProSeparate else R.string.InuForwardProAlbum,
                            R.drawable.msg_photos, { regroup }) { regroup = !regroup; saveOption(albumOption, regroup) }
                    }
                    ForwardProButtonsConfig.Item.SILENT -> {
                        button(InuConfig.FORWARD_PRO_SILENT.value, R.string.InuForwardProSilent, R.drawable.msg_mute, { silent }) { silent = !silent; destinations?.save("silent", silent) }
                    }
                    ForwardProButtonsConfig.Item.COMMENT_ORDER -> {
                        button(InuConfig.FORWARD_PRO_COMMENT_ORDER.value, R.string.InuForwardProCommentLast, R.drawable.msg_forward, { commentAfter }) {
                            sendCommentLast = !commentAfter
                            destinations?.save("commentLast", sendCommentLast)
                        }
                    }
                    ForwardProButtonsConfig.Item.COMMENT_FORMAT -> {
                        button(InuConfig.FORWARD_PRO_COMMENT_FORMAT.value, R.string.InuForwardProCommentFormat, R.drawable.msg_text_outlined, { false }) {
                            formatComment(alert)
                        }
                    }
                }
            }
            return controls
        }

        private fun accountChip(alert: ShareAlert, textColor: Int): View {
            val context = alert.context
            val user = UserConfig.getInstance(account).currentUser
            val chip = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6f), 0, dp(12f), 0)
                background = Theme.createRoundRectDrawable(dp(18f), (textColor and 0x00ffffff) or 0x10000000)
            }
            val avatar = BackupImageView(context).apply {
                setRoundRadius(dp(12f))
                imageReceiver.currentAccount = account
                setForUserOrChat(user, AvatarDrawable().apply { setInfo(account, user) })
            }
            val name = TextView(context).apply {
                text = UserObject.getFirstName(user)
                textSize = 14f
                setTextColor(textColor)
                setSingleLine()
                maxWidth = dp(120f)
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
            }
            chip.addView(avatar, LayoutHelper.createLinear(24, 24, 0f, 0f, 6f, 0f))
            chip.addView(name, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
            chip.setOnClickListener {
                haptic(chip)
                val container = alert.getContainerView() ?: return@setOnClickListener
                val options = ItemOptions.makeOptions(container, owner.resourceProvider, chip)
                for (target in accounts) {
                    val cell = AccountSelectCell(context, false)
                    cell.setAccount(target, false)
                    cell.setOnClickListener {
                        options.dismiss()
                        if (target != account) switchAccount(alert, target)
                    }
                    options.addView(cell, LinearLayout.LayoutParams(dp(230f), dp(48f)))
                }
                options.show()
            }
            return chip
        }

        private fun switchAccount(alert: ShareAlert, target: Int) {
            if (!InuHooks.isSlotReady(target) || !InuHooks.isCurrentSlot(account, generation)) return
            val next = Sheet(owner, messages, hideAuthor, onSend, target)
            next.hideAuthor = hideAuthor
            next.noPreview = noPreview && target == owner.currentAccount
            next.regroup = regroup && next.showAlbum
            next.sendCommentLast = sendCommentLast
            next.silent = silent
            next.hideCaption = hideCaption
            next.stripLinks = stripLinks
            next.edits.putAll(edits)
            next.richEdit = richEdit
            val comment = alert.inu_commentEditor()?.text?.let { SpannableStringBuilder(it) }
            alert.dismiss()
            show(next)?.inu_commentEditor()?.setText(comment)
        }

        private fun formatComment(alert: ShareAlert) {
            val field = alert.inu_commentEditor() ?: return
            val editable = field.text ?: return
            val original = editable.toString()
            if (original.isBlank()) {
                android.widget.Toast.makeText(alert.context, getString(R.string.InuForwardProCommentHint), android.widget.Toast.LENGTH_SHORT).show()
                field.requestFocus()
                return
            }
            val a = field.selectionStart
            val b = field.selectionEnd
            if (a !in 0..original.length || b !in 0..original.length) return
            val selected = a != b
            val start = if (selected) minOf(a, b) else 0
            val end = if (selected) maxOf(a, b) else original.length
            val styles = listOf(
                R.string.Bold to TextStyleSpan.FLAG_STYLE_BOLD,
                R.string.Italic to TextStyleSpan.FLAG_STYLE_ITALIC,
                R.string.Underline to TextStyleSpan.FLAG_STYLE_UNDERLINE,
                R.string.Strike to TextStyleSpan.FLAG_STYLE_STRIKE,
                R.string.Mono to TextStyleSpan.FLAG_STYLE_MONO,
                R.string.Spoiler to TextStyleSpan.FLAG_STYLE_SPOILER,
                R.string.InuForwardProCommentClear to 0,
            )
            AlertDialog.Builder(alert.context, owner.resourceProvider)
                .setTitle(getString(if (selected) R.string.InuForwardProCommentSelection else R.string.InuForwardProCommentWhole))
                .setItems(styles.map { getString(it.first) }.toTypedArray()) { _, index ->
                    if (!alert.isShowing || !field.isAttachedToWindow || field.text !== editable ||
                        editable.toString() != original || !InuConfig.FORWARD_PRO_ENABLED.value ||
                        !InuConfig.FORWARD_PRO_COMMENT_FORMAT.value ||
                        !InuHooks.isCurrentSlot(account, generation)) return@setItems
                    val flag = styles.getOrNull(index)?.second ?: return@setItems
                    if (flag == 0) {
                        val mask = styles.fold(0) { bits, style -> bits or style.second }
                        field.removeStyle(mask, start, end)
                    } else {
                        field.setSelection(start, end)
                        field.toggleStyleForSelection(flag)
                    }
                    if (field.text === editable && end <= editable.length) field.setSelection(a, b)
                }
                .show()
        }

        private fun row(context: Context, controls: LinearLayout): LinearLayout {
            val content = LinearLayout(context).apply {
                gravity = LayoutHelper.getAbsoluteGravityStart() or Gravity.CENTER_VERTICAL
                setPadding(dp(8f), 0, dp(8f), 0)
            }
            val scroll = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                isFillViewport = true
                addView(content)
                if (LocaleController.isRTL) post { scrollTo(content.width - width, 0) }
            }
            controls.addView(scroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48))
            return content
        }

        fun filter(dialogs: MutableList<TLGen_Dialog>) {
            val selected = folders.firstOrNull { tabKey == "folder:${it.id}" }
            if (selected == null) {
                destinations?.filter(tabKey, dialogs)
                return
            }
            val instance = AccountInstance.getInstance(account)
            dialogs.retainAll { selected.includesDialog(instance, it.id, it) }
        }

        fun notify(default: Boolean): Boolean = default && !silent

        fun accepted(view: View, ids: LongArray) {
            if (!activeFor(account)) return
            if (bulkEnabled()) runCatching { destinations?.record(ids) }
            onSend?.run()
            haptic(view, HapticFeedbackConstants.LONG_PRESS)
            if (destinations?.enabled("notice") ?: InuConfig.FORWARD_PRO_NOTICE.value) {
                BulletinFactory.of(owner).createSimpleBulletin(R.raw.forward, getString(R.string.InuForwardProQueued))
                    .hideAfterBottomSheet(false)
                    .show()
            }
        }

        private fun haptic(view: View, effect: Int = HapticFeedbackConstants.VIRTUAL_KEY) {
            if ((destinations?.enabled("haptics") ?: InuConfig.FORWARD_PRO_HAPTICS.value) && !VibrationHelper.blocked()) view.performHapticFeedback(effect)
        }

        private fun editRich(alert: ShareAlert, source: MessageObject) {
            val fragment = RichEditor(richEdit ?: source.messageOwner.rich_message)
                .setChatActivity(owner as? ChatActivity)
                .setForwardCopyResult { result ->
                    richEdit = result
                    refreshEditButton?.invoke()
                }
                .setOnEditorClosed {
                    AndroidUtilities.runOnUIThread {
                        if (activeFor(account) &&
                            owner.isLastFragment && owner.parentActivity != null && owner.visibleDialog == null && !alert.isDismissed()) {
                            owner.setVisibleDialog(alert)
                            alert.show()
                        } else {
                            alert.dismiss()
                        }
                    }
                }
            fragment.setCurrentAccount(account)
            owner.setVisibleDialog(null)
            alert.hide()
            if (!owner.presentFragment(fragment)) {
                owner.setVisibleDialog(alert)
                alert.show()
            }
        }

        private fun edit(alert: ShareAlert) {
            richSource?.let { return editRich(alert, it) }
            val items = messages.mapIndexedNotNull { index, message ->
                if (!editable(message)) return@mapIndexedNotNull null
                val original = editorText(message)
                MessageEditorFragment.Item(message, true, original, edits[index] ?: original, hasMedia(message), index)
            }
            if (items.isEmpty()) return
            val fragment = MessageEditorFragment(
                items,
                R.string.InuForwardProEdit,
                compareFormatting = true,
                maxEditorLines = InuConfig.FORWARD_PRO_EDITOR_MAX_LINES.value.coerceIn(3, 24),
            ) { result ->
                if (result != null) {
                    edits.clear()
                    edits.putAll(result)
                    refreshEditButton?.invoke()
                }
                if (activeFor(account) &&
                    owner.isLastFragment && owner.parentActivity != null && owner.visibleDialog == null && !alert.isDismissed()) {
                    owner.setVisibleDialog(alert)
                    alert.show()
                } else {
                    alert.dismiss()
                }
            }
            fragment.setCurrentAccount(account)
            owner.setVisibleDialog(null)
            alert.hide()
            if (!owner.presentFragment(fragment)) {
                owner.setVisibleDialog(alert)
                alert.show()
            }
        }

        fun prepare(comment: CharSequence?): Payload? {
            if (!activeFor(account)) return null
            val note = comment?.let { readContent(it) }
            val stripLinks = stripLinks && !across
            val preparedNote = if (stripLinks && note != null) withoutLinks(note) ?: return invalid() else note
            val richEdited = richSource?.takeUnless { across }?.let { source -> richEdit?.takeUnless { hideCaption && RichCopyHelper.hasRichMedia(source) } }
            if (richSource != null && richEdited != null) {
                if (stripLinks) return invalid()
                return Payload(
                    account, generation, listOf(Batch(arrayListOf(richSource), false, richEdited)), hideAuthor || hideCaption, hideCaption, owner,
                    preparedNote?.takeIf { it.text.isNotBlank() }, !stripLinks && !noPreview,
                )
            }
            if (regroup && !canRegroup()) return invalid()
            val group = when {
                !regroup -> null
                singleAlbum -> 0L
                else -> org.telegram.messenger.Utilities.random.nextLong().let { if (it == 0L) 1L else it }
            }
            val batches = ArrayList<Batch>()
            var index = 0
            while (index < messages.size) {
                val first = messages[index]
                var end = index + 1
                while (first.groupId != 0L && end < messages.size &&
                    messages[end].dialogId == first.dialogId && messages[end].groupId == first.groupId) end++
                var changed = false
                val unit = ArrayList<MessageObject>()
                for (i in index until end) {
                    val source = messages[i]
                    val edit = edits[i]?.takeUnless { across || hideCaption && hasMedia(source) }
                    val dropPreview = noPreview && source.messageOwner.media is TLRPC.TL_messageMediaWebPage
                    if (!regroup && edit == null && !dropPreview && (!stripLinks || hideCaption && hasMedia(source))) {
                        unit.add(source)
                        continue
                    }
                    val original = source.messageOwner
                    if (stripLinks && original.rich_message != null) return invalid()
                    val text = if (edit == null) {
                        Content(original.message.orEmpty(), original.entities ?: ArrayList())
                    } else {
                        readContent(edit)
                    }
                    val content = if (stripLinks && !(hideCaption && hasMedia(source))) withoutLinks(text) ?: return invalid() else text
                    if (!regroup && edit == null && !dropPreview && content == text && !(stripLinks && original.media is TLRPC.TL_messageMediaWebPage)) {
                        unit.add(source)
                        continue
                    }
                    if (!editable(source)) return invalid()
                    val isMedia = hasMedia(source)
                    changed = true
                    if (content.text.isBlank() && !isMedia) continue
                    val limit = if (isMedia) controller.captionMaxLengthLimit else controller.getMaxMessageLength()
                    if (content.text.codePointCount(0, content.text.length) > limit) return invalid()
                    unit.add(copy(source, content, group) ?: return invalid())
                }
                if (unit.isNotEmpty()) {
                    val previous = batches.lastOrNull()
                    if (previous != null && previous.copy == changed) previous.messages.addAll(unit)
                    else batches.add(Batch(unit, changed))
                }
                index = end
            }
            if (batches.isEmpty()) return invalid()
            return Payload(
                account, generation, batches, hideAuthor || hideCaption, hideCaption, owner,
                preparedNote?.takeIf { it.text.isNotBlank() }, !stripLinks && !noPreview,
            )
        }

        private fun readContent(text: CharSequence): Content {
            val holder = arrayOf<CharSequence>(SpannableStringBuilder(text))
            val entities = MediaDataController.getInstance(account).getEntities(holder, true)
            return Content(holder[0].toString(), entities ?: ArrayList())
        }

        private fun invalid(): Payload? {
            val context = owner.parentActivity ?: return null
            AlertDialog.Builder(context, owner.resourceProvider)
                .setTitle(getString(R.string.InuForwardPro))
                .setMessage(getString(R.string.InuForwardProInvalid))
                .setPositiveButton(getString(R.string.OK), null)
                .show()
            return null
        }
    }

    class Batch(val messages: ArrayList<MessageObject>, val copy: Boolean, val rich: TLGen_RichMessage? = null)

    class CopyList(source: Collection<MessageObject>) : ArrayList<MessageObject>(source)

    class Payload(
        private val account: Int,
        private val generation: Long,
        private val batches: List<Batch>,
        private val hideAuthor: Boolean,
        private val hideCaption: Boolean,
        private val owner: BaseFragment,
        val comment: Content?,
        val previewCommentLinks: Boolean,
    ) {
        private val transfers = ForwardTransfers(account, generation)
        private val messages = batches.flatMap { it.messages }
        val hasCopiedAlbum = batches.any { batch ->
            batch.copy && batch.messages.zipWithNext().any { (a, b) ->
                a.groupId != 0L && a.groupId == b.groupId && a.dialogId == b.dialogId
            }
        }
        fun stageEdit(
            did: Long, topic: MessageObject?, notify: Boolean, date: Int, repeat: Int, stars: Long, mono: Long,
        ): Boolean {
            val item = staged
            if (item != null) return item.dialog == did && item.topic === topic && item.notify == notify &&
                item.date == date && item.repeat == repeat && item.stars == stars && item.mono == mono
            return prepareEditedSend(did, topic, notify, date, repeat, stars, mono) != null
        }

        fun needsConversion() = hasRichEdit && !converted

        val count = messages.size
        val across = account != owner.currentAccount
        private val controller get() = MessagesController.getInstance(account)
        val units = messages.map { it.dialogId to it.groupId }.let { groups ->
            groups.count { it.second == 0L } + groups.filter { it.second != 0L }.distinct().size
        }

        private val edited = batches.singleOrNull()?.rich
        val hasRichEdit get() = edited != null
        private var converted = false
        private class Prepared(val dialog: Long, val topic: MessageObject?, val notify: Boolean, val date: Int,
                               val repeat: Int, val stars: Long, val mono: Long, val action: Runnable)
        private var staged: Prepared? = null

        private fun takePrepared(did: Long, topic: MessageObject?, notify: Boolean, date: Int, repeat: Int, stars: Long, mono: Long): Runnable? {
            val item = staged ?: return null
            staged = null
            if (item.dialog != did || item.topic !== topic || item.notify != notify || item.date != date ||
                item.repeat != repeat || item.stars != stars || item.mono != mono || !canSend(did)) return null
            return item.action
        }

        fun confirmConversion(resume: Runnable): Boolean {
            val rich = edited ?: return false
            if (converted || owner.messagesController.richEditorAllowed()) return false
            RichCopyHelper.askToConvert(rich) {
                if (!converted) {
                    converted = true
                    resume.run()
                }
            }
            return true
        }

        fun prepareEditedSend(
            did: Long, topic: MessageObject?, notify: Boolean, date: Int, repeat: Int, stars: Long, mono: Long,
        ): Runnable? {
            val rich = edited ?: return null
            val source = messages.single()
            staged = null
            val action = when {
                converted -> RichCopyHelper.prepareText(account, rich, source, did, topic, notify, date, mono, repeat, stars)
                owner.messagesController.richEditorAllowed() -> RichCopyHelper.prepareRichCopy(account, rich, source, did, topic, notify, date, mono, repeat, stars)
                else -> null
            } ?: return null
            val item = Prepared(did, topic, notify, date, repeat, stars, mono, action)
            staged = item
            return Runnable {
                if (staged === item) takePrepared(did, topic, notify, date, repeat, stars, mono)?.run()
            }
        }

        fun canSend(did: Long): Boolean {
            if (UserConfig.selectedAccount != owner.currentAccount || !InuHooks.isCurrentSlot(account, generation) || !InuConfig.FORWARD_PRO_ENABLED.value) return false
            // entiny: the relay between accounts is a plain server forward, so no copy fallback exists there
            if ((across || !InuConfig.ALLOW_FORWARD_RESTRICTED.value) && messages.any {
                    RestrictedFeaturesHelper.isSourceNoForwards(owner.messagesController, it)
                }) return across && refuse(R.string.ForwardsRestrictedInfoChannel)
            if (across && BurnHelper.hasLocalCopies(messages)) return refuse(R.string.InuForwardProInvalid)
            if (across && controller.isMonoForum(did)) return refuse(R.string.UnknownError)
            if (DialogObject.isUserDialog(did)) return controller.getUser(did) != null
            if (!DialogObject.isChatDialog(did)) return false
            val chat = controller.getChat(-did) ?: return false
            for (message in messages) {
                val error = SendMessagesHelper.canSendMessageToChat(chat, message)
                if (error != 0) {
                    AlertsCreator.showSendMediaAlert(error, owner, owner.resourceProvider)
                    return false
                }
            }
            return true
        }

        private fun refuse(message: Int): Boolean {
            BulletinFactory.global().createErrorBulletin(getString(message)).show()
            return false
        }

        fun sendAcross(
            dialogs: LongSparseArray<TLGen_Dialog>, topics: Map<TLGen_Dialog, TLRPC.TL_forumTopic>,
            prices: Map<Long, Long>?, notify: Boolean, commentAfter: Boolean,
        ): Boolean {
            if (CrossAccountForwardHelper.needsPrivateRelay(owner.currentAccount, account)) {
                return refuse(R.string.InuGhostRelayBlocked)
            }
            val targets = ArrayList<MessagesStorage.TopicKey>()
            val roots = HashMap<Long, MessageObject>()
            for (i in 0 until dialogs.size()) {
                val did = dialogs.keyAt(i)
                if (!canSend(did)) return false
                val topic = topics[dialogs.valueAt(i)]
                if (topic != null) {
                    roots[did] = MessageObject(account, topic.topicStartMessage, false, false).apply { isTopicMainMessage = true }
                }
                targets.add(MessagesStorage.TopicKey.of(did, topic?.id?.toLong() ?: 0L))
            }
            CrossAccountForwardHelper.forward(
                owner.currentAccount, account, messages, targets, prices, comment?.text, hideAuthor, hideCaption,
                notify, 0, 0, comment?.entities, previewCommentLinks, commentAfter, roots,
            )
            return true
        }

        @JvmOverloads
        fun send(
            did: Long, notify: Boolean, topic: MessageObject?, timestamp: Int, stars: Long, mono: Long,
            scheduleDate: Int = 0, repeat: Int = 0,
        ): Int {
            if (hasRichEdit) {
                val action = takePrepared(did, topic, notify, scheduleDate, repeat, stars, mono) ?: return -1
                action.run()
                return 0
            }
            val sender = SendMessagesHelper.getInstance(account)
            val restricted = if (!across && stars == 0L && repeat == 0 &&
                (InuConfig.ALLOW_FORWARD_RESTRICTED.value || BurnHelper.hasLocalCopies(messages))
            ) {
                RestrictedFeaturesHelper.splitRestrictedForward(ArrayList(messages), controller)?.toHashSet()
            } else null
            val order = restricted?.let { transfers.destination(did) }
            for (batch in batches) {
                if (batch.rich != null) return -1
                fun submit(items: ArrayList<MessageObject>, date: Int): Int {
                    val outgoing = if (batch.copy) CopyList(items) else items
                    return sender.sendMessage(outgoing, did, hideAuthor, hideCaption, notify, date, repeat, topic, timestamp, stars, mono, null)
                }
                if (order != null && restricted != null) {
                    val result = order.inOrder(batch.messages, restricted, scheduleDate, ::submit)
                    if (result != 0) return result
                } else {
                    val result = submit(batch.messages, scheduleDate)
                    if (result != 0) {
                        owner.parentActivity?.let { android.widget.Toast.makeText(it, getString(R.string.ErrorOccurred), android.widget.Toast.LENGTH_LONG).show() }
                        return result
                    }
                }
            }
            return 0
        }
    }

    @JvmStatic
    fun sendCopies(
        helper: SendMessagesHelper, account: Int, messages: List<MessageObject>, peer: Long, notify: Boolean,
        scheduleDate: Int, repeat: Int, topic: MessageObject?, mono: Long, hideCaption: Boolean, stars: Long,
    ) {
        RestrictedFeaturesHelper.buildForwardCopyActions(
            helper, account, messages, emptyMap(), peer, notify, scheduleDate, repeat, topic,
            mono, null, hideCaption, stars, byReference = true,
        ).forEach(Runnable::run)
    }

    private fun hasMedia(message: MessageObject): Boolean = when (message.messageOwner.media) {
        null, is TLRPC.TL_messageMediaEmpty, is TLRPC.TL_messageMediaWebPage -> false
        else -> true
    }

    private fun editable(message: MessageObject): Boolean {
        val owner = message.messageOwner
        if (owner !is TLRPC.TL_message || owner.rich_message != null || message.isAnyKindOfSticker || message.isLivePhoto) return false
        return when (val media = owner.media) {
            is TLRPC.TL_messageMediaPhoto -> media.photo is TLRPC.TL_photo
            is TLRPC.TL_messageMediaDocument -> media.document is TLRPC.TL_document
            else -> !hasMedia(message)
        }
    }

    private fun editorText(message: MessageObject): CharSequence {
        val owner = message.messageOwner
        val text = SpannableStringBuilder(owner.message.orEmpty())
        val entities = owner.entities ?: return text
        MediaDataController.addTextStyleRuns(entities, text, text)
        MediaDataController.addAnimatedEmojiSpans(entities, text, null)
        for (entity in entities) {
            if (entity is TLRPC.TL_messageEntityTextUrl && entity.offset >= 0 &&
                entity.length in 1..(text.length - entity.offset)) {
                text.setSpan(URLSpanReplacement(entity.url), entity.offset, entity.offset + entity.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return text
    }

    data class Content(val text: String, val entities: ArrayList<TLRPC.MessageEntity>)

    private fun withoutLinks(content: Content): Content? {
        val text = content.text
        if (text.isEmpty()) return content
        val deleted = BooleanArray(text.length)
        fun mark(start: Int, end: Int) {
            for (i in start.coerceIn(0, text.length) until end.coerceIn(0, text.length)) deleted[i] = true
        }
        for (entity in content.entities) {
            if (entity is TLRPC.TL_messageEntityUrl || entity is TLRPC.TL_messageEntityEmail) {
                mark(entity.offset, entity.offset + entity.length)
            }
        }
        val urls = Patterns.WEB_URL.matcher(text)
        while (urls.find()) mark(urls.start(), urls.end())
        val mail = Patterns.EMAIL_ADDRESS.matcher(text)
        while (mail.find()) mark(mail.start(), mail.end())
        telegramLinks.findAll(text).forEach { mark(it.range.first, it.range.last + 1) }
        val offsets = IntArray(text.length + 1)
        val cleaned = buildString {
            for (i in text.indices) {
                if (!deleted[i]) append(text[i])
                offsets[i + 1] = length
            }
        }
        val entities = ArrayList<TLRPC.MessageEntity>()
        for (entity in content.entities) {
            if (isLink(entity)) continue
            val start = entity.offset.coerceIn(0, text.length)
            val end = (entity.offset + entity.length).coerceIn(start, text.length)
            val length = offsets[end] - offsets[start]
            if (length == 0) continue
            if (offsets[start] == entity.offset && length == entity.length) {
                entities.add(entity)
            } else {
                val data = SerializedData()
                entity.serializeToStream(data)
                val reader = SerializedData(data.toByteArray())
                data.cleanup()
                val copy = TLRPC.MessageEntity.TLdeserialize(reader, reader.readInt32(false), false)
                reader.cleanup()
                if (copy == null) return null
                copy.offset = offsets[start]
                copy.length = length
                entities.add(copy)
            }
        }
        return Content(cleaned, entities)
    }

    private fun isLink(entity: TLRPC.MessageEntity) = when (entity) {
        is TLRPC.TL_messageEntityUrl, is TLRPC.TL_messageEntityTextUrl, is TLRPC.TL_messageEntityEmail,
        is TLRPC.TL_messageEntityMention, is TLRPC.TL_messageEntityMentionName, is TLRPC.TL_inputMessageEntityMentionName,
        is TLRPC.TL_messageEntityBotCommand, is TLRPC.TL_messageEntityHashtag, is TLRPC.TL_messageEntityCashtag,
        is TLRPC.TL_messageEntityPhone, is TLRPC.TL_messageEntityBankCard -> true
        else -> false
    }

    private val telegramLinks = Regex("""(?i)(?:tg://|mailto:)[^\s<>"']*[^\s<>"'.,;:!?)\]}]""")

    private fun copy(source: MessageObject, content: Content, group: Long?): MessageObject? {
        val original = source.messageOwner
        val data = SerializedData()
        original.serializeToStream(data)
        val reader = SerializedData(data.toByteArray())
        data.cleanup()
        val message = TLRPC.Message.TLdeserialize(reader, reader.readInt32(false), false)
        reader.cleanup()
        if (message == null) return null
        message.message = content.text
        message.entities = content.entities
        message.dialog_id = source.dialogId
        message.attachPath = original.attachPath
        if (group != null) {
            message.grouped_id = group
            message.flags = if (group == 0L) message.flags and 131072.inv() else message.flags or 131072
        }
        if (message.media is TLRPC.TL_messageMediaWebPage) {
            message.media = null
            message.flags = message.flags and 512.inv()
        }
        return MessageObject(source.currentAccount, message, false, false)
    }
}
