package desu.inugram.helpers.dialogs

import android.app.Activity
import android.graphics.Canvas
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.CharacterStyle
import android.text.style.ImageSpan
import android.text.style.URLSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ChatObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.messenger.browser.Browser
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.BottomSheet
import org.telegram.ui.ActionBar.SimpleTextView
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.ChatMessageCell
import org.telegram.ui.Components.AnimatedEmojiSpan
import org.telegram.ui.Components.AvatarDrawable
import org.telegram.ui.Components.BackupImageView
import org.telegram.ui.Components.ChatAvatarContainer
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.RadialProgressView
import org.telegram.ui.Components.RecyclerListView
import org.telegram.ui.Components.URLSpanNoUnderline
import org.telegram.ui.DialogsActivity
import org.telegram.ui.PhotoViewer
import kotlin.math.abs

class ChatPreviewSheet(
    private val activity: Activity,
    private val fragment: DialogsActivity,
    private val currentAccount: Int,
    private val dialogId: Long,
) : BottomSheet(activity, true) {

    private val classGuid = ConnectionsManager.generateClassGuid()

    private val messages = ArrayList<MessageObject>()
    private val messageIds = HashSet<Int>()
    private var initialLoaded = false
    private var loadingMore = false
    private var reachedBeginning = false
    private var oldestId = 0
    private var active = false
    private val showSenders = dialogId < 0 || dialogId == UserConfig.getInstance(currentAccount).clientUserId

    private lateinit var listView: RecyclerListView
    private lateinit var previewAdapter: PreviewAdapter

    private var containerFrame: FrameLayout? = null
    private var progressView: RadialProgressView? = null
    private var avatarImageView: BackupImageView? = null
    private var nameTextView: SimpleTextView? = null
    private var subtitleTextView: SimpleTextView? = null

    private var emptyView: TextView? = null

    private val audioDelegate = createAudioDelegate()
    private val messagesDelegate = createMessagesDelegate()

    init {
        setupContainer()
        setupEmptyView()
        setupListView()
        setupHeader()
        setupProgressView()
    }

    // entiny: showDialog can refuse the sheet, so nothing global starts before it is on screen
    fun start() {
        active = true
        ChatPreviewSheetHelper.setActive(currentAccount, dialogId)
        registerObservers()
        setUserInfo()
        loadMessages()
    }

    private fun setupContainer() {
        containerFrame = object : FrameLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maxHeight = (AndroidUtilities.displaySize.y * 0.7f).toInt()
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.EXACTLY))
            }
        }
        containerFrame?.clipToOutline = true
        containerFrame?.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                val r = AndroidUtilities.dp(14f)
                outline.setRoundRect(0, 0, view.width, view.height + r, r.toFloat())
            }
        }

        val wallpaperDrawable = Theme.getCachedWallpaperNonBlocking()
        if (wallpaperDrawable != null) {
            containerFrame?.background = wallpaperDrawable
        } else {
            Theme.loadWallpaper(true)
            containerFrame?.setBackgroundColor(Theme.getColor(Theme.key_chat_wallpaper))
        }

        setCustomView(containerFrame)
        setAllowNestedScroll(true)
        setApplyTopPadding(false)
    }

    private fun setupEmptyView() {
        emptyView = TextView(context).apply {
            visibility = View.GONE
            text = LocaleController.getString(R.string.NoMessages)
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Theme.getColor(Theme.key_chat_serviceText))
            background = Theme.createRoundRectDrawable(AndroidUtilities.dp(12f), Theme.getColor(Theme.key_chat_serviceBackground))
            setPadding(AndroidUtilities.dp(14f), AndroidUtilities.dp(8f), AndroidUtilities.dp(14f), AndroidUtilities.dp(8f))
        }
        containerFrame?.addView(emptyView, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER))
    }

    private fun setupListView() {
        previewAdapter = PreviewAdapter()
        listView = object : RecyclerListView(context) {
            override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
                val result = super.drawChild(canvas, child, drawingTime)
                if (child is ChatMessageCell && !child.isPinnedBottom) {
                    child.avatarImage?.let { avatar ->
                        avatar.imageY = child.y + child.layoutHeight - AndroidUtilities.dp(44f)
                        avatar.setVisible(true, false)
                        avatar.draw(canvas)
                    }
                }
                return result
            }
        }.apply {
            layoutManager = LinearLayoutManager(context).apply { stackFromEnd = true }
            isNestedScrollingEnabled = true
            adapter = previewAdapter
            setPadding(0, AndroidUtilities.dp(58f), 0, AndroidUtilities.dp(8f))
            clipToPadding = false
            visibility = View.INVISIBLE
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = true
            setFastScrollVisible(true)
            scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
            verticalScrollbarPosition = View.SCROLLBAR_POSITION_RIGHT
        }
        containerFrame?.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))

        listView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy >= 0 || loadingMore || reachedBeginning || !initialLoaded) return
                val lm = listView.layoutManager as LinearLayoutManager
                if (lm.findFirstVisibleItemPosition() <= LOAD_MORE_THRESHOLD) {
                    loadMoreOlder()
                }
            }
        })
    }

    private fun setupHeader() {
        val headerLayout = object : FrameLayout(context) {
            override fun onDraw(canvas: Canvas) {
                // entiny: 94% scrim keeps the name and status readable over any wallpaper
                val color = Theme.getColor(Theme.key_windowBackgroundWhite)
                canvas.drawColor((color and 0x00ffffff) or HEADER_SCRIM_ALPHA)
                super.onDraw(canvas)
            }
        }
        headerLayout.setWillNotDraw(false)

        avatarImageView = BackupImageView(context).apply { setRoundRadius(AndroidUtilities.dp(21f)) }
        headerLayout.addView(
            avatarImageView,
            LayoutHelper.createFrame(42, 42f, Gravity.LEFT or Gravity.CENTER_VERTICAL, 16f, 0f, 0f, 0f)
        )

        val textLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        nameTextView = SimpleTextView(context).apply {
            setTextSize(17)
            setTypeface(Typeface.DEFAULT_BOLD)
            // entiny: chats_menuItemText belongs to the drawer and turns white on photo-drawer themes
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
        }
        subtitleTextView = SimpleTextView(context).apply {
            setTextSize(14)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
        }
        textLayout.addView(nameTextView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        textLayout.addView(subtitleTextView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 2f, 0f, 0f))

        headerLayout.addView(
            textLayout,
            LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat(), Gravity.LEFT or Gravity.CENTER_VERTICAL, 70f, 0f, 0f, 0f)
        )
        containerFrame?.addView(headerLayout, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 58f))
    }

    private fun setupProgressView() {
        progressView = RadialProgressView(context).apply {
            setProgressColor(Theme.getColor(Theme.key_windowBackgroundWhite))
            setSize(AndroidUtilities.dp(60f))
        }
        containerFrame?.addView(progressView, LayoutHelper.createFrame(70, 70, Gravity.CENTER))
    }

    private fun registerObservers() {
        val nc = NotificationCenter.getInstance(currentAccount)
        nc.addObserver(audioDelegate, NotificationCenter.messagePlayingProgressDidChanged)
        nc.addObserver(audioDelegate, NotificationCenter.messagePlayingPlayStateChanged)
        nc.addObserver(audioDelegate, NotificationCenter.messagePlayingDidSeek)
        nc.addObserver(messagesDelegate, NotificationCenter.messagesDidLoad)
        nc.addObserver(messagesDelegate, NotificationCenter.loadingMessagesFailed)
        nc.addObserver(messagesDelegate, NotificationCenter.didReceiveNewMessages)
        nc.addObserver(messagesDelegate, NotificationCenter.replaceMessagesObjects)
        nc.addObserver(messagesDelegate, NotificationCenter.messagesDeleted)
        nc.addObserver(messagesDelegate, NotificationCenter.updateInterfaces)
        nc.addObserver(messagesDelegate, NotificationCenter.chatInfoDidLoad)
        nc.addObserver(messagesDelegate, NotificationCenter.userInfoDidLoad)
    }

    private fun createAudioDelegate() = NotificationCenter.NotificationCenterDelegate { id, _, args ->
        if (id == NotificationCenter.messagePlayingProgressDidChanged ||
            id == NotificationCenter.messagePlayingPlayStateChanged ||
            id == NotificationCenter.messagePlayingDidSeek
        ) {
            val messageId = (args[0] as Number).toInt()
            val playing = MediaController.getInstance().playingMessageObject
            if (playing != null && playing.currentAccount == currentAccount && playing.dialogId == dialogId && playing.id == messageId) {
                updatePlayingCell(messageId, playing)
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun createMessagesDelegate() = NotificationCenter.NotificationCenterDelegate { id, _, args ->
        when (id) {
            NotificationCenter.messagesDidLoad -> {
                // entiny: classGuid isolates this sheet from ChatActivity loads of the same dialog
                if (args[10] as Int == classGuid) {
                    val loaded = args[2] as ArrayList<MessageObject>
                    val isEnd = args[9] as Boolean
                    if (!initialLoaded) handleInitialLoad(loaded, isEnd)
                    else handlePaginationLoad(loaded, isEnd)
                }
            }
            NotificationCenter.loadingMessagesFailed -> {
                if (args[0] as Int == classGuid) {
                    loadingMore = false
                    if (progressView?.visibility == View.VISIBLE) dismiss()
                }
            }
            NotificationCenter.didReceiveNewMessages -> {
                // entiny: args 2 and 3 mark scheduled and other non-history lists
                if (args[0] as Long == dialogId && args[2] as Boolean == false && args[3] as Int == 0 && initialLoaded) {
                    appendNew(args[1] as ArrayList<MessageObject>)
                }
            }
            NotificationCenter.replaceMessagesObjects -> {
                if (args[0] as Long == dialogId) {
                    replaceExisting(args[1] as ArrayList<MessageObject>)
                }
            }
            NotificationCenter.messagesDeleted -> {
                if (args[2] as Boolean == false) {
                    removeDeleted(args[0] as ArrayList<Int>, args[1] as Long)
                }
            }
            NotificationCenter.updateInterfaces -> {
                val mask = args[0] as? Int ?: 0
                if (mask and MessagesController.UPDATE_MASK_STATUS != 0 ||
                    mask and MessagesController.UPDATE_MASK_USER_PRINT != 0 ||
                    mask and MessagesController.UPDATE_MASK_CHAT_MEMBERS != 0
                ) {
                    updateSubtitle()
                }
            }
            NotificationCenter.chatInfoDidLoad, NotificationCenter.userInfoDidLoad -> updateSubtitle()
        }
    }

    private fun handleInitialLoad(loaded: ArrayList<MessageObject>, isEnd: Boolean) {
        initialLoaded = true
        loadingMore = false
        reachedBeginning = isEnd || loaded.isEmpty()
        addLoaded(loaded)
        previewAdapter.notifyDataSetChanged()
        if (messages.isEmpty() && !reachedBeginning) {
            loadMoreOlder()
            return
        }
        showContent()
    }

    private fun handlePaginationLoad(loaded: ArrayList<MessageObject>, isEnd: Boolean) {
        loadingMore = false
        val lm = listView.layoutManager as LinearLayoutManager
        val anchorPos = lm.findFirstVisibleItemPosition()
        val anchorOffset = if (anchorPos == RecyclerView.NO_POSITION) 0 else (lm.findViewByPosition(anchorPos)?.top ?: 0)
        val previousOldest = oldestId
        val wasEmpty = messages.isEmpty()
        val added = addLoaded(loaded)
        if (isEnd || loaded.isEmpty() || oldestId == previousOldest) reachedBeginning = true

        if (added == 0) {
            // entiny: a page of service messages only would otherwise stop the paging
            if (!reachedBeginning) loadMoreOlder() else if (wasEmpty) showContent()
            return
        }
        previewAdapter.notifyDataSetChanged()
        if (wasEmpty) {
            showContent()
        } else if (anchorPos != RecyclerView.NO_POSITION) {
            lm.scrollToPositionWithOffset(anchorPos + added, anchorOffset)
        }
    }

    private fun showContent() {
        progressView?.visibility = View.GONE
        val empty = messages.isEmpty()
        emptyView?.visibility = if (empty) View.VISIBLE else View.GONE
        listView.visibility = if (empty) View.INVISIBLE else View.VISIBLE
        if (!empty) listView.scrollToPosition(messages.size - 1)
    }

    private fun isPlain(obj: MessageObject): Boolean {
        val action = obj.messageOwner?.action
        return action == null || action is TLRPC.TL_messageActionEmpty
    }

    private fun sortMessages() {
        messages.sortWith(compareBy<MessageObject> { it.messageOwner.date }.thenBy { it.id })
    }

    private fun addLoaded(loaded: List<MessageObject>): Int {
        var added = 0
        for (obj in loaded) {
            if (obj.id > 0 && (oldestId == 0 || obj.id < oldestId)) oldestId = obj.id
            if (isPlain(obj) && messageIds.add(obj.id)) {
                messages.add(obj)
                added++
            }
        }
        sortMessages()
        return added
    }

    private fun loadMoreOlder() {
        if (loadingMore || reachedBeginning || oldestId <= 0) return
        loadingMore = true
        MessagesController.getInstance(currentAccount).loadMessages(
            dialogId, 0, false, PAGE_SIZE, oldestId, 0, true, 0, classGuid, 0, 0, 0, 0, 0, 0, false
        )
    }

    private fun appendNew(newMsgs: List<MessageObject>) {
        val lm = listView.layoutManager as LinearLayoutManager
        val atBottom = lm.findLastVisibleItemPosition() >= messages.size - 2
        val added = addLoaded(newMsgs)
        if (added == 0) return
        previewAdapter.notifyDataSetChanged()
        if (listView.visibility != View.VISIBLE) {
            showContent()
        } else if (atBottom) {
            listView.smoothScrollToPosition(messages.size - 1)
        }
    }

    private fun replaceExisting(newMsgs: List<MessageObject>) {
        val positions = if (messages.size >= 16 && newMsgs.size >= 16) {
            HashMap<Int, Int>(messages.size).apply {
                messages.forEachIndexed { index, message -> putIfAbsent(message.id, index) }
            }
        } else null
        var changed = false
        for (obj in newMsgs) {
            val id = obj.id
            val index = if (positions != null) positions[id] ?: -1 else messages.indexOfFirst { it.id == id }
            if (index != -1) {
                messages[index] = obj
                changed = true
            }
        }
        if (changed) previewAdapter.notifyDataSetChanged()
    }

    private fun removeDeleted(ids: List<Int>, channelId: Long) {
        val isChannel = ChatObject.isChannel(MessagesController.getInstance(currentAccount).getChat(-dialogId))
        if (if (isChannel) channelId != -dialogId else channelId != 0L) return
        val gone = ids.toHashSet()
        if (!messages.removeAll { it.id in gone }) return
        messageIds.removeAll(gone)
        previewAdapter.notifyDataSetChanged()
        if (messages.isEmpty()) showContent()
    }

    private fun updatePlayingCell(messageId: Int, playing: MessageObject) {
        for (i in 0 until listView.childCount) {
            val child = listView.getChildAt(i)
            if (child is ChatMessageCell && child.messageObject?.id == messageId) {
                child.messageObject.audioProgress = playing.audioProgress
                child.messageObject.audioProgressSec = playing.audioProgressSec
                child.updateButtonState(false, true, false)
                child.invalidate()
            }
        }
    }

    private fun setUserInfo() {
        val mc = MessagesController.getInstance(currentAccount)
        val user = mc.getUser(dialogId)
        val chat = if (user == null) mc.getChat(-dialogId) else null
        if (user != null) {
            processNameAndStatus(UserObject.getUserName(user) ?: "", user, null)
            avatarImageView?.setForUserOrChat(user, AvatarDrawable(user))
            mc.loadUserInfo(user, true, classGuid)
        } else if (chat != null) {
            processNameAndStatus(chat.title ?: "", null, chat)
            avatarImageView?.setForUserOrChat(chat, AvatarDrawable(chat))
            mc.loadFullChat(chat.id, classGuid, true)
        }
        updateSubtitle()
    }

    private fun processNameAndStatus(name: String, user: TLRPC.User?, chat: TLRPC.Chat?) {
        val spannable = SpannableString("$name  ")
        var hasStatus = false
        if (user != null) {
            val emojiStatus = user.emoji_status
            if (emojiStatus is TLRPC.TL_emojiStatus) {
                val span = AnimatedEmojiSpan(emojiStatus.document_id, nameTextView?.paint?.fontMetricsInt)
                spannable.setSpan(span, spannable.length - 1, spannable.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                hasStatus = true
            } else if (user.premium) {
                val star = context.resources.getDrawable(R.drawable.msg_premium_normal).mutate()
                star.colorFilter = PorterDuffColorFilter(Theme.getColor(Theme.key_premiumGradient1), PorterDuff.Mode.SRC_IN)
                star.setBounds(0, 0, AndroidUtilities.dp(18f), AndroidUtilities.dp(18f))
                spannable.setSpan(ImageSpan(star, ImageSpan.ALIGN_BOTTOM), spannable.length - 1, spannable.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                hasStatus = true
            }
        } else if (chat != null && chat.verified) {
            val verified = context.resources.getDrawable(R.drawable.verified_area).mutate()
            verified.setBounds(0, 0, AndroidUtilities.dp(18f), AndroidUtilities.dp(18f))
            spannable.setSpan(ImageSpan(verified, ImageSpan.ALIGN_BOTTOM), spannable.length - 1, spannable.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            hasStatus = true
        }
        nameTextView?.text = if (hasStatus) spannable else name
    }

    private fun updateSubtitle() {
        try {
            val mc = MessagesController.getInstance(currentAccount)
            val printString: CharSequence? = mc.getPrintingString(dialogId, 0L, false)
            val subtitleText: CharSequence
            var useOnlineColor = false

            if (!TextUtils.isEmpty(printString ?: "")) {
                subtitleText = TextUtils.replace(printString, arrayOf("..."), arrayOf(""))
                useOnlineColor = true
            } else {
                val user = mc.getUser(dialogId)
                val chat = if (user == null) mc.getChat(-dialogId) else null
                if (user != null) {
                    subtitleText = when {
                        user.id == UserConfig.getInstance(currentAccount).clientUserId -> LocaleController.getString(R.string.ChatYourSelf)
                        user.id == 333000L || user.id == 777000L || user.id == 42777L -> LocaleController.getString(R.string.ServiceNotifications)
                        MessagesController.isSupportUser(user) -> LocaleController.getString(R.string.SupportStatus)
                        user.bot -> LocaleController.getString(R.string.Bot)
                        else -> {
                            val isOnline = BooleanArray(1)
                            val s = LocaleController.formatUserStatus(currentAccount, user, isOnline, null) ?: ""
                            useOnlineColor = isOnline[0]
                            s
                        }
                    }
                } else if (chat != null) {
                    var onlineCount = 0
                    val info = mc.getChatFull(chat.id)
                    if (info != null) {
                        val currentTime = ConnectionsManager.getInstance(currentAccount).currentTime
                        val selfId = UserConfig.getInstance(currentAccount).clientUserId
                        val participantsList = info.participants?.participants
                        if (info is TLRPC.TL_channelFull && info.participants_count > 200) {
                            onlineCount = info.online_count
                        } else if (participantsList != null) {
                            for (p in participantsList) {
                                if (p == null) continue
                                val pUser = mc.getUser(p.user_id) ?: continue
                                val status = pUser.status ?: continue
                                if ((status.expires > currentTime || pUser.id == selfId) && status.expires > 10000) {
                                    onlineCount++
                                }
                            }
                        }
                    }
                    subtitleText = ChatAvatarContainer.getChatSubtitle(chat, info, onlineCount) ?: ""
                } else {
                    subtitleText = ""
                }
            }

            subtitleTextView?.text = subtitleText
            subtitleTextView?.setTextColor(Theme.getColor(if (useOnlineColor) Theme.key_chat_status else Theme.key_windowBackgroundWhiteGrayText))
            subtitleTextView?.visibility = if (TextUtils.isEmpty(subtitleText)) View.GONE else View.VISIBLE
        } catch (e: Exception) {
            subtitleTextView?.visibility = View.GONE
        }
    }

    private fun loadMessages() {
        MessagesController.getInstance(currentAccount).loadMessages(
            dialogId, 0, true, COUNT_TO_LOAD, 0, 0, false, 0, classGuid, 0, 0, 0, 0, 0, 0, false
        )
    }

    private inner class PreviewAdapter : RecyclerListView.SelectionAdapter() {
        override fun isEnabled(holder: RecyclerView.ViewHolder): Boolean = false
        override fun getItemCount(): Int = messages.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerListView.Holder {
            val cell = ChatMessageCell(context, currentAccount)
            cell.setDelegate(object : ChatMessageCell.ChatMessageCellDelegate {
                override fun canPerformActions(): Boolean = true

                override fun didPressImage(cell: ChatMessageCell?, x: Float, y: Float, fullPreview: Boolean) {
                    val message = cell?.messageObject ?: return
                    val media = ArrayList(messages.filter { (it.isPhoto || it.isVideo) && !it.needDrawBluredPreview() })
                    val index = media.indexOf(message)
                    if (index < 0) return
                    PhotoViewer.getInstance().setParentActivity(activity, fragment, resourcesProvider)
                    PhotoViewer.getInstance().openPhoto(
                        media, index, 0, 0, 0,
                        object : PhotoViewer.EmptyPhotoViewerProvider() {
                            override fun getPlaceForPhoto(
                                messageObject: MessageObject?,
                                fileLocation: TLRPC.FileLocation?,
                                index: Int,
                                needPreview: Boolean,
                                closing: Boolean
                            ): PhotoViewer.PlaceProviderObject? {
                                for (i in 0 until listView.childCount) {
                                    val view = listView.getChildAt(i)
                                    if (view is ChatMessageCell && view.messageObject?.id == messageObject?.id) {
                                        val imageReceiver = view.photoImage
                                        val location = IntArray(2)
                                        view.getLocationInWindow(location)
                                        val info = PhotoViewer.PlaceProviderObject()
                                        info.viewX = location[0] + imageReceiver.imageX.toInt()
                                        info.viewY = location[1] + imageReceiver.imageY.toInt()
                                        info.parentView = listView
                                        info.imageReceiver = imageReceiver
                                        info.radius = intArrayOf(
                                            AndroidUtilities.dp(4f), AndroidUtilities.dp(4f),
                                            AndroidUtilities.dp(4f), AndroidUtilities.dp(4f)
                                        )
                                        info.scale = view.scaleX
                                        info.thumb = imageReceiver.bitmapSafe ?: imageReceiver.thumbBitmapSafe
                                        return info
                                    }
                                }
                                return null
                            }
                        }
                    )
                }

                override fun needPlayMessage(cell: ChatMessageCell, messageObject: MessageObject, muted: Boolean): Boolean {
                    return MediaController.getInstance().playMessage(messageObject)
                }

                override fun didPressUrl(cell: ChatMessageCell?, url: CharacterStyle?, longPress: Boolean) {
                    val urlString = when (url) {
                        is URLSpanNoUnderline -> url.url
                        is URLSpan -> url.url
                        else -> null
                    } ?: return
                    if (longPress) AndroidUtilities.addToClipboard(urlString)
                    else Browser.openUrl(activity, urlString)
                }
            })
            return RecyclerListView.Holder(cell)
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val cell = holder.itemView as ChatMessageCell
            val messageObject = messages[position]
            val playing = MediaController.getInstance().playingMessageObject
            if (playing != null && playing.currentAccount == currentAccount && playing.equals(messageObject)) {
                messageObject.audioProgress = playing.audioProgress
                messageObject.audioProgressSec = playing.audioProgressSec
            }
            cell.isChat = showSenders
            val pinnedTop = isSameRun(messages.getOrNull(position - 1), messageObject)
            val pinnedBottom = isSameRun(messageObject, messages.getOrNull(position + 1))
            cell.setMessageObject(messageObject, null, pinnedBottom, pinnedTop, position == 0)
        }

        private fun isSameRun(first: MessageObject?, second: MessageObject?): Boolean {
            if (first == null || second == null) return false
            return first.senderId == second.senderId && first.isOutOwner == second.isOutOwner &&
                abs(second.messageOwner.date - first.messageOwner.date) <= SAME_RUN_SECONDS
        }
    }

    override fun canDismissWithSwipe(): Boolean = listView.computeVerticalScrollOffset() <= 0

    override fun dismiss() {
        super.dismiss()
        if (!active) return
        active = false
        ChatPreviewSheetHelper.clear(currentAccount, dialogId)
        val nc = NotificationCenter.getInstance(currentAccount)
        nc.removeObserver(audioDelegate, NotificationCenter.messagePlayingProgressDidChanged)
        nc.removeObserver(audioDelegate, NotificationCenter.messagePlayingPlayStateChanged)
        nc.removeObserver(audioDelegate, NotificationCenter.messagePlayingDidSeek)
        nc.removeObserver(messagesDelegate, NotificationCenter.messagesDidLoad)
        nc.removeObserver(messagesDelegate, NotificationCenter.loadingMessagesFailed)
        nc.removeObserver(messagesDelegate, NotificationCenter.didReceiveNewMessages)
        nc.removeObserver(messagesDelegate, NotificationCenter.replaceMessagesObjects)
        nc.removeObserver(messagesDelegate, NotificationCenter.messagesDeleted)
        nc.removeObserver(messagesDelegate, NotificationCenter.updateInterfaces)
        nc.removeObserver(messagesDelegate, NotificationCenter.chatInfoDidLoad)
        nc.removeObserver(messagesDelegate, NotificationCenter.userInfoDidLoad)
        // entiny: keep the list, a fling still running while the sheet slides away asks for gone rows
        listView.stopScroll()
    }

    private companion object {
        const val COUNT_TO_LOAD = 100
        const val PAGE_SIZE = 50
        const val LOAD_MORE_THRESHOLD = 5
        const val SAME_RUN_SECONDS = 300

        const val HEADER_SCRIM_ALPHA = 0xF0000000.toInt()
    }
}
