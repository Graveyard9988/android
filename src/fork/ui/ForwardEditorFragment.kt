package desu.inugram.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.ContactsController
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.AlertsCreator
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.DialogsActivity
import org.telegram.ui.TopicsFragment

// entiny: edit before forward, ported from DrGram's advanced forward; edited texts leave as new messages under your own name
class ForwardEditorFragment(
    private val messages: List<MessageObject>,
    private val onSent: () -> Unit,
) : BaseFragment(), DialogsActivity.DialogsActivityDelegate {

    private class Field(val index: Int, val original: String)

    private class Out(
        val src: MessageObject,
        val hasField: Boolean,
        val text: String,
        val entities: ArrayList<TLRPC.MessageEntity>?,
        val rewrite: Boolean,
    )

    private val fields = ArrayList<Field>()
    private val inputs = ArrayList<EditText>()
    private val texts = HashMap<Int, String>()
    private var linksStripped = false
    private var quoteHeader = false

    init {
        for (i in messages.indices) {
            val owner = messages[i].messageOwner ?: continue
            val text = owner.message
            if (owner.action == null && !text.isNullOrEmpty()) {
                fields.add(Field(i, text))
                texts[i] = text
            }
        }
    }

    override fun createView(context: Context): View {
        actionBar.setAddToContainer(false)
        hasOwnBackground = true

        val root = FrameLayout(context)
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite, resourceProvider))

        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, AndroidUtilities.statusBarHeight, 0, AndroidUtilities.navigationBarHeight)
        }
        column.addView(createTopBar(context), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 56))

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(8f), dp(16f), dp(24f))
        }
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        column.addView(scroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 0, 1f))
        fillContent(context, content)

        root.addView(column, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))
        fragmentView = root
        return root
    }

    override fun onBackPressed(invoked: Boolean): Boolean {
        if (!isDirty()) return true
        if (invoked) confirmDiscard()
        return false
    }

    private fun isDirty() = quoteHeader || linksStripped || fields.any { texts[it.index] != it.original }

    private fun label(context: Context, text: CharSequence, size: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
        setTextColor(color)
        if (bold) typeface = AndroidUtilities.bold()
        this.text = text
    }

    private fun circle(context: Context, icon: Int): ImageView = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER
        setImageResource(icon)
        colorFilter = PorterDuffColorFilter(Theme.getColor(Theme.key_chat_messagePanelIcons, resourceProvider), PorterDuff.Mode.SRC_IN)
        background = Theme.createRoundRectDrawable(dp(28f), Theme.getColor(Theme.key_chat_messagePanelBackground, resourceProvider))
    }

    private fun createTopBar(context: Context): View {
        val bar = FrameLayout(context)
        val back = circle(context, R.drawable.ic_ab_back).apply {
            setOnClickListener { if (onBackPressed(true)) finishFragment() }
        }
        bar.addView(back, LayoutHelper.createFrame(56, 56f, Gravity.LEFT or Gravity.CENTER_VERTICAL, 8f, 0f, 0f, 0f))

        val title = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), 0, dp(16f), 0)
            background = Theme.createRoundRectDrawable(dp(28f), Theme.getColor(Theme.key_chat_messagePanelBackground, resourceProvider))
        }
        title.addView(label(context, LocaleController.getString(R.string.InuForwardEdit), 18f, Theme.getColor(Theme.key_chat_messagePanelText, resourceProvider), true).apply { maxLines = 1 })
        title.addView(label(context, LocaleController.formatPluralString("messages", messages.size), 14f, Theme.getColor(Theme.key_chat_messagePanelHint, resourceProvider)).apply { maxLines = 1 })
        bar.addView(title, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 56f, Gravity.LEFT or Gravity.CENTER_VERTICAL, 68f, 0f, 0f, 0f))

        if (fields.isNotEmpty()) {
            val reset = circle(context, R.drawable.msg_retry).apply { setOnClickListener { confirmReset() } }
            bar.addView(reset, LayoutHelper.createFrame(56, 56f, Gravity.RIGHT or Gravity.CENTER_VERTICAL, 0f, 0f, 8f, 0f))
        }
        return bar
    }

    private fun fillContent(context: Context, content: LinearLayout) {
        val textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourceProvider)
        val gray = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourceProvider)
        val accent = Theme.getColor(Theme.key_chat_messagePanelSend, resourceProvider)

        content.addView(
            label(context, LocaleController.getString(if (fields.isEmpty()) R.string.InuForwardEditNoText else R.string.InuForwardEditInfo), 13f, gray)
                .apply { setPadding(dp(4f), dp(4f), dp(4f), dp(10f)) },
        )
        inputs.clear()
        if (fields.isEmpty()) {
            content.addView(createPickButton(context, accent))
            return
        }

        for (field in fields) {
            val isCaption = !isTextOnly(messages[field.index])
            content.addView(
                label(context, LocaleController.getString(if (isCaption) R.string.Caption else R.string.EditMessage), 14f, accent, true)
                    .apply { setPadding(dp(4f), dp(8f), dp(4f), dp(6f)) },
            )
            val input = EditText(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
                setTextColor(textColor)
                setHintTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteHintText, resourceProvider))
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                gravity = Gravity.TOP or Gravity.START
                minLines = 2
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(12f).toFloat()
                    setStroke(dp(1f), Theme.getColor(Theme.key_windowBackgroundWhiteInputField, resourceProvider))
                }
                setText(texts[field.index] ?: field.original)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        texts[field.index] = s?.toString() ?: ""
                    }
                })
            }
            inputs.add(input)
            content.addView(input, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 4f))
        }

        val rowOne = LinearLayout(context).apply { setPadding(0, dp(12f), 0, 0) }
        rowOne.addView(chip(context, R.string.InuForwardEditRemoveLinks, accent) { stripLinks() }, chipParams())
        rowOne.addView(chip(context, R.string.InuForwardEditRemoveHashtags, accent) { stripWith(HASHTAGS) }, chipParams())
        content.addView(rowOne)
        val rowTwo = LinearLayout(context).apply { setPadding(0, dp(8f), 0, 0) }
        rowTwo.addView(chip(context, R.string.InuForwardEditRemoveIds, accent) { stripWith(IDS) }, chipParams())
        rowTwo.addView(chip(context, R.string.InuForwardEditReplace, accent) { showReplaceDialog() }, chipParams())
        content.addView(rowTwo)

        val quote = CheckBox(context).apply {
            text = LocaleController.getString(R.string.InuForwardEditQuote)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(textColor)
            buttonTintList = ColorStateList.valueOf(accent)
            isChecked = quoteHeader
            setPadding(dp(8f), dp(4f), dp(4f), dp(4f))
            setOnCheckedChangeListener { _, checked -> quoteHeader = checked }
        }
        content.addView(quote, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 16f, 0f, 0f))
        content.addView(createPickButton(context, accent))
    }

    private fun createPickButton(context: Context, accent: Int): View = TextView(context).apply {
        text = LocaleController.getString(R.string.InuForwardEditPick)
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
        typeface = AndroidUtilities.bold()
        setTextColor(0xffffffff.toInt())
        background = Theme.createRoundRectDrawable(dp(12f), accent)
        setPadding(0, dp(14f), 0, dp(14f))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(20f) }
        setOnClickListener { openPicker() }
    }

    private fun chipParams() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
        leftMargin = dp(4f)
        rightMargin = dp(4f)
    }

    private fun chip(context: Context, res: Int, accent: Int, click: () -> Unit) = TextView(context).apply {
        text = LocaleController.getString(res)
        gravity = Gravity.CENTER
        maxLines = 2
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
        typeface = AndroidUtilities.bold()
        setTextColor(accent)
        setPadding(dp(6f), dp(10f), dp(6f), dp(10f))
        background = GradientDrawable().apply {
            cornerRadius = dp(16f).toFloat()
            setStroke(dp(1f), accent)
        }
        setOnClickListener { click() }
    }

    private fun transform(change: (String) -> String) {
        for (i in fields.indices) {
            val current = inputs[i].text.toString()
            val next = change(current)
            if (next != current) inputs[i].setText(next)
        }
    }

    private fun tidy(text: String) = text.replace(SPACES, " ").replace(SPACE_BEFORE_BREAK, "\n").trim()

    private fun stripWith(pattern: Regex) = transform { tidy(it.replace(pattern, " ")) }

    private fun stripLinks() {
        linksStripped = true
        stripWith(LINKS)
    }

    private fun showReplaceDialog() {
        val ctx = parentActivity ?: return
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(10f), dp(20f), 0)
        }
        val find = EditText(ctx).apply {
            isSingleLine = true
            hint = LocaleController.getString(R.string.InuForwardEditFind)
        }
        val replaceInput = EditText(ctx).apply {
            isSingleLine = true
            hint = LocaleController.getString(R.string.InuForwardEditReplaceWith)
        }
        val matchCase = CheckBox(ctx).apply { text = LocaleController.getString(R.string.InuForwardEditMatchCase) }
        box.addView(find)
        box.addView(replaceInput)
        box.addView(matchCase)
        AlertDialog.Builder(ctx, resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuForwardEditReplace))
            .setView(box)
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .setPositiveButton(LocaleController.getString(R.string.InuForwardEditReplace)) { _, _ ->
                val what = find.text.toString()
                if (what.isEmpty()) return@setPositiveButton
                val replacement = replaceInput.text.toString()
                transform { tidy(it.replace(what, replacement, ignoreCase = !matchCase.isChecked)) }
            }
            .show()
    }

    private fun confirmDiscard() {
        val ctx = parentActivity ?: return
        AlertDialog.Builder(ctx, resourceProvider)
            .setTitle(LocaleController.getString(R.string.DiscardChanges))
            .setMessage(LocaleController.getString(R.string.AreYouSure))
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .setPositiveButton(LocaleController.getString(R.string.Discard)) { _, _ -> finishFragment() }
            .show()
    }

    private fun confirmReset() {
        val ctx = parentActivity ?: return
        AlertDialog.Builder(ctx, resourceProvider)
            .setTitle(LocaleController.getString(R.string.Reset))
            .setMessage(LocaleController.getString(R.string.AreYouSure))
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .setPositiveButton(LocaleController.getString(R.string.Reset)) { _, _ ->
                linksStripped = false
                for (i in fields.indices) inputs[i].setText(fields[i].original)
            }
            .show()
    }

    private fun isTextOnly(message: MessageObject): Boolean {
        val media = message.messageOwner?.media
        return media == null || media is TLRPC.TL_messageMediaEmpty || media is TLRPC.TL_messageMediaWebPage
    }

    private fun openPicker() {
        for (field in fields) {
            if (isTextOnly(messages[field.index]) && (texts[field.index] ?: "").isBlank()) {
                Toast.makeText(context, LocaleController.getString(R.string.InuMessageEditorEmptyNotice), Toast.LENGTH_SHORT).show()
                return
            }
        }
        pickDestination(this)
    }

    private fun pickDestination(host: BaseFragment) {
        val args = Bundle()
        args.putBoolean("onlySelect", true)
        args.putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_FORWARD)
        args.putInt("messagesCount", messages.size)
        args.putBoolean("canSelectTopics", true)
        val picker = DialogsActivity(args)
        picker.setDelegate(this)
        host.presentFragment(picker)
    }

    private fun applyBubbleResult(result: Map<Int, CharSequence>) {
        for (field in fields) {
            texts[field.index] = result[messages[field.index].id]?.toString() ?: field.original
        }
    }

    private fun sourceTitle(): String {
        val controller = messagesController
        for (message in messages) {
            val did = message.dialogId
            if (did < 0) {
                val title = controller.getChat(-did)?.title
                if (!title.isNullOrEmpty()) return title
            } else if (did > 0) {
                val user = controller.getUser(did) ?: continue
                val name = ContactsController.formatName(user.first_name, user.last_name)
                if (!name.isNullOrEmpty()) return name
            }
        }
        return "…"
    }

    private fun keptEntities(source: ArrayList<TLRPC.MessageEntity>?): ArrayList<TLRPC.MessageEntity>? {
        if (source.isNullOrEmpty()) return null
        val result = ArrayList<TLRPC.MessageEntity>()
        for (entity in source) {
            val keep = entity is TLRPC.TL_messageEntityBold ||
                entity is TLRPC.TL_messageEntityItalic ||
                entity is TLRPC.TL_messageEntityUnderline ||
                entity is TLRPC.TL_messageEntityStrike ||
                entity is TLRPC.TL_messageEntityBlockquote ||
                entity is TLRPC.TL_messageEntityPre ||
                entity is TLRPC.TL_messageEntityCode ||
                entity is TLRPC.TL_messageEntitySpoiler ||
                entity is TLRPC.TL_messageEntityCustomEmoji ||
                (entity is TLRPC.TL_messageEntityTextUrl && !linksStripped)
            if (keep) result.add(entity)
        }
        return if (result.isEmpty()) null else result
    }

    private fun buildOutgoing(): List<Out> {
        val quoteIndex = if (quoteHeader && fields.isNotEmpty()) fields[0].index else -1
        val header = if (quoteIndex >= 0) LocaleController.formatString(R.string.InuForwardEditQuoteHeader, sourceTitle()) else ""
        val result = ArrayList<Out>()
        for (i in messages.indices) {
            val message = messages[i]
            val owner = message.messageOwner ?: continue
            val field = fields.firstOrNull { it.index == i }
            if (field == null) {
                result.add(Out(message, false, "", null, false))
                continue
            }
            var text = texts[i] ?: field.original
            if (i == quoteIndex) text = header + "\n" + text
            val changed = text != field.original
            val hadLinkEntity = owner.entities?.any { it is TLRPC.TL_messageEntityTextUrl } == true
            val rewrite = changed || (linksStripped && hadLinkEntity)
            result.add(Out(message, true, text, if (changed) null else keptEntities(owner.entities), rewrite))
        }
        return result
    }

    override fun didSelectDialogs(
        fragment: DialogsActivity,
        dids: ArrayList<MessagesStorage.TopicKey>,
        message: CharSequence?,
        param: Boolean,
        notify: Boolean,
        scheduleDate: Int,
        scheduleRepeatPeriod: Int,
        topicsFragment: TopicsFragment?,
    ): Boolean {
        val account = fragment.currentAccount
        for (key in dids) {
            val chat = MessagesController.getInstance(account).getChat(-key.dialogId) ?: continue
            for (item in messages) {
                val error = SendMessagesHelper.canSendMessageToChat(chat, item)
                if (error != 0) {
                    AlertsCreator.showSendMediaAlert(error, fragment, null)
                    return false
                }
            }
        }
        val outgoing = buildOutgoing()
        val count = outgoing.size + if (message.isNullOrEmpty()) 0 else 1
        return !AlertsCreator.ensurePaidMessagesMultiConfirmationTopicKeys(account, dids, count) { prices ->
            for (key in dids) {
                val price = prices?.get(key.dialogId) ?: 0L
                sendTo(account, key, outgoing, message, notify, scheduleDate, scheduleRepeatPeriod, price)
            }
            fragment.finishFragment()
            finishFragment()
            onSent()
        }
    }

    private fun sendTo(
        account: Int,
        key: MessagesStorage.TopicKey,
        outgoing: List<Out>,
        comment: CharSequence?,
        notify: Boolean,
        scheduleDate: Int,
        scheduleRepeatPeriod: Int,
        price: Long,
    ) {
        val did = key.dialogId
        val controller = MessagesController.getInstance(account)
        val helper = SendMessagesHelper.getInstance(account)
        val topic = if (key.topicId != 0L) controller.topicsController.findTopic(-did, key.topicId) else null
        var replyTop: MessageObject? = null
        var monoPeer = 0L
        if (topic != null) {
            if (controller.isMonoForum(did)) {
                monoPeer = DialogObject.getPeerDialogId(topic.from_id)
            } else {
                val top = MessageObject(account, topic.topicStartMessage, false, false)
                top.isTopicMainMessage = true
                replyTop = top
            }
        }

        if (!comment.isNullOrEmpty()) {
            val params = SendMessagesHelper.SendMessageParams.of(comment.toString(), did, replyTop, replyTop, null, true, null, null, null, notify, scheduleDate, scheduleRepeatPeriod, null, false)
            params.payStars = price
            params.monoForumPeer = monoPeer
            helper.sendMessage(params)
        }

        val batch = ArrayList<MessageObject>()
        fun flush() {
            if (batch.isEmpty()) return
            helper.sendMessage(ArrayList(batch), did, true, false, notify, scheduleDate, scheduleRepeatPeriod, replyTop, -1, price, monoPeer, null)
            batch.clear()
        }

        for (item in outgoing) {
            val owner = item.src.messageOwner
            if (!item.hasField || !item.rewrite) {
                batch.add(item.src)
                continue
            }
            val media = owner.media
            val params: SendMessagesHelper.SendMessageParams? = if (isTextOnly(item.src)) {
                SendMessagesHelper.SendMessageParams.of(item.text, did, replyTop, replyTop, null, true, item.entities, null, null, notify, scheduleDate, scheduleRepeatPeriod, null, false)
            } else {
                val photo = media.photo
                val document = media.document
                if (photo is TLRPC.TL_photo) {
                    SendMessagesHelper.SendMessageParams.of(photo, null, did, replyTop, replyTop, item.text, item.entities, null, null, notify, scheduleDate, scheduleRepeatPeriod, media.ttl_seconds, item.src, false)
                } else if (document is TLRPC.TL_document) {
                    SendMessagesHelper.SendMessageParams.of(document, null, owner.attachPath, did, replyTop, replyTop, item.text, item.entities, null, null, notify, scheduleDate, scheduleRepeatPeriod, media.ttl_seconds, item.src, null, false)
                } else {
                    null
                }
            }
            if (params == null) {
                batch.add(item.src)
                continue
            }
            flush()
            params.payStars = price
            params.monoForumPeer = monoPeer
            helper.sendMessage(params)
        }
        flush()
    }

    companion object {
        // entiny: Telegraph-style special forward, the bubble editor comes first and its send button opens the chat picker
        @JvmStatic
        fun startSpecial(host: BaseFragment, messages: List<MessageObject>, onSent: () -> Unit) {
            val editor = ForwardEditorFragment(messages, onSent)
            if (editor.fields.isEmpty()) {
                host.presentFragment(editor)
                return
            }
            val items = messages.mapIndexed { i, message ->
                val field = editor.fields.firstOrNull { it.index == i }
                if (field == null) {
                    MessageEditorFragment.Item(message, false, "", "", false)
                } else {
                    MessageEditorFragment.Item(message, true, field.original, field.original, !editor.isTextOnly(message))
                }
            }
            host.presentFragment(
                MessageEditorFragment(items, R.string.InuForwardEdit) { result ->
                    if (result == null) return@MessageEditorFragment
                    editor.applyBubbleResult(result)
                    // entiny: the editor is still closing, stock refuses to present a fragment during that transition
                    AndroidUtilities.runOnUIThread({ editor.pickDestination(host) }, 400)
                },
            )
        }

        @JvmStatic
        fun startTools(host: BaseFragment, messages: List<MessageObject>, onSent: () -> Unit) {
            host.presentFragment(ForwardEditorFragment(messages, onSent))
        }

        private val LINKS = Regex("(?i)(https?://\\S+|www\\.\\S+|t\\.me/\\S+)")
        private val HASHTAGS = Regex("#[^\\s#]+")
        private val IDS = Regex("(?<![A-Za-z0-9._%+-])@[A-Za-z0-9_]{4,32}")
        private val SPACES = Regex("[ \\t]{2,}")
        private val SPACE_BEFORE_BREAK = Regex(" +\\n")
    }
}
