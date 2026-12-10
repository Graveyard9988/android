package desu.inugram.helpers.chat

import android.content.Context
import android.content.res.ColorStateList
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.util.Patterns
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.helpers.restrictions.RestrictedFeaturesHelper
import desu.inugram.helpers.vibration.VibrationHelper
import desu.inugram.ui.MessageEditorFragment
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.tgnet.SerializedData
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.AlertsCreator
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.ShareAlert
import org.telegram.ui.Components.URLSpanReplacement

object ForwardProHelper {
    enum class Entry(val setting: InuConfig.BoolItem) {
        MENU(InuConfig.FORWARD_PRO_MENU),
        SELECTION_BOTTOM(InuConfig.FORWARD_PRO_SELECTION_BOTTOM),
        SELECTION_TOP(InuConfig.FORWARD_PRO_SELECTION_TOP),
        PROFILE(InuConfig.FORWARD_PRO_PROFILE),
        SEARCH(InuConfig.FORWARD_PRO_SEARCH),
    }

    @JvmStatic
    fun enabled(entry: Entry) = InuConfig.FORWARD_PRO_ENABLED.value && entry.setting.value

    @JvmStatic
    fun open(
        owner: BaseFragment,
        entry: Entry,
        messages: Collection<MessageObject>,
        hideAuthor: Boolean,
        onSend: Runnable?,
    ): Boolean {
        if (!enabled(entry) || messages.isEmpty()) return false
        val controller = owner.messagesController
        val context = owner.context ?: return false
        if (controller.isFrozen || messages.any {
                it.currentAccount != owner.currentAccount || it.id <= 0 || !it.canForwardMessage() ||
                    DialogObject.isEncryptedDialog(it.dialogId) || (it.messageOwner.media?.ttl_seconds ?: 0) != 0 ||
                    (!InuConfig.ALLOW_FORWARD_RESTRICTED.value && RestrictedFeaturesHelper.isSourceNoForwards(controller, it))
            }) return false
        val units = messages.sortedWith(compareBy<MessageObject>({ it.messageOwner.date }, { it.dialogId }, { it.id }))
            .groupBy { Triple(it.dialogId, it.groupId, if (it.groupId == 0L) it.id else 0) }
        val ordered = ArrayList(units.values.flatten())
        val state = Sheet(owner, ordered, hideAuthor, onSend)
        val alert = ShareAlert(
            context, owner as? ChatActivity, ordered, null, null, false,
            null, null, false, false, false, null, owner.resourceProvider, state,
        )
        return owner.showDialog(alert) != null
    }

    private enum class Category(val title: Int) {
        RECENT(R.string.InuForwardProRecent),
        PEOPLE(R.string.InuForwardProPeople),
        GROUPS(R.string.InuForwardProGroups),
        CHANNELS(R.string.InuForwardProChannels),
        BOTS(R.string.InuForwardProBots),
    }

