@file:Suppress("DEPRECATION")

package desu.inugram.helpers.dialogs

import android.app.Activity
import android.view.Gravity
import android.view.View
import desu.inugram.InuConfig
import desu.inugram.ui.drawer.DrawerProfileCell
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_stars
import org.telegram.ui.ActionBar.DrawerLayoutContainer
import org.telegram.ui.Components.AnimatedEmojiDrawable
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.SelectAnimatedEmojiDialog
import org.telegram.ui.Stars.StarGiftSheet
import org.telegram.ui.Stars.StarsController

internal object DrawerStatusDialog {
    private var statusPopup: SelectAnimatedEmojiDialog.SelectAnimatedEmojiDialogWindow? = null

    fun dismiss() {
        statusPopup?.dismiss()
        statusPopup = null
    }

    fun show(cell: DrawerProfileCell, drawerLayoutContainer: DrawerLayoutContainer) {
        if (statusPopup != null || SharedConfig.appLocked) return
        val fragment = drawerLayoutContainer.parentActionBarLayout?.lastFragment ?: return
        val account = UserConfig.selectedAccount
        val user = UserConfig.getInstance(account).getCurrentUser() ?: return
        val scrimDrawable = cell.status
        scrimDrawable.play()
        cell.getEmojiStatusLocation(AndroidUtilities.rectTmp2)
        val upwards = InuConfig.DRAWER_BOTTOM_ACCOUNTS.value
        val yoff = if (upwards) {
            val popupHeight = minOf(dp(410f - 16 - 64), (AndroidUtilities.displaySize.y * .75f).toInt())
            AndroidUtilities.rectTmp2.centerY() + dp(12f) - popupHeight - cell.height
        } else {
            -(cell.height - AndroidUtilities.rectTmp2.centerY()) - dp(16f)
        }
        var xoff = AndroidUtilities.rectTmp2.centerX()
        (cell.context as? Activity)?.window?.decorView?.rootWindowInsets?.let {
            xoff -= it.stableInsetLeft
        }
        val popupLayout = object : SelectAnimatedEmojiDialog(
            fragment,
            cell.context,
            true,
            xoff,
            if (upwards) SelectAnimatedEmojiDialog.TYPE_EMOJI_STATUS_TOP else SelectAnimatedEmojiDialog.TYPE_EMOJI_STATUS,
            true,
            null,
            if (upwards) 24 else 16,
        ) {
            override fun onSettings() {
                drawerLayoutContainer.inu_drawer?.closeDrawer(false)
            }

            override fun willApplyEmoji(
                view: View?,
                documentId: Long?,
                document: TLRPC.Document?,
                gift: TL_stars.TL_starGiftUnique?,
                until: Int?,
            ): Boolean {
                if (gift != null) {
                    val savedStarGift = StarsController.getInstance(account).findUserStarGift(gift.id)
                    return savedStarGift == null || MessagesController.getGlobalMainSettings().getInt("statusgiftpage", 0) >= 2
                }
                return true
            }

            override fun onEmojiSelected(
                emojiView: View?,
                documentId: Long?,
                document: TLRPC.Document?,
                gift: TL_stars.TL_starGiftUnique?,
                until: Int?,
            ) {
                val emojiStatus: TLRPC.EmojiStatus
                if (documentId == null) {
                    emojiStatus = TLRPC.TL_emojiStatusEmpty()
                } else if (gift != null) {
                    val savedStarGift = StarsController.getInstance(account).findUserStarGift(gift.id)
                    val prefs = MessagesController.getGlobalMainSettings()
                    val shownCount = prefs.getInt("statusgiftpage", 0)
                    if (savedStarGift != null && shownCount < 2) {
                        prefs.edit()
                            .putInt("statusgiftpage", shownCount + 1)
                            .apply()
                        StarGiftSheet(cell.context, account, UserConfig.getInstance(account).getClientUserId(), null)
                            .set(savedStarGift, null)
                            .setupWearPage()
                            .show()
                        dismiss()
                        return
                    }
                    val status = TLRPC.TL_inputEmojiStatusCollectible()
                    status.collectible_id = gift.id
                    if (until != null) {
                        status.flags = status.flags or 1
                        status.until = until
                    }
                    emojiStatus = status
                } else {
                    val status = TLRPC.TL_emojiStatus()
                    status.document_id = documentId
                    if (until != null) {
                        status.flags = status.flags or 1
                        status.until = until
                    }
                    emojiStatus = status
                }
                MessagesController.getInstance(account).updateEmojiStatus(emojiStatus, gift)
                dismiss()
            }
        }
        val emojiStatusUntil = DialogObject.getEmojiStatusUntil(user.emoji_status)
        if (emojiStatusUntil > 0) {
            popupLayout.setExpireDateHint(emojiStatusUntil)
        }
        val giftId = (user.emoji_status as? TLRPC.TL_emojiStatusCollectible)?.collectible_id
        popupLayout.setSelected(giftId ?: (scrimDrawable.drawable as? AnimatedEmojiDrawable)?.documentId)
        popupLayout.setSaveState(2)
        popupLayout.setScrimDrawable(scrimDrawable, cell.getEmojiStatusDrawableParent())
        val popup = object : SelectAnimatedEmojiDialog.SelectAnimatedEmojiDialogWindow(
            popupLayout,
            LayoutHelper.WRAP_CONTENT,
            LayoutHelper.WRAP_CONTENT,
        ) {
            override fun dismiss() {
                super.dismiss()
                statusPopup = null
            }
        }
        statusPopup = popup
        popup.showAsDropDown(cell, 0, yoff, Gravity.TOP)
        popup.dimBehind()
    }
}
