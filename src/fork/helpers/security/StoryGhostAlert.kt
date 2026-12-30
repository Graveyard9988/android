package desu.inugram.helpers.security

import android.content.Context
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.tl.TL_stories
import org.telegram.tlgen.*
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Stories.StoriesController
import org.telegram.ui.Stories.StoryViewer

object StoryGhostAlert {
    private var reopening: StoryViewer? = null

    @JvmStatic
    fun intercept(
        viewer: StoryViewer,
        account: Int,
        context: Context,
        storyItem: TL_stories.StoryItem?,
        peerIds: ArrayList<Long>?,
        position: Int,
        storiesList: StoriesController.StoriesList?,
        userStories: TLGen_PeerStories?,
        placeProvider: StoryViewer.PlaceProvider?,
        reversed: Boolean,
    ): Boolean {
        // entiny: only asks while ghost mode is on, for a view it would still send
        if (reopening === viewer || !InuConfig.GHOST_STORY_ALERT.value || !GhostHelper.isGhostActive()) return false
        if (GhostHelper.lockState(InuConfig.GHOST_HIDE_STORY_READ) == GhostHelper.OVERRIDE_NEVER) return false
        val dialogId = peerIds?.getOrNull(position) ?: return false
        if (dialogId == UserConfig.getInstance(account).clientUserId) return false
        if (!GhostHelper.isInGlobalScope(dialogId, account) || GhostHelper.shouldSuppress(dialogId, SuppressKind.STORY_READ, account)) return false
        if (!MessagesController.getInstance(account).storiesController.hasUnreadStories(dialogId)) return false

        val generation = InuHooks.slotGeneration(account)
        fun current() = InuHooks.isCurrentSlot(account, generation) && peerIds.getOrNull(position) == dialogId
        fun reopen() {
            if (!current()) return
            val previous = reopening
            reopening = viewer
            try {
                viewer.open(account, context, storyItem, peerIds, position, storiesList, userStories, placeProvider, reversed)
            } finally {
                reopening = previous
            }
        }

        AlertDialog.Builder(context)
            .setTitle(LocaleController.getString(R.string.InuStoryGhostAlertTitle))
            .setMessage(LocaleController.getString(R.string.InuStoryGhostAlertMessage))
            .setPositiveButton(LocaleController.getString(R.string.InuStoryGhostAlertEnable)) { _, _ ->
                if (!current() || !GhostHelper.isGhostActive() || !GhostHelper.isInGlobalScope(dialogId, account)) return@setPositiveButton
                if (GhostHelper.lockState(InuConfig.GHOST_HIDE_STORY_READ) == GhostHelper.OVERRIDE_NEVER) return@setPositiveButton
                InuConfig.GHOST_HIDE_STORY_READ.value = true
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainUserInfoChanged)
                if (GhostHelper.shouldSuppress(dialogId, SuppressKind.STORY_READ, account)) reopen()
            }
            .setNeutralButton(LocaleController.getString(R.string.InuStoryGhostAlertWatch)) { _, _ -> reopen() }
            .setNegativeButton(LocaleController.getString(R.string.InuStoryGhostAlertNever)) { _, _ ->
                if (!current()) return@setNegativeButton
                InuConfig.GHOST_STORY_ALERT.value = false
                reopen()
            }
            .show()
        return true
    }
}
