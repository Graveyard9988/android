package desu.inugram.helpers.security

import desu.inugram.InuHooks
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import androidx.core.content.ContextCompat
import desu.inugram.InuConfig
import desu.inugram.ui.settings.RadioDialogBuilder
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.RequestDelegate
import org.telegram.tgnet.RequestDelegateTimestamp
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_account
import org.telegram.tgnet.tl.TL_feed
import org.telegram.tgnet.tl.TL_phone
import org.telegram.tgnet.tl.TL_stories
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.SimpleTextView
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ColoredImageSpan
import java.util.Collections
import java.util.IdentityHashMap

enum class SuppressKind {
    READ,
    TYPING,
    ONLINE,
    VOICE_READ,
    STORY_READ,
    POST_VIEW,
}

object GhostHelper {

    // Only the synchronous local update can bypass the read gate. Network requests never inherit it.
    private val localReadBypass = ThreadLocal<Pair<Int, Long>>()
    private class PendingRead(val dialogId: Long, var maxId: Int = 0)
    private val pendingReads = Collections.synchronizedMap(java.util.WeakHashMap<TLObject, PendingRead>())
    private val allowedRequests: MutableSet<TLObject> = Collections.synchronizedSet(Collections.newSetFromMap(IdentityHashMap()))
    private val pendingBackgroundOffline = HashMap<Int, Runnable>()
    private val lastActivityRefresh = HashMap<Int, Long>()
    private val lastLiveRefresh = HashMap<Int, Long>()
    private val pendingOffline = HashMap<Int, Runnable>()
    private val responseGenerations = Collections.synchronizedMap(java.util.WeakHashMap<TLObject, Long>())
    private val ghostTitleDrawables = java.util.WeakHashMap<SimpleTextView, Drawable>()
    private val readContentDialogs = Collections.synchronizedMap(java.util.WeakHashMap<TLObject, Long>())

    internal fun resetSlot(account: Int) {
        GhostScheduleHelper.resetSlot(account)
        LiveGhostHelper.resetSlot(account)
        synchronized(allowedReadContents) {
            allowedReadContents.keys.removeAll { it.first == account }
        }
        synchronized(pendingOffline) {
            lastActivityRefresh.remove(account)
            lastLiveRefresh.remove(account)
            pendingOffline.remove(account)?.let(Utilities.stageQueue::cancelRunnable)
            pendingBackgroundOffline.remove(account)?.let(Utilities.stageQueue::cancelRunnable)
        }
    }
    private val allowedReadContents = HashMap<Triple<Int, Long, Int>, Long>()

