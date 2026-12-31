package desu.inugram.helpers.security

import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import androidx.core.content.ContextCompat
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.ui.settings.RadioDialogBuilder
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.SimpleTextView
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ColoredImageSpan
import java.util.WeakHashMap

internal object GhostUiHelper {

    private const val ROW_READ = 0
    private const val ROW_TYPING = 1
    private const val ROW_LIVE = 2
    private const val ROW_MARK_READ = 3

    private val ghostTitleDrawables = WeakHashMap<SimpleTextView, Drawable>()

    fun applyChatTitleGhost(parentFragment: ChatActivity?, titleTextView: SimpleTextView?) {
        if (titleTextView == null) return
        val current = titleTextView.leftDrawable
        val owned = ghostTitleDrawables[titleTextView]
        if (current != null && current !== owned) return
        val dialogId = parentFragment?.dialogId ?: 0L
        if (parentFragment != null && !InuConfig.GHOST_HIDE_APP_BAR_ICON.value &&
            GhostHelper.isHidingActivityForDialog(dialogId, parentFragment.currentAccount)) {
            val ghost = owned ?: ContextCompat.getDrawable(titleTextView.context, R.drawable.inu_ghost_filled)?.mutate()?.also {
                it.setBounds(0, 0, AndroidUtilities.dp(15f), AndroidUtilities.dp(15f))
                ghostTitleDrawables[titleTextView] = it
            }
            if (ghost != null) {
                val color = Theme.getColor(Theme.key_actionBarDefaultSubtitle, parentFragment.resourceProvider)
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

    // entiny: dialogs-list counterpart of applyChatTitleGhost; folded into the name text so DialogCell's ellipsize pass absorbs it
    fun applyDialogListGhost(name: CharSequence?, dialogId: Long, account: Int): CharSequence? {
        if (name == null || dialogId == 0L || InuConfig.GHOST_HIDE_DIALOG_LIST_ICON.value ||
            !GhostHelper.isHidingActivityForDialog(dialogId, account)) return name
        val ssb = SpannableStringBuilder("  ").append(name)
        val span = ColoredImageSpan(R.drawable.inu_ghost_filled, ColoredImageSpan.ALIGN_CENTER).apply {
            setSize(AndroidUtilities.dp(15f))
            setTranslateX(AndroidUtilities.dp(-2f).toFloat())
            setOverrideColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
        }
        ssb.setSpan(span, 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return ssb
    }

    fun overrideLabel(state: Int): String = LocaleController.getString(
        when (state) {
            GhostHelper.OVERRIDE_ALWAYS -> R.string.InuGhostOverrideAlways
            GhostHelper.OVERRIDE_NEVER -> R.string.InuGhostOverrideNever
            else -> R.string.InuGhostOverrideDefault
        }
    )

    fun overrideSummary(dialogId: Long, account: Int): String {
        val o = GhostHelper.getChatOverride(dialogId, account)
        return LocaleController.formatString(R.string.InuGhostOverrideRead, overrideLabel(o.read)) + ", " +
            LocaleController.formatString(R.string.InuGhostOverrideTyping, overrideLabel(o.typing)) + ", " +
            LocaleController.formatString(R.string.InuGhostOverrideLive, overrideLabel(o.live))
    }

    fun showChatOverridesDialog(fragment: BaseFragment, account: Int, dialogId: Long, onChanged: Runnable? = null) {
        val context = fragment.parentActivity ?: return
        if (dialogId == 0L) return
        val generation = InuHooks.slotGeneration(account)
        val o = GhostHelper.getChatOverride(dialogId, account)
        val rows = arrayListOf<CharSequence>(
            LocaleController.formatString(R.string.InuGhostOverrideRead, overrideLabel(o.read)),
            LocaleController.formatString(R.string.InuGhostOverrideTyping, overrideLabel(o.typing)),
            LocaleController.formatString(R.string.InuGhostOverrideLive, overrideLabel(o.live)),
        )
        if (!DialogObject.isEncryptedDialog(dialogId) && GhostHelper.shouldSuppressRead(dialogId, account)) {
            rows.add(LocaleController.getString(R.string.InuMarkChatAsRead))
        }
        fragment.showDialog(
            AlertDialog.Builder(context, fragment.resourceProvider)
                .setTitle(LocaleController.getString(R.string.InuGhostMode))
                .setItems(rows.toTypedArray()) { _, which ->
                    when (which) {
                        ROW_READ, ROW_TYPING, ROW_LIVE -> pickOverrideState(fragment, account, generation, dialogId, which, onChanged)
                        ROW_MARK_READ -> {
                            if (!InuHooks.isCurrentSlot(account, generation)) return@setItems
                            GhostLocalReadHelper.markDialogAsRead(account, dialogId)
                            BulletinFactory.of(fragment)
                                .createSimpleBulletin(R.raw.contact_check, LocaleController.getString(R.string.InuMarkChatAsReadDone))
                                .show()
                        }
                    }
                }
                .create()
        )
    }

    private fun pickOverrideState(fragment: BaseFragment, account: Int, generation: Long, dialogId: Long, row: Int, onChanged: Runnable?) {
        val context = fragment.parentActivity ?: return
        val o = GhostHelper.getChatOverride(dialogId, account)
        val states = intArrayOf(GhostHelper.OVERRIDE_DEFAULT, GhostHelper.OVERRIDE_ALWAYS, GhostHelper.OVERRIDE_NEVER)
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
                    if (!InuHooks.isCurrentSlot(account, generation)) return@setItems
                    val state = states[which]
                    val latest = GhostHelper.getChatOverride(dialogId, account)
                    when (row) {
                        ROW_READ -> GhostHelper.updateOverride(account, dialogId, state, latest.typing, latest.live)
                        ROW_TYPING -> GhostHelper.updateOverride(account, dialogId, latest.read, state, latest.live)
                        else -> GhostHelper.updateOverride(account, dialogId, latest.read, latest.typing, state)
                    }
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainUserInfoChanged)
                    GhostHelper.postInterfacesUpdate()
                    onChanged?.run()
                }
                .create()
        )
    }
}
