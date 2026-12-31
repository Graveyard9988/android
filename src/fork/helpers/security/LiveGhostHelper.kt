package desu.inugram.helpers.security

import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import android.widget.Toast
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import org.telegram.messenger.AccountInstance
import org.telegram.messenger.ChatObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.messenger.voip.VoIPService
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.voip.VoIPHelper
import org.telegram.ui.LaunchActivity
import org.telegram.ui.Stories.DarkThemeResourceProvider
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.WeakHashMap
import org.telegram.tlgen.*

object LiveGhostHelper {

    private const val STORY_ALLOWED = 1
    private const val STORY_DENIED = 2
    private const val STORY_PENDING = 3

    // entiny: keyed by the LivePlayer instance, so reopening a live story asks again
    private val storyDecisions: MutableMap<Any, Int> = Collections.synchronizedMap(WeakHashMap())

    private val rejectedJoinAs = ConcurrentHashMap<Pair<Int, Long>, Long>()

    internal fun resetSlot(account: Int) {
        rejectedJoinAs.keys.filter { it.first == account }.forEach { rejectedJoinAs.remove(it) }
    }

    // entiny: global toggle plus the per-chat Live override, see GhostHelper.shouldHideLive
    @JvmStatic
    fun isActive(dialogId: Long): Boolean = GhostHelper.shouldHideLive(dialogId)

    @JvmStatic
    fun interceptGroupCallJoin(
        activity: Activity,
        fragment: BaseFragment?,
        accountInstance: AccountInstance,
        chat: TLGen_Chat,
        hash: String?,
        join: Utilities.Callback2<TLGen_InputPeer, Boolean>,
    ): Boolean {
        if (!GhostHelper.shouldHideLive(-chat.id, accountInstance.currentAccount)) return false
        val controller = accountInstance.messagesController
        val callId = controller.getGroupCall(chat.id, false)?.call?.id
        val account = accountInstance.currentAccount
        val generation = InuHooks.slotGeneration(account)
        val key = account to chat.id
        var cancelled = false
        fun stillValid(): Boolean {
            if (cancelled || activity.isFinishing || activity.isDestroyed ||
                !InuHooks.isCurrentSlot(account, generation) || !GhostHelper.shouldHideLive(-chat.id, account) ||
                (fragment != null && fragment.currentAccount != account)) return false
            val current = controller.getGroupCall(chat.id, false)?.call?.id
            return callId == null || current == callId
        }
        val guarded = Utilities.Callback2<TLGen_InputPeer, Boolean> { peer, few ->
            if (stillValid()) {
                cancelled = true
                join.run(peer, few)
            }
        }
        val rejectedCall = rejectedJoinAs[key]
        if (rejectedCall != null) {
            if (callId == null || callId == rejectedCall) {
                resolveGroupCallJoin(activity, fragment, accountInstance, chat, hash, null, guarded, rejected = true)
                return true
            }
            rejectedJoinAs.remove(key, rejectedCall)
        }
        val inputChat = controller.getInputPeer(-chat.id) ?: run {
            resolveGroupCallJoin(activity, fragment, accountInstance, chat, hash, null, guarded)
            return true
        }
        val progress = AlertDialog(activity, AlertDialog.ALERT_TYPE_SPINNER)
        val req = TLMethod_phone_getGroupCallJoinAs().apply { peer = inputChat }
        val reqId = accountInstance.connectionsManager.sendRequest(req) { res, _ ->
            AndroidUtilities.runOnUIThread {
                try {
                    progress.dismiss()
                } catch (e: Exception) {
                    FileLog.e(e)
                }
                if (!stillValid()) return@runOnUIThread
                val peers = (res as? TLGen_phone_JoinAsPeers)?.let {
                    controller.putChats(it.chats, false)
                    controller.putUsers(it.users, false)
                    it.peers
                }
                resolveGroupCallJoin(activity, fragment, accountInstance, chat, hash, peers, guarded)
            }
        }
        progress.setOnCancelListener {
            cancelled = true
            accountInstance.connectionsManager.cancelRequest(reqId, true)
        }
        try {
            progress.showDelayed(500)
        } catch (_: Exception) {
        }
        return true
    }