    // entiny: one-time photo/video view reports are read receipts, not "played" voice markers
    @JvmStatic
    fun allowReadContents(account: Int, dialogId: Long, mid: Int) {
        if (mid == 0 || dialogId == 0L) return
        synchronized(allowedReadContents) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (allowedReadContents.size > 32) allowedReadContents.entries.removeAll { now - it.value >= 60_000L }
            allowedReadContents[Triple(account, dialogId, mid)] = now
        }
    }

    private fun consumeMediaViews(account: Int, dialogId: Long, ids: List<Int>): Boolean {
        if (ids.isEmpty() || dialogId == 0L) return false
        synchronized(allowedReadContents) {
            val now = android.os.SystemClock.elapsedRealtime()
            val keys = ids.map { Triple(account, dialogId, it) }
            if (!keys.all { key -> allowedReadContents[key]?.let { now - it in 0L until 60_000L } == true }) return false
            keys.forEach { allowedReadContents.remove(it) }
            return true
        }
    }

    // entiny: a private or basic group content read carries no peer, so the sender names the chat
    @JvmStatic
    fun tagReadContents(request: TLObject, dialogId: Long) {
        readContentDialogs[request] = dialogId
    }

    @JvmStatic
    fun isGhostActive(): Boolean = InuConfig.GHOST_MODE_ENABLED.value

    @JvmStatic
    fun setGhostMode(enabled: Boolean) {
        if (InuConfig.PILL_STACK_GHOST_UNTIL.value != 0L) desu.inugram.helpers.pillstack.PillTimers.cancelGhostDeadline()
        InuConfig.GHOST_MODE_ENABLED.value = enabled
        syncPresenceAll()
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainUserInfoChanged)
        // entiny: dialogs list rows only rebind their ghost badge on updateInterfaces, not mainUserInfoChanged
        postInterfacesUpdate()
    }

    internal fun postInterfacesUpdate() {
        for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            if (UserConfig.getInstance(a).isClientActivated) {
                NotificationCenter.getInstance(a).postNotificationName(NotificationCenter.updateInterfaces, MessagesController.UPDATE_MASK_ALL)
            }
        }
    }

    @JvmStatic
    fun toggleGhostMode(): Boolean {
        val newState = !InuConfig.GHOST_MODE_ENABLED.value
        setGhostMode(newState)
        return newState
    }

    fun lockState(option: InuConfig.BoolItem): Int {
        val locks = InuConfig.GHOST_LOCKS.value
        return when {
            option.key in locks -> OVERRIDE_ALWAYS
            "!${option.key}" in locks -> OVERRIDE_NEVER
            else -> OVERRIDE_DEFAULT
        }
    }

    fun setLock(option: InuConfig.BoolItem, state: Int) {
        val unlocked = InuConfig.GHOST_LOCKS.value - option.key - "!${option.key}"
        InuConfig.GHOST_LOCKS.value = when (state) {
            OVERRIDE_ALWAYS -> unlocked + option.key
            OVERRIDE_NEVER -> unlocked + "!${option.key}"
            else -> unlocked
        }
    }

    private fun alwaysHidden(): Boolean = isGhostActive() &&
        InuConfig.GHOST_PRESENCE_MODE.value == InuConfig.GhostPresenceModeItem.HIDDEN

    fun hides(option: InuConfig.BoolItem): Boolean = when (lockState(option)) {
        OVERRIDE_ALWAYS -> true
        OVERRIDE_NEVER -> false
        else -> (isGhostActive() && option.value) ||
            (option === InuConfig.GHOST_HIDE_VOICE_READ && hides(InuConfig.GHOST_HIDE_READ))
    }

    @JvmStatic
    fun isHidingActivity(): Boolean =
        hides(InuConfig.GHOST_HIDE_READ) ||
            hides(InuConfig.GHOST_HIDE_VOICE_READ) ||
            hides(InuConfig.GHOST_HIDE_STORY_READ) ||
            hides(InuConfig.GHOST_HIDE_POST_VIEWS) ||
            hides(InuConfig.GHOST_HIDE_TYPING) ||
            hides(InuConfig.GHOST_LIVE_ANONYMOUS) || hidesPresence()

    // entiny: per-chat icons follow what is hidden in that chat; account-wide presence stays on the main title icon
    @JvmStatic
    fun isHidingActivityForDialog(dialogId: Long): Boolean =
        isHidingActivityForDialog(dialogId, UserConfig.selectedAccount)

    internal fun isHidingActivityForDialog(dialogId: Long, account: Int): Boolean {
        if (dialogId == 0L) return false
        if (dialogId == UserConfig.getInstance(account).clientUserId) return false
        val o = getChatOverride(dialogId)
        val isChat = dialogId < 0 && !DialogObject.isEncryptedDialog(dialogId)
        if (o.read == OVERRIDE_ALWAYS || o.typing == OVERRIDE_ALWAYS) return true
        if (isChat && o.live == OVERRIDE_ALWAYS) return true
        if (alwaysHidden() && ((o.typing != OVERRIDE_NEVER && lockState(InuConfig.GHOST_HIDE_TYPING) != OVERRIDE_NEVER) ||
                (!isChat && o.read != OVERRIDE_NEVER && lockState(InuConfig.GHOST_HIDE_READ) != OVERRIDE_NEVER))) return true
        if (!isGhostActive() && InuConfig.GHOST_LOCKS.value.isEmpty()) return false
        val chat = if (isChat) MessagesController.getInstance(account).getChat(-dialogId) else null
        val isChannel = chat != null && ChatObject.isChannelAndNotMegaGroup(chat)
        val inScope = when {
            !isChat -> InuConfig.GHOST_SCOPE_USERS.value
            chat == null -> InuConfig.GHOST_SCOPE_GROUPS.value || InuConfig.GHOST_SCOPE_CHANNELS.value
            isChannel -> InuConfig.GHOST_SCOPE_CHANNELS.value
            else -> InuConfig.GHOST_SCOPE_GROUPS.value
        }
        if (!inScope) return false
        val hideLive = o.live != OVERRIDE_NEVER && hides(InuConfig.GHOST_LIVE_ANONYMOUS)
        if (isChat && hideLive) return true
        if (o.read != OVERRIDE_NEVER && (hides(InuConfig.GHOST_HIDE_READ) || hides(InuConfig.GHOST_HIDE_VOICE_READ))) return true
        if (o.typing != OVERRIDE_NEVER && hides(InuConfig.GHOST_HIDE_TYPING)) return true
        return isChannel && hides(InuConfig.GHOST_HIDE_POST_VIEWS)
    }

    @JvmStatic
    fun applyChatTitleGhost(parentFragment: ChatActivity?, titleTextView: SimpleTextView?) {
        if (titleTextView == null) return
        val current = titleTextView.leftDrawable
        val owned = ghostTitleDrawables[titleTextView]
        if (current != null && current !== owned) return
        val dialogId = parentFragment?.dialogId ?: 0L
        if (parentFragment != null && !InuConfig.GHOST_HIDE_APP_BAR_ICON.value && isHidingActivityForDialog(dialogId, parentFragment.currentAccount)) {
            val ghost = owned ?: ContextCompat.getDrawable(titleTextView.context, R.drawable.inu_ghost_filled)?.mutate()?.also {
                it.setBounds(0, 0, AndroidUtilities.dp(15f), AndroidUtilities.dp(15f))
                ghostTitleDrawables[titleTextView] = it
            }
            if (ghost != null) {
                val color = Theme.getColor(Theme.key_actionBarDefaultSubtitle, parentFragment?.resourceProvider)
                ghost.setColorFilter(PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN))
            } else {
                ghostTitleDrawables.remove(titleTextView)
            }
            if (current !== ghost) titleTextView.setLeftDrawable(ghost)
        } else if (owned != null) {
            ghostTitleDrawables.remove(titleTextView)
            titleTextView.setLeftDrawable(null)
        }
    }

    // entiny: dialogs-list counterpart of applyChatTitleGhost; folded into the name text so the existing
    // ellipsize/measure pass in DialogCell absorbs it without touching its badge-reservation math
    @JvmStatic
    fun applyDialogListGhost(name: CharSequence?, dialogId: Long): CharSequence? {
        if (name == null || dialogId == 0L || InuConfig.GHOST_HIDE_DIALOG_LIST_ICON.value || !isHidingActivityForDialog(dialogId)) return name
        val ssb = SpannableStringBuilder("  ").append(name)
        val span = ColoredImageSpan(R.drawable.inu_ghost_filled, ColoredImageSpan.ALIGN_CENTER).apply {
            setSize(AndroidUtilities.dp(15f))
            setTranslateX(AndroidUtilities.dp(-2f).toFloat())
            setOverrideColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
        }
        ssb.setSpan(span, 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return ssb
    }

    const val OVERRIDE_DEFAULT = 0
    const val OVERRIDE_ALWAYS = 1
    const val OVERRIDE_NEVER = 2

    class ChatOverride(@JvmField val read: Int, @JvmField val typing: Int, @JvmField val live: Int = OVERRIDE_DEFAULT) {
        val isDefault: Boolean get() = read == OVERRIDE_DEFAULT && typing == OVERRIDE_DEFAULT && live == OVERRIDE_DEFAULT
    }

    private val DEFAULT_OVERRIDE = ChatOverride(OVERRIDE_DEFAULT, OVERRIDE_DEFAULT)

    private data class OverrideCache(val source: Set<String>, val values: Map<Long, ChatOverride>)
    @Volatile private var overridesCache: OverrideCache? = null

    // entiny: entries are "dialogId:read:typing[:live]" with signed ids, so user 123 and chat -123 never collide.
    // live is only written when set, so builds that know just three fields keep reading every other entry
    private fun overrides(): Map<Long, ChatOverride> {
        val source = InuConfig.GHOST_CHAT_OVERRIDES.value
        overridesCache?.let { if (source === it.source) return it.values }
        val parsed = parseOverrides(source)
        overridesCache = OverrideCache(source, parsed)
        return parsed
    }

    private fun parseOverrides(source: Set<String>): HashMap<Long, ChatOverride> {
        val parsed = HashMap<Long, ChatOverride>()
        for (entry in source) {
            val parts = entry.split(':')
            if (parts.size != 3 && parts.size != 4) continue
            val id = parts[0].toLongOrNull() ?: continue
            val read = parts[1].toIntOrNull()?.takeIf { it in OVERRIDE_DEFAULT..OVERRIDE_NEVER } ?: continue
            val typing = parts[2].toIntOrNull()?.takeIf { it in OVERRIDE_DEFAULT..OVERRIDE_NEVER } ?: continue
            val live = if (parts.size == 4) {
                parts[3].toIntOrNull()?.takeIf { it in OVERRIDE_DEFAULT..OVERRIDE_NEVER } ?: continue
            } else {
                OVERRIDE_DEFAULT
            }
            val o = ChatOverride(read, typing, live)
            if (id != 0L && !o.isDefault) parsed[id] = o
        }
        return parsed
    }

    private fun saveOverrides(map: Map<Long, ChatOverride>) {
        InuConfig.GHOST_CHAT_OVERRIDES.value =
            map.filterValues { !it.isDefault }.mapTo(HashSet()) { (id, o) ->
                if (o.live == OVERRIDE_DEFAULT) "$id:${o.read}:${o.typing}" else "$id:${o.read}:${o.typing}:${o.live}"
            }
    }

    @JvmStatic
    fun getChatOverride(dialogId: Long): ChatOverride =
        if (dialogId == 0L) DEFAULT_OVERRIDE else overrides()[dialogId] ?: DEFAULT_OVERRIDE

    @JvmStatic
    @JvmOverloads
    fun setChatOverride(dialogId: Long, read: Int, typing: Int, live: Int = getChatOverride(dialogId).live) {
        if (dialogId == 0L) return
        val map = HashMap(overrides())
        map[dialogId] = ChatOverride(read, typing, live)
        saveOverrides(map)
    }

    @JvmStatic
    fun removeChatOverride(dialogId: Long) {
        val map = HashMap(overrides())
        if (map.remove(dialogId) != null) saveOverrides(map)
    }

    // entiny: never pruned -- dropping a chat that is just not loaded yet would silently change its behaviour
    @JvmStatic
    fun getOverriddenDialogs(): List<Long> = overrides().keys.sorted()

    @JvmStatic
    fun isGhostActiveForDialog(dialogId: Long): Boolean = isGhostActiveForDialog(UserConfig.selectedAccount, dialogId)

    internal fun isGhostActiveForDialog(account: Int, dialogId: Long): Boolean {
        // entiny: Saved Messages is your own dialog -- there is no one to hide from, so no badge
        if (dialogId != 0L && dialogId == UserConfig.getInstance(account).clientUserId) return false
        val o = getChatOverride(dialogId)
        if (o.read == OVERRIDE_ALWAYS || o.typing == OVERRIDE_ALWAYS || o.live == OVERRIDE_ALWAYS) return true
        if (!isGhostActive() || !isInGlobalScope(dialogId, account)) return false
        return !(o.read == OVERRIDE_NEVER && o.typing == OVERRIDE_NEVER) ||
            (o.live != OVERRIDE_NEVER && InuConfig.GHOST_LIVE_ANONYMOUS.value)
    }

    // entiny: like read and typing, an Always override applies even with ghost mode off; Never joins as usual
    @JvmStatic
    @JvmOverloads
    fun shouldHideLive(dialogId: Long, account: Int = UserConfig.selectedAccount): Boolean = when (getChatOverride(dialogId).live) {
        OVERRIDE_NEVER -> false
        OVERRIDE_ALWAYS -> true
        else -> hides(InuConfig.GHOST_LIVE_ANONYMOUS) && isInGlobalScope(dialogId, account)
    }

    // entiny: keeps the fallback picker usable when only per-chat overrides hide live viewing
    @JvmStatic
    fun hasLiveAlwaysOverride(): Boolean = overrides().values.any { it.live == OVERRIDE_ALWAYS }

    // entiny: global ghost can skip whole chat types, e.g. channels where hidden reads only pile up unread elsewhere
    @JvmStatic
    @JvmOverloads
    fun isInGlobalScope(dialogId: Long, account: Int = UserConfig.selectedAccount): Boolean {
        if (dialogId == 0L) return true
        if (dialogId > 0 || DialogObject.isEncryptedDialog(dialogId)) return InuConfig.GHOST_SCOPE_USERS.value
        val chat = MessagesController.getInstance(account).getChat(-dialogId)
            ?: return InuConfig.GHOST_SCOPE_GROUPS.value || InuConfig.GHOST_SCOPE_CHANNELS.value
        return if (ChatObject.isChannelAndNotMegaGroup(chat)) InuConfig.GHOST_SCOPE_CHANNELS.value else InuConfig.GHOST_SCOPE_GROUPS.value
    }

    @JvmStatic
    @JvmOverloads
    fun shouldSuppress(dialogId: Long, kind: SuppressKind, account: Int = UserConfig.selectedAccount): Boolean {
        val o = getChatOverride(dialogId)
        val chatOverride = when (kind) {
            SuppressKind.READ, SuppressKind.VOICE_READ -> o.read
            SuppressKind.TYPING -> o.typing
            SuppressKind.ONLINE, SuppressKind.STORY_READ, SuppressKind.POST_VIEW -> OVERRIDE_DEFAULT
        }
        if (chatOverride == OVERRIDE_NEVER) return false
        if (alwaysHidden()) {
            if (kind == SuppressKind.TYPING && lockState(InuConfig.GHOST_HIDE_TYPING) != OVERRIDE_NEVER) return true
            val followsRead = kind == SuppressKind.READ ||
                (kind == SuppressKind.VOICE_READ && lockState(InuConfig.GHOST_HIDE_VOICE_READ) != OVERRIDE_NEVER)
            if (followsRead && (dialogId > 0L || DialogObject.isEncryptedDialog(dialogId)) &&
                lockState(InuConfig.GHOST_HIDE_READ) != OVERRIDE_NEVER) return true
        }
        val suppress = if (chatOverride == OVERRIDE_ALWAYS) {
            true
        } else if ((!isGhostActive() && InuConfig.GHOST_LOCKS.value.isEmpty()) || !isInGlobalScope(dialogId, account)) {
            false
        } else when (kind) {
            SuppressKind.READ -> hides(InuConfig.GHOST_HIDE_READ)
            SuppressKind.TYPING -> hides(InuConfig.GHOST_HIDE_TYPING)
            SuppressKind.ONLINE -> alwaysHidden()
            SuppressKind.VOICE_READ -> hides(InuConfig.GHOST_HIDE_VOICE_READ)
            SuppressKind.STORY_READ -> hides(InuConfig.GHOST_HIDE_STORY_READ)
            SuppressKind.POST_VIEW -> hides(InuConfig.GHOST_HIDE_POST_VIEWS)
        }
        if (suppress && org.telegram.messenger.BuildVars.LOGS_ENABLED) {
            android.util.Log.d(
                "GhostMode",
                "suppress dialogId=$dialogId kind=$kind override=${o.read}/${o.typing} read=${InuConfig.GHOST_HIDE_READ.value} " +
                    "voiceRead=${InuConfig.GHOST_HIDE_VOICE_READ.value} storyRead=${InuConfig.GHOST_HIDE_STORY_READ.value} " +
                    "postViews=${InuConfig.GHOST_HIDE_POST_VIEWS.value} " +
                    "typing=${InuConfig.GHOST_HIDE_TYPING.value} presence=${InuConfig.GHOST_PRESENCE_MODE.value}"
            )
        }
        return suppress
    }

    @JvmStatic
    fun overrideLabel(state: Int): String = LocaleController.getString(
        when (state) {
            OVERRIDE_ALWAYS -> R.string.InuGhostOverrideAlways
            OVERRIDE_NEVER -> R.string.InuGhostOverrideNever
            else -> R.string.InuGhostOverrideDefault
        }
    )

    @JvmStatic
    fun overrideSummary(dialogId: Long): String {
        val o = getChatOverride(dialogId)
        return LocaleController.formatString(R.string.InuGhostOverrideRead, overrideLabel(o.read)) + ", " +
            LocaleController.formatString(R.string.InuGhostOverrideTyping, overrideLabel(o.typing)) + ", " +
            LocaleController.formatString(R.string.InuGhostOverrideLive, overrideLabel(o.live))
    }

    private const val ROW_READ = 0
    private const val ROW_TYPING = 1
    private const val ROW_LIVE = 2
    private const val ROW_MARK_READ = 3

    // entiny: chat/profile menu entry -- per-chat read, typing and live overrides plus mark-as-read when reads are hidden
    @JvmStatic
    @JvmOverloads
    fun showChatOverridesDialog(fragment: BaseFragment, account: Int, dialogId: Long, onChanged: Runnable? = null) {
        val context = fragment.parentActivity ?: return
        if (dialogId == 0L) return
        val generation = InuHooks.slotGeneration(account)
        val o = getChatOverride(dialogId)
        val rows = arrayListOf<CharSequence>(
            LocaleController.formatString(R.string.InuGhostOverrideRead, overrideLabel(o.read)),
            LocaleController.formatString(R.string.InuGhostOverrideTyping, overrideLabel(o.typing)),
            LocaleController.formatString(R.string.InuGhostOverrideLive, overrideLabel(o.live)),
        )
        if (!DialogObject.isEncryptedDialog(dialogId) && shouldSuppress(dialogId, SuppressKind.READ, account)) rows.add(LocaleController.getString(R.string.InuMarkChatAsRead))
        fragment.showDialog(
            AlertDialog.Builder(context, fragment.resourceProvider)
                .setTitle(LocaleController.getString(R.string.InuGhostMode))
                .setItems(rows.toTypedArray()) { _, which ->
                    when (which) {
                        ROW_READ, ROW_TYPING, ROW_LIVE -> pickOverrideState(fragment, dialogId, which, onChanged)
                        ROW_MARK_READ -> {
                            if (!InuHooks.isCurrentSlot(account, generation)) return@setItems
                            val queued = markDialogAsRead(account, dialogId)
                            BulletinFactory.of(fragment).createSimpleBulletin(
                                if (queued) R.raw.contact_check else R.raw.error,
                                LocaleController.getString(if (queued) R.string.InuMarkChatAsReadDone else R.string.InuMarkChatAsReadFailed),
                            ).show()
                        }
                    }
                }
                .create()
        )
    }

    private fun pickOverrideState(fragment: BaseFragment, dialogId: Long, row: Int, onChanged: Runnable?) {
        val context = fragment.parentActivity ?: return
        val o = getChatOverride(dialogId)
        val states = intArrayOf(OVERRIDE_DEFAULT, OVERRIDE_ALWAYS, OVERRIDE_NEVER)
        val current = when (row) {
            ROW_READ -> o.read
            ROW_TYPING -> o.typing
            else -> o.live
        }
        val title = when (row) {
            ROW_READ -> R.string.InuGhostOverrideReadTitle
            ROW_TYPING -> R.string.InuGhostOverrideTypingTitle
            else -> R.string.InuGhostLiveAnonymous
        }
        val info = when (row) {
            ROW_READ -> R.string.InuGhostOverrideReadInfo
            ROW_TYPING -> R.string.InuGhostOverrideTypingInfo
            else -> R.string.InuGhostOverrideLiveInfo
        }
        fragment.showDialog(
            RadioDialogBuilder(context, fragment.resourceProvider)
                .setTitle(LocaleController.getString(title))
                .setSubtitle(LocaleController.getString(info))
                .setItems(states.map { RadioDialogBuilder.Item(overrideLabel(it)) }, states.indexOf(current)) { _, which ->
                    val state = states[which]
                    val latest = getChatOverride(dialogId)
                    when (row) {
                        ROW_READ -> setChatOverride(dialogId, state, latest.typing, latest.live)
                        ROW_TYPING -> setChatOverride(dialogId, latest.read, state, latest.live)
                        else -> setChatOverride(dialogId, latest.read, latest.typing, state)
                    }
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainUserInfoChanged)
                    postInterfacesUpdate()
                    onChanged?.run()
                }
                .create()
        )
    }

    @JvmStatic
    @JvmOverloads
    fun shouldSuppressRead(dialogId: Long, account: Int = UserConfig.selectedAccount): Boolean = shouldSuppress(dialogId, SuppressKind.READ, account)

    // entiny: hidden = unread the server still counts at or below localMax, valid while its read max equals serverMax
    private class LocalRead(val localMax: Int, val serverMax: Int, val hidden: Int)

    private fun localReadKey(dialogId: Long, topicId: Long): String =
        if (topicId == 0L) "inu_ghost_read_$dialogId" else "inu_ghost_read_${dialogId}_$topicId"

    private fun parseLocalRead(raw: String): LocalRead? {
        val c1 = raw.indexOf(',')
        if (c1 <= 0) return null
        val c2 = raw.indexOf(',', c1 + 1)
        if (c2 <= c1 + 1 || raw.indexOf(',', c2 + 1) >= 0) return null
        val localMax = raw.substring(0, c1).toIntOrNull() ?: return null
        val serverMax = raw.substring(c1 + 1, c2).toIntOrNull() ?: return null
        val hidden = raw.substring(c2 + 1).toIntOrNull() ?: return null
        if (localMax <= 0 || serverMax !in 0..localMax || hidden !in 0..localMax) return null
        return LocalRead(localMax, serverMax, hidden)
    }

    private fun loadLocalRead(account: Int, dialogId: Long, topicId: Long): LocalRead? {
        val prefs = UserConfig.getInstance(account).preferences
        prefs.getString(localReadKey(dialogId, topicId), null)?.let(::parseLocalRead)?.let { return it }
        if (topicId == 0L) return null
        val legacy = prefs.getInt("inu_ghost_topic_read_${dialogId}_$topicId", 0)
        return if (legacy > 0) LocalRead(legacy, 0, 0) else null
    }

    private fun clearLocalRead(account: Int, dialogId: Long, topicId: Long, maxId: Int) {
        val r = loadLocalRead(account, dialogId, topicId) ?: return
        if (maxId < r.localMax) return
        val edit = UserConfig.getInstance(account).preferences.edit().remove(localReadKey(dialogId, topicId))
        if (topicId != 0L) edit.remove("inu_ghost_topic_read_${dialogId}_$topicId")
        edit.apply()
    }

    private fun storeLocalRead(account: Int, dialogId: Long, topicId: Long, maxId: Int, topMessage: Int, serverReadMax: Int, unreadBefore: Int, countDiff: Int) {
        val prev = loadLocalRead(account, dialogId, topicId)?.takeIf { serverReadMax <= it.localMax }
        if (prev != null && maxId <= prev.localMax) return
        val floor = prev?.localMax ?: serverReadMax
        val cleared = (if (countDiff == 0 || maxId >= topMessage) unreadBefore else minOf(unreadBefore, countDiff))
            .coerceIn(0, (maxId - floor).coerceAtLeast(0))
        val hidden = (prev?.hidden ?: 0) + cleared
        UserConfig.getInstance(account).preferences.edit()
            .putString(localReadKey(dialogId, topicId), "$maxId,${prev?.serverMax?.takeIf { it > 0 } ?: serverReadMax},$hidden")
            .apply()
    }

    private fun localUnread(r: LocalRead, topMessage: Int, readMax: Int, unread: Int, isChannel: Boolean): Int {
        if (topMessage <= r.localMax) return 0
        var count = if (readMax == r.serverMax) unread - r.hidden else unread
        if (isChannel) count = minOf(count, topMessage - r.localMax)
        return count.coerceAtLeast(0)
    }

    @JvmStatic
    fun rememberLocalRead(account: Int, dialogId: Long, topicId: Long, maxId: Int, countDiff: Int) {
        if (maxId <= 0 || maxId == Int.MAX_VALUE || DialogObject.isEncryptedDialog(dialogId)) return
        if (localReadBypass.get() == (account to dialogId) || !shouldSuppressRead(dialogId, account)) {
            clearLocalRead(account, dialogId, topicId, maxId)
            return
        }
        if (!InuConfig.GHOST_MARK_READ_LOCALLY.value) return
        val controller = MessagesController.getInstance(account)
        if (topicId == 0L) {
            val dialog = controller.dialogs_dict.get(dialogId) ?: return
            val knownMax = maxOf(controller.dialogs_read_inbox_max[dialogId] ?: 0, dialog.read_inbox_max_id)
            storeLocalRead(account, dialogId, 0L, maxId, dialog.top_message, knownMax, dialog.unread_count, countDiff)
            dialog.read_inbox_max_id = maxOf(dialog.read_inbox_max_id, maxId)
            return
        }
        if (topicId < 0 || !ChatObject.isForum(account, dialogId) || ChatObject.isMonoForum(account, dialogId)) return
        val topics = controller.topicsController
        val topic = topics.findTopic(-dialogId, topicId) ?: return
        storeLocalRead(account, dialogId, topicId, maxId, topic.top_message, topic.read_inbox_max_id, topic.unread_count, countDiff)
        MessagesStorage.getInstance(account).updateRepliesMaxReadId(-dialogId, topicId, maxId, -1, true)
        if (topic.top_message in 1..maxId) {
            topics.updateMaxReadId(-dialogId, topicId, maxId, 0, 0)
        } else {
            topic.read_inbox_max_id = maxOf(topic.read_inbox_max_id, maxId)
        }
    }

    @JvmStatic
    fun preserveDialogRead(account: Int, dialog: TLRPC.Dialog?) {
        if (dialog == null || dialog.id == 0L || dialog is TLRPC.TL_dialogFolder || DialogObject.isEncryptedDialog(dialog.id) ||
            !InuConfig.GHOST_MARK_READ_LOCALLY.value) return
        val r = loadLocalRead(account, dialog.id, 0L) ?: return
        if (dialog.read_inbox_max_id >= r.localMax) return
        dialog.unread_count = localUnread(r, dialog.top_message, dialog.read_inbox_max_id, dialog.unread_count, DialogObject.isChannel(dialog))
        dialog.read_inbox_max_id = r.localMax
        if (dialog.unread_count == 0) {
            dialog.unread_mentions_count = 0
            if (dialog.top_message <= r.localMax) dialog.unread_mark = false
        } else {
            dialog.unread_mentions_count = minOf(dialog.unread_mentions_count, dialog.unread_count)
        }
    }

    @JvmStatic
    fun preserveTopicRead(account: Int, dialogId: Long, topic: TLRPC.TL_forumTopic) {
        if (!InuConfig.GHOST_MARK_READ_LOCALLY.value) return
        val r = loadLocalRead(account, dialogId, topic.id.toLong()) ?: return
        if (topic.read_inbox_max_id >= r.localMax) return
        topic.unread_count = localUnread(r, topic.top_message, topic.read_inbox_max_id, topic.unread_count, true)
        topic.read_inbox_max_id = r.localMax
        topic.unread_mentions_count = minOf(topic.unread_mentions_count, topic.unread_count)
    }

    @JvmStatic
    fun shouldSuppressLocalRead(account: Int, dialogId: Long): Boolean {
        return localReadBypass.get() != (account to dialogId) && !InuConfig.GHOST_MARK_READ_LOCALLY.value && shouldSuppress(dialogId, SuppressKind.READ, account)
    }

    private fun applySilent(account: Int, request: TLObject, dialogId: Long) {
        val mode = InuConfig.GHOST_SILENT_SEND.value
        if (mode == InuConfig.GhostSilentModeItem.OFF) return
        // entiny: the retired "always" value counts as ghost-only; holding send already offers a one-off silent send
        if (!(if (dialogId != 0L) isGhostActiveForDialog(account, dialogId) else isGhostActive())) return
        when (request) {
            is TLRPC.TL_messages_sendMessage -> request.silent = true
            is TLRPC.TL_messages_sendMedia -> request.silent = true
            is TLRPC.TL_messages_sendMultiMedia -> request.silent = true
            is TLRPC.TL_messages_sendInlineBotResult -> request.silent = true
            is TLRPC.TL_messages_forwardMessages -> request.silent = true
            else -> {}
        }
    }

    private fun completeEmpty(onComplete: RequestDelegate?, onCompleteTimestamp: RequestDelegateTimestamp?) {
        if (onComplete != null) onComplete.run(null, null)
        else onCompleteTimestamp?.run(null, null, 0L)
    }

    @JvmStatic
    fun processSendRequest(
        request: TLObject,
        account: Int,
        onComplete: RequestDelegate?,
        onCompleteTimestamp: RequestDelegateTimestamp?,
    ): Boolean {
        if (isActivityRequest(request) || (isGhostActive() && request is TL_account.updateStatus)) {
            responseGenerations[request] = InuHooks.slotGeneration(account)
        }
        if (allowedRequests.remove(request)) return false
        val dialogId = extractDialogId(request)

        return when (request) {
            is TLRPC.TL_messages_setTyping,
            is TLRPC.TL_messages_setEncryptedTyping -> {
                val speaking = request is TLRPC.TL_messages_setTyping && request.action is TLRPC.TL_speakingInGroupCallAction
                val suppress = if (speaking) {
                    alwaysHidden() || shouldHideLive(dialogId, account)
                } else shouldSuppress(dialogId, SuppressKind.TYPING, account)
                if (suppress) completeEmpty(onComplete, onCompleteTimestamp)
                suppress
            }
            is TLRPC.TL_messages_reportReadMetrics,
            is TLRPC.TL_messages_reportFeedEvents -> {
                val suppress = shouldSuppress(dialogId, SuppressKind.READ, account)
                if (suppress) {
                    // entiny: acknowledge the batch locally so the feed outbox won't retry it after ghost mode ends.
                    Utilities.stageQueue.postRunnable {
                        val accepted = TLRPC.TL_boolTrue()
                        if (onComplete != null) onComplete.run(accepted, null)
                        else onCompleteTimestamp?.run(accepted, null, 0L)
                    }
                }
                suppress
            }
            is TL_feed.TL_feed_readFeed,
            is TLRPC.TL_channels_readHistory,
            is TLRPC.TL_messages_readHistory,
            is TLRPC.TL_messages_readEncryptedHistory,
            is TLRPC.TL_messages_readDiscussion,
            is TLRPC.TL_messages_readMentions,
            is TLRPC.TL_messages_readSavedHistory,
            is TLRPC.TL_messages_markDialogUnread -> {
                shouldSuppress(dialogId, SuppressKind.READ, account)
            }
            is TLRPC.TL_messages_readMessageContents,
            is TLRPC.TL_channels_readMessageContents -> {
                val ids = when (request) {
                    is TLRPC.TL_messages_readMessageContents -> request.id
                    else -> (request as TLRPC.TL_channels_readMessageContents).id
                }
                val mediaView = consumeMediaViews(account, dialogId, ids)
                if (mediaView) shouldSuppress(dialogId, SuppressKind.READ, account)
                else shouldSuppress(dialogId, SuppressKind.VOICE_READ, account)
            }
            is TL_stories.TL_stories_readStories,
            is TL_stories.TL_stories_incrementStoryViews -> {
                shouldSuppress(dialogId, SuppressKind.STORY_READ, account)
            }
            is TLRPC.TL_messages_getMessagesViews -> {
                if (shouldSuppress(dialogId, SuppressKind.POST_VIEW, account)) request.increment = false
                false
            }
            is TL_phone.receivedCall -> {
                // entiny: optional ack that flips the caller's screen from "Waiting" to "Ringing", i.e. tells them this device is online
                val suppress = shouldSuppress(0L, SuppressKind.ONLINE, account)
                if (suppress) completeEmpty(onComplete, onCompleteTimestamp)
                suppress
            }
            is TL_account.updateStatus -> {
                if (shouldSuppress(0L, SuppressKind.ONLINE, account)) request.offline = true
                false
            }
            is TLRPC.TL_messages_sendMessage,
            is TLRPC.TL_messages_sendMedia,
            is TLRPC.TL_messages_sendMultiMedia,
            is TLRPC.TL_messages_sendInlineBotResult,
            is TLRPC.TL_messages_sendReaction,
            is TLRPC.TL_messages_forwardMessages,
            is TLRPC.TL_messages_sendVote,
            is TLRPC.TL_messages_sendQuickReplyMessages -> {
                applySilent(account, request, dialogId)
                if (dialogId != 0L && !alwaysHidden() && isMessageSend(request) &&
                    InuConfig.GHOST_READ_ON_SEND.value && shouldSuppressRead(dialogId, account)) {
                    val pending = PendingRead(dialogId)
                    pendingReads[request] = pending
                    val generation = InuHooks.slotGeneration(account)
                    AndroidUtilities.runOnUIThread {
                        if (!InuHooks.isCurrentSlot(account, generation)) return@runOnUIThread
                        val controller = MessagesController.getInstance(account)
                        pending.maxId = (controller.dialogs_dict.get(dialogId)?.top_message ?: 0).coerceAtLeast(0)
                    }
                }
                false
            }
            else -> false
        }
    }

    // entiny: server flips the account online after these; offline goes out once the server has confirmed them
    @JvmStatic
    fun onResponse(request: TLObject, account: Int, error: TLRPC.TL_error?, response: TLObject?) {
        if (request !is TL_account.updateStatus && !isActivityRequest(request)) return
        val generation = responseGenerations.remove(request) ?: return
        val pending = pendingReads.remove(request)
        if (error != null || response == null || response is TLRPC.TL_boolFalse || !InuHooks.isCurrentSlot(account, generation)) return
        if (pending != null) {
            val sentId = (response as? TLRPC.TL_updateShortSentMessage)?.id ?: 0
            AndroidUtilities.runOnUIThread {
                if (InuHooks.isCurrentSlot(account, generation) && !alwaysHidden() && InuConfig.GHOST_READ_ON_SEND.value &&
                    shouldSuppressRead(pending.dialogId, account)) {
                    val limit = if (pending.maxId > 0) pending.maxId else sentId.coerceAtLeast(0)
                    // entiny: zero means read everything, including messages received after this send.
                    if (limit > 0) markDialogAsRead(account, pending.dialogId, limit)
                }
            }
        }
        val mode = InuConfig.GHOST_PRESENCE_MODE.value
        if (!hidesPresence()) {
            if (isMessageSend(request) && InuConfig.OFFLINE_AFTER_BACKGROUND_SEND.value) scheduleOffline(account, generation, backgroundOnly = true)
            return
        }
        if (request is TL_account.updateStatus) {
            if (!request.offline && mode == InuConfig.GhostPresenceModeItem.DELAYED) scheduleOffline(account, generation)
            return
        }
        if (mode == InuConfig.GhostPresenceModeItem.HIDDEN) {
            if (!UserConfig.getInstance(account).isClientActivated || !InuHooks.isCurrentSlot(account, generation)) return
            val now = android.os.SystemClock.elapsedRealtime()
            synchronized(pendingOffline) {
                if (!InuHooks.isCurrentSlot(account, generation)) return
                if (isLiveTransition(request) || request is TL_phone.checkGroupCall) {
                    val last = lastLiveRefresh[account]
                    if (request is TL_phone.checkGroupCall && last != null && now - last in 0L until LIVE_REFRESH_MS) return
                    lastLiveRefresh[account] = now
                } else {
                    val last = lastActivityRefresh[account]
                    if (last != null && now - last in 0L until 1000L) {
                        scheduleOffline(account, generation)
                        return
                    }
                    lastActivityRefresh[account] = now
                }
            }
            if (alwaysHidden() && InuHooks.isCurrentSlot(account, generation)) sendStatus(account, offline = true)
            return
        }
        if (request is TL_phone.leaveGroupCall || request is TL_phone.leaveGroupCallPresentation ||
            isPresenceOnlyRequest(request)) return
        val dialogId = extractDialogId(request)
        if (dialogId != 0L && getChatOverride(dialogId).typing == OVERRIDE_NEVER) {
            if (isMessageSend(request) && InuConfig.OFFLINE_AFTER_BACKGROUND_SEND.value) scheduleOffline(account, generation, backgroundOnly = true)
            return
        }
        scheduleOffline(account, generation)
    }

    private fun isMessageSend(request: TLObject): Boolean =
        request is TLRPC.TL_messages_sendMessage || request is TLRPC.TL_messages_sendMedia ||
            request is TLRPC.TL_messages_sendMultiMedia || request is TLRPC.TL_messages_forwardMessages ||
            request is TLRPC.TL_messages_sendInlineBotResult || request is TLRPC.TL_messages_sendQuickReplyMessages

    private fun isLiveTransition(request: TLObject): Boolean =
        request is TL_phone.joinGroupCall || request is TL_phone.leaveGroupCall ||
            request is TL_phone.joinGroupCallPresentation || request is TL_phone.leaveGroupCallPresentation

    private fun isPresenceOnlyRequest(request: TLObject): Boolean = when (request) {
        is TL_phone.checkGroupCall,
        is TL_phone.editGroupCallParticipant,
        is TL_phone.sendGroupCallEncryptedMessage,
        is TLRPC.TL_messages_editMessage,
        is TLRPC.TL_messages_setTyping,
        is TLRPC.TL_messages_setEncryptedTyping,
        is TLRPC.TL_messages_readMentions,
        is TLRPC.TL_messages_readMessageContents,
        is TLRPC.TL_channels_readMessageContents,
        is TL_stories.TL_stories_incrementStoryViews -> true
        else -> false
    }

    private fun isActivityRequest(request: TLObject): Boolean {
        if (isMessageSend(request) || isLiveTransition(request) || isPresenceOnlyRequest(request)) return true
        return when (request) {
            is TLRPC.TL_messages_sendReaction,
            is TLRPC.TL_messages_sendPaidReaction,
            is TLRPC.TL_messages_sendVote,
            is TLRPC.TL_messages_sendScreenshotNotification,
            is TLRPC.TL_messages_sendEncrypted,
            is TLRPC.TL_messages_sendEncryptedFile,
            is TLRPC.TL_messages_sendEncryptedService,
            is TLRPC.TL_messages_readHistory,
            is TLRPC.TL_channels_readHistory,
            is TLRPC.TL_messages_readDiscussion,
            is TLRPC.TL_messages_readEncryptedHistory,
            is TLRPC.TL_messages_updatePinnedMessage,
            is TLRPC.TL_messages_createChat,
            is TLRPC.TL_channels_createChannel,
            is TL_phone.requestCall,
            is TL_phone.acceptCall,
            is TL_phone.confirmCall,
            is TL_phone.createGroupCall,
            is TL_phone.createConferenceCall,
            is TL_phone.sendGroupCallMessage,
            is TL_stories.TL_stories_sendStory,
            is TL_stories.TL_stories_sendReaction,
            is TL_stories.TL_stories_readStories -> true
            else -> false
        }
    }

    private fun peerDialogId(peer: TLRPC.InputPeer?): Long = peer?.let(DialogObject::getPeerDialogId) ?: 0L
    private fun encryptedDialogId(peer: TLRPC.TL_inputEncryptedChat?): Long = peer?.let { DialogObject.makeEncryptedDialogId(it.chat_id.toLong()) } ?: 0L
    private fun channelDialogId(channel: TLRPC.InputChannel?): Long = (channel?.channel_id ?: 0L).let { if (it != 0L) -it else 0L }

    private fun extractDialogId(request: TLObject): Long = when (request) {
        is TLRPC.TL_messages_setTyping -> peerDialogId(request.peer)
        is TLRPC.TL_messages_reportReadMetrics -> peerDialogId(request.peer)
        is TLRPC.TL_messages_readHistory -> peerDialogId(request.peer)
        is TLRPC.TL_messages_readMentions -> peerDialogId(request.peer)
        is TLRPC.TL_messages_readDiscussion -> peerDialogId(request.peer)
        is TLRPC.TL_messages_getMessagesViews -> peerDialogId(request.peer)
        is TLRPC.TL_messages_sendMessage -> peerDialogId(request.peer)
        is TLRPC.TL_messages_sendMedia -> peerDialogId(request.peer)
        is TLRPC.TL_messages_sendMultiMedia -> peerDialogId(request.peer)
        is TLRPC.TL_messages_sendInlineBotResult -> peerDialogId(request.peer)
        is TLRPC.TL_messages_sendReaction -> peerDialogId(request.peer)
        is TLRPC.TL_messages_sendPaidReaction -> peerDialogId(request.peer)
        is TLRPC.TL_messages_sendScreenshotNotification -> peerDialogId(request.peer)
        is TLRPC.TL_messages_updatePinnedMessage -> peerDialogId(request.peer)
        is TLRPC.TL_messages_forwardMessages -> peerDialogId(request.to_peer)
        is TLRPC.TL_messages_sendVote -> peerDialogId(request.peer)
        is TLRPC.TL_messages_sendQuickReplyMessages -> peerDialogId(request.peer)
        is TL_stories.TL_stories_readStories -> peerDialogId(request.peer)
        is TL_stories.TL_stories_incrementStoryViews -> peerDialogId(request.peer)
        is TLRPC.TL_messages_readSavedHistory -> peerDialogId(request.parent_peer).takeIf { it != 0L } ?: peerDialogId(request.peer)
        is TLRPC.TL_messages_markDialogUnread -> peerDialogId(request.parentPeer).takeIf { it != 0L }
            ?: peerDialogId((request.peer as? TLRPC.TL_inputDialogPeer)?.peer)
        is TLRPC.TL_channels_readHistory -> channelDialogId(request.channel)
        is TLRPC.TL_channels_readMessageContents -> channelDialogId(request.channel)
        is TLRPC.TL_messages_readMessageContents -> readContentDialogs[request] ?: 0L
        is TLRPC.TL_messages_setEncryptedTyping -> encryptedDialogId(request.peer)
        is TLRPC.TL_messages_readEncryptedHistory -> encryptedDialogId(request.peer)
        is TLRPC.TL_messages_sendEncrypted -> encryptedDialogId(request.peer)
        is TLRPC.TL_messages_sendEncryptedFile -> encryptedDialogId(request.peer)
        is TLRPC.TL_messages_sendEncryptedService -> encryptedDialogId(request.peer)
        else -> 0L
    }

    @JvmStatic
    fun effectiveMentions(unread: Int, mentions: Int): Int {
        if (mentions <= 0 || !InuConfig.GHOST_HIDE_SEEN_MENTIONS.value || !hides(InuConfig.GHOST_HIDE_READ)) return mentions
        return if (unread <= 0) 0 else minOf(mentions, unread)
    }

    @JvmStatic
    @JvmOverloads
    fun effectiveMentions(dialog: TLRPC.Dialog?, account: Int = UserConfig.selectedAccount): Int {
        if (dialog == null) return 0
        val mentions = dialog.unread_mentions_count
        if (mentions <= 0 || !InuConfig.GHOST_HIDE_SEEN_MENTIONS.value || !shouldSuppressRead(dialog.id, account)) return mentions
        return minOf(mentions, dialog.unread_count.coerceAtLeast(0))
    }

    @JvmStatic
    fun effectiveMentions(topic: TLRPC.TL_forumTopic?): Int =
        if (topic == null) 0 else effectiveMentions(topic.unread_count, topic.unread_mentions_count)

    @JvmStatic
    fun onLocalRead(account: Int, dialog: TLRPC.Dialog) {
        if (dialog.unread_mentions_count > 0 && effectiveMentions(dialog, account) == 0) {
            dialog.unread_mentions_count = 0
            NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.updateMentionsCount, dialog.id, 0L, 0)
        }
    }

    @JvmStatic
    fun areMentionsSeen(account: Int, dialogId: Long, topicId: Long): Boolean {
        if (!InuConfig.GHOST_HIDE_SEEN_MENTIONS.value || !shouldSuppressRead(dialogId, account)) return false
        val controller = MessagesController.getInstance(account)
        val unread = if (topicId != 0L) {
            controller.topicsController.findTopic(-dialogId, topicId)?.unread_count
        } else {
            controller.dialogs_dict.get(dialogId)?.unread_count
        } ?: return false
        return unread <= 0
    }

    @JvmStatic
    // entiny: false when no read could be built or queued, so the menu can say so instead of reporting success
    fun markDialogAsRead(account: Int, dialogId: Long, maxId: Int = 0): Boolean {
        if (dialogId == 0L || maxId < 0 || DialogObject.isEncryptedDialog(dialogId)) return false
        val generation = InuHooks.slotGeneration(account)
        val controller = MessagesController.getInstance(account) ?: return false
        val effectiveMaxId = if (maxId > 0) maxId else {
            // entiny: right after a send the top message is our own local one (negative id); 0 makes the server read everything
            (controller.dialogs_dict.get(dialogId)?.top_message ?: 0).coerceAtLeast(0)
        }

        val chat = if (DialogObject.isChatDialog(dialogId)) controller.getChat(-dialogId) else null
        val req: TLObject = if (chat != null && ChatObject.isChannel(chat)) {
            val inputChannel = controller.getInputChannel(-dialogId) ?: return false
            TLRPC.TL_channels_readHistory().apply {
                channel = inputChannel
                max_id = effectiveMaxId
            }
        } else {
            val inputPeer = controller.getInputPeer(dialogId) ?: return false
            if (inputPeer is TLRPC.TL_inputPeerEmpty) return false
            TLRPC.TL_messages_readHistory().apply {
                peer = inputPeer
                max_id = effectiveMaxId
            }
        }

        allowedRequests.add(req)
        try {
            ConnectionsManager.getInstance(account).sendRequest(req) { response, error ->
                if (error == null && response != null && response !is TLRPC.TL_boolFalse) {
                    AndroidUtilities.runOnUIThread {
                        if (!InuHooks.isCurrentSlot(account, generation)) return@runOnUIThread
                        val previous = localReadBypass.get()
                        localReadBypass.set(account to dialogId)
                        try {
                            if (effectiveMaxId == 0) clearLocalRead(account, dialogId, 0L, Int.MAX_VALUE)
                            val localMaxId = if (effectiveMaxId > 0) effectiveMaxId else (controller.dialogs_dict.get(dialogId)?.top_message ?: 0).takeIf { it > 0 } ?: 1
                            controller.markDialogAsRead(dialogId, localMaxId, 0, 0, false, 0, 0, true, 0)
                        } finally {
                            if (previous == null) localReadBypass.remove() else localReadBypass.set(previous)
                        }
                    }
                }
            }
            return true
        } catch (_: Exception) {
            allowedRequests.remove(req)
            return false
        }
    }

    // entiny: do not touch MessagesController.ignoreSetOnline because ChatActivity uses it to gate local read marking
    @JvmStatic
    fun syncPresence(account: Int) {
        if (!hidesPresence()) return
        sendStatus(account, offline = true)
    }

    fun syncPresenceAll() {
        for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            if (UserConfig.getInstance(a).isClientActivated) syncPresence(a)
        }
    }

    @JvmStatic
    fun sendStatus(account: Int, offline: Boolean) {
        val req = TL_account.updateStatus()
        req.offline = offline
        try {
            ConnectionsManager.getInstance(account).sendRequest(req) { _, _ -> }
        } catch (_: Exception) {
        }
    }

    // entiny: the status timer sends offline only once per pause, but a later send can put us back online.
    private fun shouldStayOnline(account: Int): Boolean =
        !MessagesController.getInstance(account).ignoreSetOnline &&
            ConnectionsManager.getInstance(account).pauseTime == 0L &&
            ApplicationLoader.isScreenOn && !ApplicationLoader.mainInterfacePausedStageQueue

    // entiny: an already pending offline is never pushed back, so a burst of actions cannot keep the account online
    private fun scheduleOffline(account: Int, generation: Long, backgroundOnly: Boolean = false) {
        val pending = if (backgroundOnly) pendingBackgroundOffline else pendingOffline
        synchronized(pendingOffline) {
            if (!InuHooks.isCurrentSlot(account, generation) || pending.containsKey(account)) return
            val task = Runnable {
                synchronized(pendingOffline) {
                    if (!InuHooks.isCurrentSlot(account, generation)) return@Runnable
                    pending.remove(account)
                    if (backgroundOnly && pendingOffline.containsKey(account) && hidesPresence()) return@Runnable
                }
                if (!UserConfig.getInstance(account).isClientActivated) return@Runnable
                val offline = if (backgroundOnly) !shouldStayOnline(account) else hidesPresence()
                if (offline && InuHooks.isCurrentSlot(account, generation)) sendStatus(account, offline = true)
            }
            pending[account] = task
            Utilities.stageQueue.postRunnable(task, if (backgroundOnly) 1000L else OFFLINE_REASSERT_DELAY_MS)
        }
    }

    private fun hidesPresence(): Boolean = InuConfig.GHOST_MODE_ENABLED.value &&
        InuConfig.GHOST_PRESENCE_MODE.value != InuConfig.GhostPresenceModeItem.NORMAL

    private const val LIVE_REFRESH_MS = 30_000L
    private const val OFFLINE_REASSERT_DELAY_MS = 2500L
}
