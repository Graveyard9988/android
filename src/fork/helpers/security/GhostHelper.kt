package desu.inugram.helpers.security

import desu.inugram.InuConfig
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.RequestDelegate
import org.telegram.tgnet.RequestDelegateTimestamp
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.*
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.SimpleTextView
import org.telegram.ui.ChatActivity

enum class SuppressKind {
    READ,
    TYPING,
    ONLINE,
    VOICE_READ,
    STORY_READ,
    POST_VIEW,
}

object GhostHelper {

    const val OVERRIDE_DEFAULT = 0
    const val OVERRIDE_ALWAYS = 1
    const val OVERRIDE_NEVER = 2

    class ChatOverride(@JvmField val read: Int, @JvmField val typing: Int, @JvmField val live: Int = OVERRIDE_DEFAULT) {
        val isDefault: Boolean get() = read == OVERRIDE_DEFAULT && typing == OVERRIDE_DEFAULT && live == OVERRIDE_DEFAULT
    }

    private val DEFAULT_OVERRIDE = ChatOverride(OVERRIDE_DEFAULT, OVERRIDE_DEFAULT)

    private data class OverrideCache(val source: Set<String>, val owner: Long, val values: Map<Long, ChatOverride>)
    @Volatile private var overridesCache: OverrideCache? = null

    private data class LockCache(val source: Set<String>, val values: Map<String, Int>)
    @Volatile private var locksCache: LockCache? = null

    internal fun resetSlot(account: Int) {
        GhostScheduleHelper.resetSlot(account)
        LiveGhostHelper.resetSlot(account)
        GhostInterceptor.resetSlot(account)
        GhostPresence.resetSlot(account)
    }

    internal fun hasAnyRule(): Boolean =
        InuConfig.GHOST_MODE_ENABLED.value ||
            InuConfig.GHOST_LOCKS.value.isNotEmpty() ||
            InuConfig.GHOST_CHAT_OVERRIDES.value.isNotEmpty()

    @JvmStatic
    fun isGhostActive(): Boolean = InuConfig.GHOST_MODE_ENABLED.value