    class Sheet(
        val owner: BaseFragment,
        private val messages: ArrayList<MessageObject>,
        var hideAuthor: Boolean,
        private val onSend: Runnable?,
    ) {
        val account = owner.currentAccount
        private val generation = InuHooks.slotGeneration(account)
        private val edits = HashMap<Int, CharSequence>()
        private val refreshers = ArrayList<() -> Unit>()
        private var category = Category.RECENT
        private var silent = false
        private var hideCaption = false
        private var stripLinks = false
        private val controller get() = owner.messagesController
        private val canEdit = messages.any { editable(it) }
        val headerHeight = if (
            InuConfig.FORWARD_PRO_SENDER.value || InuConfig.FORWARD_PRO_CAPTION.value ||
            InuConfig.FORWARD_PRO_LINKS.value || InuConfig.FORWARD_PRO_SILENT.value ||
            InuConfig.FORWARD_PRO_EDIT.value && canEdit
        ) 96 else 48

        fun controls(alert: ShareAlert, refreshDialogs: Runnable): View {
            val context = alert.context
            val provider = owner.resourceProvider
            val accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText, provider)
            val textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, provider)
            val activeBackground = (accent and 0x00ffffff) or 0x24000000
            val controls = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val tabs = row(context, controls)
            val tabViews = LinkedHashMap<Category, TextView>()
            for (tab in Category.entries) {
                val view = TextView(context).apply {
                    text = getString(tab.title)
                    textSize = 14f
                    gravity = Gravity.CENTER
                    setPadding(dp(12f), 0, dp(12f), 0)
                    background = Theme.createRoundRectDrawable(dp(18f), activeBackground)
                    setOnClickListener {
                        if (category != tab) {
                            category = tab
                            haptic(this)
                            for ((key, label) in tabViews) {
                                label.isSelected = key == tab
                                label.setTextColor(if (label.isSelected) accent else textColor)
                                label.background.alpha = if (label.isSelected) 255 else 0
                            }
                            refreshDialogs.run()
                        }
                    }
                    isSelected = tab == category
                    setTextColor(if (isSelected) accent else textColor)
                    background.alpha = if (isSelected) 255 else 0
                }
                tabViews[tab] = view
                tabs.addView(view, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 36))
            }
            if (headerHeight == 48) return controls
            refreshers.clear()
            val buttons = row(context, controls)
            fun button(
                visible: Boolean,
                label: Int,
                icon: Int,
                active: () -> Boolean,
                toggle: () -> Unit,
            ) {
                if (!visible) return
                val button = ImageButton(context)
                // entiny: also run after the editor returns, since Edit changes its state only then
                val refresh = {
                    button.isSelected = active()
                    button.imageTintList = ColorStateList.valueOf(if (button.isSelected) accent else textColor)
                    button.background = Theme.createCircleDrawable(dp(40f), if (button.isSelected) activeBackground else 0)
                }
                button.apply {
                    contentDescription = getString(label)
                    setImageResource(icon)
                    scaleType = android.widget.ImageView.ScaleType.CENTER
                    setOnClickListener {
                        haptic(this)
                        toggle()
                        refresh()
                    }
                }
                refresh()
                refreshers.add(refresh)
                buttons.addView(button, LayoutHelper.createLinear(48, 48))
            }
            button(InuConfig.FORWARD_PRO_SENDER.value, R.string.InuForwardProSender, R.drawable.msg_contact, { hideAuthor }) { hideAuthor = !hideAuthor }
            button(InuConfig.FORWARD_PRO_CAPTION.value, R.string.InuForwardProCaption, R.drawable.msg_photos, { hideCaption }) { hideCaption = !hideCaption }
            button(InuConfig.FORWARD_PRO_EDIT.value && canEdit, R.string.InuForwardProEdit, R.drawable.msg_edit, { edits.isNotEmpty() }) { edit(alert) }
            button(InuConfig.FORWARD_PRO_LINKS.value, R.string.InuForwardProLinks, R.drawable.msg_link, { stripLinks }) { stripLinks = !stripLinks }
            button(InuConfig.FORWARD_PRO_SILENT.value, R.string.InuForwardProSilent, R.drawable.msg_mute, { silent }) { silent = !silent }
            return controls
        }

        private fun row(context: Context, controls: LinearLayout): LinearLayout {
            val content = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8f), 0, dp(8f), 0)
            }
            val scroll = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(content)
            }
            controls.addView(scroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48))
            return content
        }

        fun filter(dialogs: MutableList<TLRPC.Dialog>) {
            when (category) {
                Category.RECENT -> dialogs.sortByDescending { it.last_message_date }
                Category.PEOPLE -> dialogs.retainAll { DialogObject.isUserDialog(it.id) && controller.getUser(it.id)?.bot == false }
                Category.BOTS -> dialogs.retainAll { DialogObject.isUserDialog(it.id) && controller.getUser(it.id)?.bot == true }
                Category.GROUPS -> dialogs.retainAll { DialogObject.isChatDialog(it.id) && controller.getChat(-it.id)?.let { chat -> !ChatObject.isChannel(chat) || chat.megagroup } == true }
                Category.CHANNELS -> dialogs.retainAll { DialogObject.isChatDialog(it.id) && controller.getChat(-it.id)?.let { chat -> ChatObject.isChannel(chat) && !chat.megagroup } == true }
            }
        }

        fun notify(default: Boolean): Boolean = default && !silent

        fun accepted(view: View) {
            onSend?.run()
            haptic(view, HapticFeedbackConstants.LONG_PRESS)
            if (InuConfig.FORWARD_PRO_NOTICE.value) {
                Toast.makeText(view.context, getString(R.string.InuForwardProQueued), Toast.LENGTH_SHORT).show()
            }
        }

        private fun haptic(view: View, effect: Int = HapticFeedbackConstants.VIRTUAL_KEY) {
            if (InuConfig.FORWARD_PRO_HAPTICS.value && !VibrationHelper.blocked()) view.performHapticFeedback(effect)
        }

        private fun edit(alert: ShareAlert) {
            val items = messages.mapIndexedNotNull { index, message ->
                if (!editable(message)) return@mapIndexedNotNull null
                val original = editorText(message)
                MessageEditorFragment.Item(message, true, original, edits[index] ?: original, hasMedia(message), index)
            }
            if (items.isEmpty()) return
            val fragment = MessageEditorFragment(items, R.string.InuForwardProEdit, compareFormatting = true) { result ->
                if (result != null) {
                    edits.clear()
                    edits.putAll(result)
                    refreshers.forEach { it() }
                }
                AndroidUtilities.runOnUIThread {
                    if (InuHooks.isCurrentSlot(account, generation) && InuConfig.FORWARD_PRO_ENABLED.value &&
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

        fun prepare(comment: CharSequence?): Payload? {
            if (!InuHooks.isCurrentSlot(account, generation) || !InuConfig.FORWARD_PRO_ENABLED.value) return null
            val note = comment?.let { readContent(it) }
            val preparedNote = if (stripLinks && note != null) withoutLinks(note) ?: return invalid() else note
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
                    val edit = edits[i]?.takeUnless { hideCaption && hasMedia(source) }
                    if (edit == null && (!stripLinks || hideCaption && hasMedia(source))) {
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
                    val content = if (stripLinks) withoutLinks(text) ?: return invalid() else text
                    if (edit == null && content == text && !(stripLinks && original.media is TLRPC.TL_messageMediaWebPage)) {
                        unit.add(source)
                        continue
                    }
                    if (!editable(source)) return invalid()
                    val isMedia = hasMedia(source)
                    changed = true
                    if (content.text.isBlank() && !isMedia) continue
                    val limit = if (isMedia) controller.captionMaxLengthLimit else controller.getMaxMessageLength()
                    if (content.text.codePointCount(0, content.text.length) > limit) return invalid()
                    unit.add(copy(source, content) ?: return invalid())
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
                preparedNote?.takeIf { it.text.isNotBlank() }, !stripLinks,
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

    class Batch(val messages: ArrayList<MessageObject>, val copy: Boolean)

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
        private val messages = batches.flatMap { it.messages }
        val count = messages.size
        val units = messages.map { it.dialogId to it.groupId }.let { groups ->
            groups.count { it.second == 0L } + groups.filter { it.second != 0L }.distinct().size
        }

        fun canSend(did: Long): Boolean {
            if (!InuHooks.isCurrentSlot(account, generation) || !InuConfig.FORWARD_PRO_ENABLED.value) return false
            if (!InuConfig.ALLOW_FORWARD_RESTRICTED.value && messages.any {
                    RestrictedFeaturesHelper.isSourceNoForwards(owner.messagesController, it)
                }) return false
            if (DialogObject.isUserDialog(did)) return owner.messagesController.getUser(did) != null
            if (!DialogObject.isChatDialog(did)) return false
            val chat = owner.messagesController.getChat(-did) ?: return false
            for (message in messages) {
                val error = SendMessagesHelper.canSendMessageToChat(chat, message)
                if (error != 0) {
                    AlertsCreator.showSendMediaAlert(error, owner, owner.resourceProvider)
                    return false
                }
            }
            return true
        }

        fun send(did: Long, notify: Boolean, topic: MessageObject?, timestamp: Int, stars: Long, mono: Long): Int {
            val sender = SendMessagesHelper.getInstance(account)
            for (batch in batches) {
                val outgoing = if (batch.copy) CopyList(batch.messages) else batch.messages
                val result = sender.sendMessage(outgoing, did, hideAuthor, hideCaption, notify, 0, 0, topic, timestamp, stars, mono, null)
                if (result != 0) return result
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

    private fun copy(source: MessageObject, content: Content): MessageObject? {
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
        if (message.media is TLRPC.TL_messageMediaWebPage) message.media = null
        return MessageObject(source.currentAccount, message, false, false)
    }
}
