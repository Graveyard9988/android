package desu.inugram.helpers.player

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import desu.inugram.helpers.media.SleepTimerHelper
import desu.inugram.ui.SleepTimerDialog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.LocaleController.getString as str
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.LaunchActivity

internal object Md3PlayerSheetMenu {
    fun show(
        container: ViewGroup,
        anchor: View,
        activity: LaunchActivity,
        root: FrameLayout,
        mo: MessageObject,
        colors: Md3PlayerColors,
        rp: Theme.ResourcesProvider?,
        onToggleProfile: () -> Unit,
        onDismissImmediately: () -> Unit,
        onOpenClassic: () -> Unit,
    ): ItemOptions {
        val noForwards = Md3PlayerActions.noForwards(mo)
        val provider = colors.provider(rp)
        val o = ItemOptions.makeOptions(container, provider, anchor, true)
        if (!noForwards) {
            val sub = o.makeSwipeback()
            sub.add(R.drawable.ic_ab_back, str(R.string.Back)) { o.closeSwipeback() }
            sub.addGap()
            sub.addIf(!Md3PlayerActions.isSavedToProfile(mo), R.drawable.left_status_profile, str(R.string.AudioSaveToMyProfile)) {
                o.dismiss()
                onToggleProfile()
            }
            sub.addIf(mo.id > 0, R.drawable.msg_saved, str(R.string.AudioSaveToSavedMessages)) {
                o.dismiss()
                Md3PlayerActions.saveToSavedMessages(mo)
            }
            sub.add(R.drawable.menu_download_round, str(R.string.AudioSaveToMusicFolder)) {
                o.dismiss()
                Md3PlayerActions.saveToMusic(activity, mo, root, provider)
            }
            o.add(R.drawable.msg_stories_save, str(R.string.AudioSaveTo)) { o.openSwipeback(sub) }
            o.getLast()?.setRightIcon(R.drawable.msg_arrowright)
            o.add(R.drawable.msg_forward, str(R.string.Forward)) {
                o.dismiss()
                onDismissImmediately()
                Md3PlayerActions.forward(activity, mo)
            }
        } else {
            o.add(R.drawable.menu_download_round, str(R.string.AudioSaveToMusicFolder)) {
                o.dismiss()
                Md3PlayerActions.saveToMusic(activity, mo, root, provider)
            }
        }
        o.add(R.drawable.msg_shareout, str(R.string.ShareFile)) {
            o.dismiss()
            Md3PlayerActions.share(activity, mo)
        }
        o.addIf(mo.id > 0, R.drawable.msg_message, str(R.string.ShowInChat)) {
            o.dismiss()
            onDismissImmediately()
            Md3PlayerActions.showInChat(activity, mo)
        }
        o.addGap()
        val sleepTimerRemaining = if (SleepTimerHelper.isActive()) SleepTimerHelper.formatRemaining() else str(R.string.InuSleepTimerOff)
        o.add(R.drawable.menu_feature_hourglass, str(R.string.InuSleepTimer) + " · " + sleepTimerRemaining) {
            o.dismiss()
            SleepTimerDialog.show(activity, provider)
        }
        o.add(R.drawable.msg_filled_data_music, str(R.string.InuMd3PlayerClassic)) {
            o.dismiss()
            onOpenClassic()
        }
        o.setGravity(if (LocaleController.isRTL) Gravity.LEFT else Gravity.RIGHT)
        o.show()
        return o
    }
}
