package desu.inugram.ui.settings

import android.os.Bundle
import android.view.View
import desu.inugram.SearchRegistry
import desu.inugram.helpers.DialogPicker
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.chat.BlockedMessagesHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ChatObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.ProfileActivity

class HiddenSendersSettingsActivity : SettingsPageActivity() {

    private var shownIds: List<Long> = emptyList()

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuShadowBanList)

    override fun onFragmentCreate(): Boolean {
        val ok = super.onFragmentCreate()
        if (ok) preloadMissingPeers()
        return ok
    }

    override fun onResume() {
        super.onResume()
        listView?.adapter?.update(false)
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        val ids = BlockedMessagesHelper.getExtraHidden(currentAccount).sorted()
        shownIds = ids
        items.add(UItem.asButton(BUTTON_ADD, R.drawable.msg2_chats_add, LocaleController.getString(R.string.InuShadowBanAddFromChats)))
        if (ids.isNotEmpty()) {
            items.add(UItem.asHeader(LocaleController.getString(R.string.InuShadowBanList)))
            ids.forEachIndexed { index, peerId ->
                if (hasPeer(peerId)) {
                    items.add(UItem.asFilterChat(true, peerId))
                } else {
                    items.add(UItem.asButton(PEER_BASE + index, R.drawable.entiny_user_x, "ID $peerId"))
                }
            }
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuShadowBanListInfo)))
            items.add(UItem.asButton(BUTTON_CLEAR_ALL, R.drawable.msg_delete, LocaleController.getString(R.string.InuShadowBanClearAll)).red())
        } else {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuShadowBanEmpty)))
        }
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.viewType == UniversalAdapter.VIEW_TYPE_FILTER_CHAT && item.dialogId != 0L) {
            showPeerOptions(view, item.dialogId)
            return
        }
        when {
            item.id == BUTTON_ADD -> pickPeer()
            item.id == BUTTON_CLEAR_ALL -> confirmClearAll()
            item.id >= PEER_BASE -> {
                val peerId = shownIds.getOrNull(item.id - PEER_BASE) ?: return
                showPeerOptions(view, peerId)
            }
        }
    }

    private fun pickPeer() {
        DialogPicker.pick(this) { dialogId ->
            if (!canHidePeer(dialogId)) return@pick
            if (BlockedMessagesHelper.addExtraHidden(currentAccount, dialogId)) {
                preloadMissingPeers()
                listView?.adapter?.update(true)
            }
        }
    }

    private fun canHidePeer(dialogId: Long): Boolean {
        if (dialogId > 0) return dialogId != UserConfig.getInstance(currentAccount).clientUserId
        if (dialogId < 0) {
            val chat = MessagesController.getInstance(currentAccount).getChat(-dialogId)
            return ChatObject.isChannelAndNotMegaGroup(chat)
        }
        return false
    }

    private fun showPeerOptions(anchor: View, peerId: Long) {
        val opts = ItemOptions.makeOptions(this, anchor)
        if (hasPeer(peerId)) {
            opts.add(R.drawable.msg_openprofile, LocaleController.getString(R.string.OpenProfile)) {
                openProfile(peerId)
            }
        }
        opts.add(R.drawable.msg_delete, LocaleController.getString(R.string.InuShadowUnbanUser), true) {
            val name = peerName(peerId)
            BlockedMessagesHelper.removeExtraHidden(currentAccount, peerId)
            listView?.adapter?.update(true)
            BulletinFactory.of(this).createSimpleBulletin(
                R.raw.info,
                LocaleController.formatString(R.string.InuShadowBanRemoved, name),
                LocaleController.getString(R.string.Undo),
            ) {
                BlockedMessagesHelper.addExtraHidden(currentAccount, peerId)
                listView?.adapter?.update(true)
            }.show()
        }
        opts.show()
    }

    private fun openProfile(peerId: Long) {
        val args = Bundle().apply {
            if (peerId > 0) putLong("user_id", peerId) else putLong("chat_id", -peerId)
        }
        presentFragment(ProfileActivity(args))
    }

    private fun confirmClearAll() {
        val context = context ?: return
        AlertDialog.Builder(context, resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuShadowBanClearAll))
            .setMessage(LocaleController.getString(R.string.InuShadowBanClearAllConfirm))
            .setPositiveButton(LocaleController.getString(R.string.Delete)) { _, _ ->
                BlockedMessagesHelper.setExtraHidden(currentAccount, emptyList())
                listView?.adapter?.update(true)
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    private fun hasPeer(peerId: Long): Boolean {
        val controller = MessagesController.getInstance(currentAccount)
        return if (peerId > 0) controller.getUser(peerId) != null else controller.getChat(-peerId) != null
    }

    private fun peerName(peerId: Long): String {
        val controller = MessagesController.getInstance(currentAccount)
        val name = when {
            peerId > 0 -> controller.getUser(peerId)?.let(UserObject::getUserName)
            peerId < 0 -> controller.getChat(-peerId)?.title
            else -> null
        }
        return if (name.isNullOrBlank()) "ID $peerId" else name
    }

    // entiny: UserCell leaves the row blank if a comment spammer was evicted from memory, so hydrate from storage
    private fun preloadMissingPeers() {
        val account = currentAccount
        val controller = MessagesController.getInstance(account)
        val missingUsers = ArrayList<Long>()
        val missingChats = ArrayList<Long>()
        for (id in BlockedMessagesHelper.getExtraHidden(account)) {
            if (id > 0 && controller.getUser(id) == null) missingUsers.add(id)
            else if (id < 0 && controller.getChat(-id) == null) missingChats.add(-id)
        }
        if (missingUsers.isEmpty() && missingChats.isEmpty()) return
        val storage = MessagesStorage.getInstance(account)
        storage.storageQueue.postRunnable {
            val users = if (missingUsers.isNotEmpty()) storage.getUsers(missingUsers) else null
            val chats = if (missingChats.isNotEmpty()) storage.getChats(missingChats) else null
            if (users.isNullOrEmpty() && chats.isNullOrEmpty()) return@postRunnable
            AndroidUtilities.runOnUIThread {
                if (!users.isNullOrEmpty()) controller.putUsers(users, true)
                if (!chats.isNullOrEmpty()) controller.putChats(chats, true)
                listView?.adapter?.update(true)
            }
        }
    }

    companion object {
        private val BUTTON_ADD = InuUtils.generateId()
        private val BUTTON_CLEAR_ALL = InuUtils.generateId()
        private const val PEER_BASE = 27000

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "shadow-ban-list-page",
            titleRes = R.string.InuShadowBanList,
            iconRes = R.drawable.entiny_user_x,
            factory = ::HiddenSendersSettingsActivity,
            parentTitleRes = R.string.InuRootChats,
            autoCollect = false,
            entries = listOf(
                SearchRegistry.Entry("shadow-ban-add", R.string.InuShadowBanAddFromChats, BUTTON_ADD),
                SearchRegistry.Entry("shadow-ban-clear", R.string.InuShadowBanClearAll, BUTTON_CLEAR_ALL),
            ),
        )
    }
}