    private fun resolveGroupCallJoin(
        activity: Activity,
        fragment: BaseFragment?,
        accountInstance: AccountInstance,
        chat: TLGen_Chat,
        hash: String?,
        peers: List<TLGen_Peer>?,
        join: Utilities.Callback2<TLGen_InputPeer, Boolean>,
        rejected: Boolean = false,
    ) {
        val controller = accountInstance.messagesController
        val selfId = accountInstance.userConfig.clientUserId
        val hasFew = (peers?.size ?: 0) > 1
        val anonId = pickAnonymousPeer(peers, controller.getChatFull(chat.id)?.groupcall_default_join_as, chat.id, selfId)
        val resources = fragment?.resourceProvider

        if (anonId != 0L) {
            val input = controller.getInputPeer(anonId)?.takeIf { it !is TLGen_InputPeer_inputPeerEmpty }
            if (input != null) {
                val name = controller.getChat(-anonId)?.title ?: ""
                if (hash != null) {
                    confirm(
                        activity, fragment, resources,
                        LocaleController.getString(R.string.InuGhostLiveAnonymous),
                        AndroidUtilities.replaceTags(LocaleController.formatString(R.string.InuGhostLiveAlertLink, name)),
                        LocaleController.getString(R.string.VoipChatJoin),
                        { join.run(input, hasFew) },
                    )
                } else {
                    join.run(input, hasFew)
                    showInfo(fragment, LocaleController.formatString(R.string.InuGhostLiveJoinedAs, name))
                }
                return
            }
        }

        val self = controller.getInputPeer(selfId)
        if ((controller.getGroupCall(chat.id, false)?.call as? TLGen_GroupCall_groupCall)?.listeners_hidden == true) {
            join.run(self, hasFew)
            showInfo(fragment, LocaleController.getString(R.string.InuGhostLiveListenersHidden))
            return
        }
        when (InuConfig.GHOST_LIVE_FALLBACK.value) {
            InuConfig.GhostLiveFallbackItem.JOIN -> join.run(self, hasFew)
            InuConfig.GhostLiveFallbackItem.SKIP -> showInfo(fragment, LocaleController.getString(R.string.InuGhostLiveSkipped))
            else -> confirm(
                activity, fragment, resources,
                LocaleController.getString(R.string.InuGhostLiveAlertTitle),
                LocaleController.getString(if (rejected) R.string.InuGhostLiveAlertRejected else R.string.InuGhostLiveAlertChat),
                LocaleController.getString(R.string.InuGhostLiveJoinAnyway),
                { join.run(self, hasFew) },
            )
        }
    }

    // entiny: the server-saved default wins, then the chat itself (anonymous admin, channel admin), then any other channel
    private fun pickAnonymousPeer(peers: List<TLGen_Peer>?, preferred: TLGen_Peer?, chatId: Long, selfId: Long): Long {
        if (peers.isNullOrEmpty()) return 0L
        val ids = peers.map { MessageObject.getPeerId(it) }.filter { it != 0L && it != selfId }
        if (ids.isEmpty()) return 0L
        val pref = preferred?.let { MessageObject.getPeerId(it) } ?: 0L
        return when {
            pref in ids -> pref
            -chatId in ids -> -chatId
            else -> ids.first()
        }
    }

    // entiny: VoIPService hangs up on JOIN_AS_PEER_INVALID; when the peer came from us, start over and let the fallback rule decide
    @JvmStatic
    fun onJoinAsRejected(account: Int, chat: TLGen_Chat?, call: ChatObject.Call?, peer: TLGen_InputPeer?, hash: String?) {
        if (chat == null || peer == null || !GhostHelper.shouldHideLive(-chat.id, account)) return
        val selfId = UserConfig.getInstance(account).clientUserId
        if (peer is TLGen_InputPeer_inputPeerSelf || peer is TLGen_InputPeer_inputPeerUser && peer.user_id == selfId) return
        val callId = call?.call?.id ?: return
        rejectedJoinAs[account to chat.id] = callId
        retryAfterRejection(account, chat, hash, 5, InuHooks.slotGeneration(account), callId)
    }