    @JvmStatic
    fun setGhostMode(enabled: Boolean) {
        if (InuConfig.PILL_STACK_GHOST_UNTIL.value != 0L) desu.inugram.helpers.pillstack.PillTimers.cancelGhostDeadline()
        InuConfig.GHOST_MODE_ENABLED.value = enabled
        if (enabled) hideEverythingIfNothingChosen()
        GhostPresence.syncPresenceAll()
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainUserInfoChanged)
        // entiny: dialogs list rows only rebind their ghost badge on updateInterfaces, not mainUserInfoChanged
        postInterfacesUpdate()
    }

    private fun hideEverythingIfNothingChosen() {
        val options = listOf(
            InuConfig.GHOST_HIDE_READ,
            InuConfig.GHOST_HIDE_VOICE_READ,
            InuConfig.GHOST_HIDE_STORY_READ,
            InuConfig.GHOST_HIDE_POST_VIEWS,
            InuConfig.GHOST_HIDE_TYPING,
            InuConfig.GHOST_LIVE_ANONYMOUS,
        )
        val untouched = InuConfig.GHOST_LOCKS.value.isEmpty() &&
            options.none { it.value } &&
            InuConfig.GHOST_PRESENCE_MODE.value == InuConfig.GhostPresenceModeItem.NORMAL
        if (!untouched) return
        options.forEach { it.value = true }
        InuConfig.GHOST_PRESENCE_MODE.value = InuConfig.GhostPresenceModeItem.HIDDEN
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

    private fun parsedLocks(): Map<String, Int> {
        val source = InuConfig.GHOST_LOCKS.value
        if (source.isEmpty()) return emptyMap()
        locksCache?.let { if (source === it.source) return it.values }
        val parsed = HashMap<String, Int>(source.size)
        for (entry in source) {
            if (entry.startsWith('!')) {
                val key = entry.substring(1)
                if (key.isNotEmpty() && key !in parsed) parsed[key] = OVERRIDE_NEVER
            } else if (entry.isNotEmpty()) {
                parsed[entry] = OVERRIDE_ALWAYS
            }
        }
        locksCache = LockCache(source, parsed)
        return parsed
    }

    fun lockState(option: InuConfig.BoolItem): Int = parsedLocks()[option.key] ?: OVERRIDE_DEFAULT

    fun setLock(option: InuConfig.BoolItem, state: Int) {
        val unlocked = InuConfig.GHOST_LOCKS.value - option.key - "!${option.key}"
        InuConfig.GHOST_LOCKS.value = when (state) {
            OVERRIDE_ALWAYS -> unlocked + option.key
            OVERRIDE_NEVER -> unlocked + "!${option.key}"
            else -> unlocked
        }
    }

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
            hides(InuConfig.GHOST_LIVE_ANONYMOUS) || GhostPresence.hidesPresence()

    // entiny: per-chat icons follow what is hidden in that chat; account-wide presence stays on the main title icon
    @JvmStatic
    @JvmOverloads
    fun isHidingActivityForDialog(dialogId: Long, account: Int = UserConfig.selectedAccount): Boolean {
        if (dialogId == 0L || !hasAnyRule()) return false
        if (dialogId == UserConfig.getInstance(account).clientUserId) return false
        val o = getChatOverride(dialogId, account)
        val isChat = dialogId < 0 && !DialogObject.isEncryptedDialog(dialogId)
        if (o.read == OVERRIDE_ALWAYS || o.typing == OVERRIDE_ALWAYS) return true
        if (isChat && o.live == OVERRIDE_ALWAYS) return true
        if (!isGhostActive() && InuConfig.GHOST_LOCKS.value.isEmpty()) return false
        if (!isInGlobalScope(dialogId, account)) return false
        if (isChat && o.live != OVERRIDE_NEVER && hides(InuConfig.GHOST_LIVE_ANONYMOUS)) return true
        if (o.read != OVERRIDE_NEVER && (hides(InuConfig.GHOST_HIDE_READ) || hides(InuConfig.GHOST_HIDE_VOICE_READ))) return true
        if (o.typing != OVERRIDE_NEVER && hides(InuConfig.GHOST_HIDE_TYPING)) return true
        return isChat && isBroadcastChannel(dialogId, account) && hides(InuConfig.GHOST_HIDE_POST_VIEWS)
    }

    private fun isBroadcastChannel(dialogId: Long, account: Int): Boolean {
        val chat = MessagesController.getInstance(account).getChat(-dialogId)
        return chat != null && ChatObject.isChannelAndNotMegaGroup(chat)
    }

    // entiny: entries are "dialogId:read:typing[:live]" with signed ids, so user 123 and chat -123 never collide
    private fun overrides(account: Int): Map<Long, ChatOverride> {
        val source = InuConfig.GHOST_CHAT_OVERRIDES.value
        if (source.isEmpty()) return emptyMap()
        val owner = UserConfig.getInstance(account).clientUserId
        overridesCache?.let { if (source === it.source && owner == it.owner) return it.values }
        val parsed = parseOverrides(source.filterTo(HashSet()) { '/' !in it })
        // entiny: legacy rules were shared. An account-specific default masks a legacy rule.
        for (entry in source) {
            if (!entry.startsWith("$owner/")) continue
            val rule = entry.substringAfter('/')
            val id = rule.substringBefore(':').toLongOrNull() ?: continue
            if (rule == "$id:0:0") parsed.remove(id)
            else parsed.putAll(parseOverrides(setOf(rule)))
        }
        overridesCache = OverrideCache(source, owner, parsed)
        return parsed
    }

    private fun parseOverrides(source: Set<String>): HashMap<Long, ChatOverride> {
        val parsed = HashMap<Long, ChatOverride>(source.size)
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

    @JvmStatic
    @JvmOverloads
    fun getChatOverride(dialogId: Long, account: Int = UserConfig.selectedAccount): ChatOverride =
        if (dialogId == 0L) DEFAULT_OVERRIDE else overrides(account)[dialogId] ?: DEFAULT_OVERRIDE

    @JvmStatic
    @JvmOverloads
    fun setChatOverride(dialogId: Long, read: Int, typing: Int, live: Int = getChatOverride(dialogId).live) =
        updateOverride(UserConfig.selectedAccount, dialogId, read, typing, live)

    @Synchronized
    fun updateOverride(account: Int, dialogId: Long, read: Int, typing: Int, live: Int) {
        val owner = UserConfig.getInstance(account).clientUserId
        if (owner == 0L || dialogId == 0L) return
        val prefix = "$owner/$dialogId:"
        val rules = InuConfig.GHOST_CHAT_OVERRIDES.value.filterNotTo(HashSet()) { it.startsWith(prefix) }
        if (!ChatOverride(read, typing, live).isDefault) {
            rules.add("$prefix$read:$typing:$live")
        } else if (rules.any { it.startsWith("$dialogId:") }) {
            rules.add("${prefix}0:0")
        }
        InuConfig.GHOST_CHAT_OVERRIDES.value = rules
    }

    @JvmStatic
    @JvmOverloads
    fun removeChatOverride(dialogId: Long, account: Int = UserConfig.selectedAccount) =
        updateOverride(account, dialogId, OVERRIDE_DEFAULT, OVERRIDE_DEFAULT, OVERRIDE_DEFAULT)

    @JvmStatic
    @JvmOverloads
    fun getOverriddenDialogs(account: Int = UserConfig.selectedAccount): List<Long> = overrides(account).keys.sorted()

    @JvmStatic
    fun isGhostActiveForDialog(dialogId: Long): Boolean = isGhostActiveForDialog(UserConfig.selectedAccount, dialogId)

    internal fun isGhostActiveForDialog(account: Int, dialogId: Long): Boolean {
        if (!hasAnyRule()) return false
        // entiny: Saved Messages is your own dialog -- there is no one to hide from, so no badge
        if (dialogId != 0L && dialogId == UserConfig.getInstance(account).clientUserId) return false
        val o = getChatOverride(dialogId, account)
        if (o.read == OVERRIDE_ALWAYS || o.typing == OVERRIDE_ALWAYS || o.live == OVERRIDE_ALWAYS) return true
        if (!isGhostActive() || !isInGlobalScope(dialogId, account)) return false
        return !(o.read == OVERRIDE_NEVER && o.typing == OVERRIDE_NEVER) ||
            (o.live != OVERRIDE_NEVER && hides(InuConfig.GHOST_LIVE_ANONYMOUS))
    }

    // entiny: like read and typing, an Always override applies even with ghost mode off; Never joins as usual
    @JvmStatic
    @JvmOverloads
    fun shouldHideLive(dialogId: Long, account: Int = UserConfig.selectedAccount): Boolean = when (getChatOverride(dialogId, account).live) {
        OVERRIDE_NEVER -> false
        OVERRIDE_ALWAYS -> true
        else -> hides(InuConfig.GHOST_LIVE_ANONYMOUS) && isInGlobalScope(dialogId, account)
    }

    // entiny: keeps the fallback picker usable when only per-chat overrides hide live viewing
    @JvmStatic
    fun hasLiveAlwaysOverride(): Boolean = overrides(UserConfig.selectedAccount).values.any { it.live == OVERRIDE_ALWAYS }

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
        if (!hasAnyRule()) return false
        val o = getChatOverride(dialogId, account)
        val chatOverride = when (kind) {
            SuppressKind.READ, SuppressKind.VOICE_READ -> o.read
            SuppressKind.TYPING -> o.typing
            SuppressKind.ONLINE, SuppressKind.STORY_READ, SuppressKind.POST_VIEW -> OVERRIDE_DEFAULT
        }
        if (chatOverride == OVERRIDE_NEVER) return false
        val suppress = if (chatOverride == OVERRIDE_ALWAYS) {
            true
        } else if ((!isGhostActive() && InuConfig.GHOST_LOCKS.value.isEmpty()) || !isInGlobalScope(dialogId, account)) {
            false
        } else when (kind) {
            SuppressKind.READ -> hides(InuConfig.GHOST_HIDE_READ)
            SuppressKind.TYPING -> hides(InuConfig.GHOST_HIDE_TYPING)
            SuppressKind.ONLINE -> GhostPresence.isAlwaysHidden()
            SuppressKind.VOICE_READ -> hides(InuConfig.GHOST_HIDE_VOICE_READ)
            SuppressKind.STORY_READ -> hides(InuConfig.GHOST_HIDE_STORY_READ)
            SuppressKind.POST_VIEW -> hides(InuConfig.GHOST_HIDE_POST_VIEWS)
        }
        return suppress
    }

    @JvmStatic
    @JvmOverloads
    fun shouldSuppressRead(dialogId: Long, account: Int = UserConfig.selectedAccount): Boolean =
        shouldSuppress(dialogId, SuppressKind.READ, account)

    @JvmStatic
    fun suppressSecretReceipt(account: Int, dialogId: Long, ttl: Int): Boolean =
        shouldSuppress(dialogId, if (ttl == Int.MIN_VALUE) SuppressKind.VOICE_READ else SuppressKind.READ, account)

    @JvmStatic
    fun allowReadContents(account: Int, dialogId: Long, mid: Int) =
        GhostInterceptor.allowReadContents(account, dialogId, mid)

    @JvmStatic
    fun tagReadContents(request: TLObject, dialogId: Long) =
        GhostInterceptor.tagReadContents(request, dialogId)

    @JvmStatic
    fun processSendRequest(
        request: TLObject,
        account: Int,
        onComplete: RequestDelegate?,
        onCompleteTimestamp: RequestDelegateTimestamp?,
    ): Boolean = GhostInterceptor.processSendRequest(request, account, onComplete, onCompleteTimestamp)

    @JvmStatic
    fun onResponse(request: TLObject, account: Int, error: TLRPC.TL_error?, response: TLObject?) =
        GhostInterceptor.onResponse(request, account, error, response)

    @JvmStatic
    fun rememberLocalRead(account: Int, dialogId: Long, topicId: Long, maxId: Int, countDiff: Int) =
        GhostLocalReadHelper.rememberLocalRead(account, dialogId, topicId, maxId, countDiff)

    @JvmStatic
    fun preserveDialogRead(account: Int, dialog: TLGen_Dialog?) =
        GhostLocalReadHelper.preserveDialogRead(account, dialog)

    @JvmStatic
    fun preserveTopicRead(account: Int, dialogId: Long, topic: TLRPC.TL_forumTopic) =
        GhostLocalReadHelper.preserveTopicRead(account, dialogId, topic)

    @JvmStatic
    fun shouldSuppressLocalRead(account: Int, dialogId: Long): Boolean =
        GhostLocalReadHelper.shouldSuppressLocalRead(account, dialogId)

    @JvmStatic
    fun effectiveMentions(unread: Int, mentions: Int): Int =
        GhostLocalReadHelper.effectiveMentions(unread, mentions)

    @JvmStatic
    @JvmOverloads
    fun effectiveMentions(dialog: TLGen_Dialog?, account: Int = UserConfig.selectedAccount): Int =
        GhostLocalReadHelper.effectiveMentions(dialog, account)

    @JvmStatic
    fun effectiveMentions(topic: TLRPC.TL_forumTopic?): Int =
        GhostLocalReadHelper.effectiveMentions(topic)

    @JvmStatic
    fun onLocalRead(account: Int, dialog: TLGen_Dialog) =
        GhostLocalReadHelper.onLocalRead(account, dialog)

    @JvmStatic
    fun areMentionsSeen(account: Int, dialogId: Long, topicId: Long): Boolean =
        GhostLocalReadHelper.areMentionsSeen(account, dialogId, topicId)

    @JvmStatic
    fun markDialogAsRead(account: Int, dialogId: Long, maxId: Int = 0): Boolean =
        GhostLocalReadHelper.markDialogAsRead(account, dialogId, maxId)

    @JvmStatic
    fun syncPresence(account: Int) = GhostPresence.syncPresence(account)

    fun syncPresenceAll() = GhostPresence.syncPresenceAll()

    @JvmStatic
    fun sendStatus(account: Int, offline: Boolean) = GhostPresence.sendStatus(account, offline)

    @JvmStatic
    fun applyChatTitleGhost(parentFragment: ChatActivity?, titleTextView: SimpleTextView?) =
        GhostUiHelper.applyChatTitleGhost(parentFragment, titleTextView)

    @JvmStatic
    @JvmOverloads
    fun applyDialogListGhost(name: CharSequence?, dialogId: Long, account: Int = UserConfig.selectedAccount): CharSequence? =
        GhostUiHelper.applyDialogListGhost(name, dialogId, account)

    @JvmStatic
    fun overrideLabel(state: Int): String = GhostUiHelper.overrideLabel(state)

    @JvmStatic
    @JvmOverloads
    fun overrideSummary(dialogId: Long, account: Int = UserConfig.selectedAccount): String = GhostUiHelper.overrideSummary(dialogId, account)

    @JvmStatic
    @JvmOverloads
    fun showChatOverridesDialog(fragment: BaseFragment, account: Int, dialogId: Long, onChanged: Runnable? = null) =
        GhostUiHelper.showChatOverridesDialog(fragment, account, dialogId, onChanged)
}