    private fun retryAfterRejection(account: Int, chat: TLGen_Chat, hash: String?, attempts: Int, generation: Long, callId: Long) {
        AndroidUtilities.runOnUIThread({
            if (!InuHooks.isCurrentSlot(account, generation) || !GhostHelper.shouldHideLive(-chat.id, account) ||
                rejectedJoinAs[account to chat.id] != callId) return@runOnUIThread
            val current = AccountInstance.getInstance(account).messagesController.getGroupCall(chat.id, false)?.call?.id
            if (current != null && current != callId) return@runOnUIThread
            // entiny: the old service has to finish tearing down before VoIPHelper accepts a new call
            if (VoIPService.getSharedInstance() != null) {
                if (attempts > 1) retryAfterRejection(account, chat, hash, attempts - 1, generation, callId)
                return@runOnUIThread
            }
            val fragment = LaunchActivity.getSafeLastFragment() ?: return@runOnUIThread
            if (fragment.currentAccount != account) return@runOnUIThread
            val activity = fragment.parentActivity ?: return@runOnUIThread
            VoIPHelper.startCall(chat, null, hash, false, true, activity, fragment, AccountInstance.getInstance(account))
        }, 400)
    }

    // entiny: live stories only accept inputPeerSelf as join_as, so the only choice is whether to join at all
    @JvmStatic
    fun allowLiveStoryJoin(owner: Any, context: Context, account: Int, dialogId: Long, call: TLGen_InputGroupCall?, retry: Runnable): Boolean {
        if (call == null || !GhostHelper.shouldHideLive(dialogId, account)) return true
        val generation = InuHooks.slotGeneration(account)
        when (storyDecisions[owner]) {
            STORY_ALLOWED -> return true
            STORY_DENIED, STORY_PENDING -> return false
        }
        when (InuConfig.GHOST_LIVE_FALLBACK.value) {
            InuConfig.GhostLiveFallbackItem.JOIN -> {
                storyDecisions[owner] = STORY_ALLOWED
                return true
            }
            InuConfig.GhostLiveFallbackItem.SKIP -> {
                storyDecisions[owner] = STORY_DENIED
                AndroidUtilities.runOnUIThread {
                    Toast.makeText(context, LocaleController.getString(R.string.InuGhostLiveSkipped), Toast.LENGTH_SHORT).show()
                }
                return false
            }
        }
        storyDecisions[owner] = STORY_PENDING
        AndroidUtilities.runOnUIThread {
            confirm(
                context, null, DarkThemeResourceProvider(),
                LocaleController.getString(R.string.InuGhostLiveAlertTitle),
                LocaleController.getString(R.string.InuGhostLiveAlertStory),
                LocaleController.getString(R.string.InuGhostLiveJoinAnyway),
                {
                    storyDecisions[owner] = STORY_ALLOWED
                    if (InuHooks.isCurrentSlot(account, generation)) retry.run()
                },
                { storyDecisions[owner] = STORY_DENIED },
            )
        }
        return false
    }

    private fun confirm(
        context: Context,
        fragment: BaseFragment?,
        resourcesProvider: Theme.ResourcesProvider?,
        title: CharSequence,
        message: CharSequence,
        positive: CharSequence,
        onConfirm: Runnable,
        onCancel: Runnable? = null,
    ) {
        var handled = false
        val dialog = AlertDialog.Builder(context, resourcesProvider)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(positive) { _, _ ->
                if (!handled) {
                    handled = true
                    onConfirm.run()
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel)) { _, _ ->
                if (!handled) {
                    handled = true
                    onCancel?.run()
                }
            }
            .create()
        val onDismiss = DialogInterface.OnDismissListener {
            if (!handled) {
                handled = true
                onCancel?.run()
            }
        }
        val host = fragment?.takeIf { it.parentActivity != null }
        val shown = try {
            if (host != null) {
                host.showDialog(dialog, onDismiss) != null
            } else {
                dialog.setOnDismissListener(onDismiss)
                dialog.show()
                true
            }
        } catch (e: Exception) {
            FileLog.e(e)
            false
        }
        if (!shown) onDismiss.onDismiss(dialog)
    }

    private fun showInfo(fragment: BaseFragment?, text: CharSequence) {
        val factory = if (fragment != null) BulletinFactory.of(fragment) else BulletinFactory.global()
        factory?.createSimpleBulletin(R.raw.info, text)?.show()
    }
}
