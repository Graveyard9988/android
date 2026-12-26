package desu.inugram.helpers.archive

import desu.inugram.InuConfig
import desu.inugram.InuHooks
import desu.inugram.ui.settings.RadioDialogBuilder
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory

object ArchiveExclusionHelper {
    private val OPTIONS = arrayOf(
        ArchiveScope.Override.DEFAULT,
        ArchiveScope.Override.NEVER,
        ArchiveScope.Override.ALWAYS,
    )

    @JvmStatic
    fun canToggle(account: Int, dialogId: Long, kind: ArchiveScope.Kind): Boolean {
        val enabled = when (kind) {
            ArchiveScope.Kind.DELETED -> InuConfig.SAVE_DELETED_MESSAGES.value
            ArchiveScope.Kind.EDITED -> InuConfig.SAVE_EDITED_MESSAGES.value
        }
        if (!enabled) return false
        if (dialogId == 0L || DialogObject.isEncryptedDialog(dialogId)) return false
        return dialogId != UserConfig.getInstance(account).clientUserId
    }

    @JvmStatic
    fun showDialog(fragment: BaseFragment, account: Int, dialogId: Long, kind: ArchiveScope.Kind) {
        if (!canToggle(account, dialogId, kind)) return
        val context = fragment.parentActivity ?: return
        val generation = InuHooks.slotGeneration(account)
        val current = ArchiveScope.overrideOf(account, kind, dialogId)
        val defaultAllows = ArchiveScope.defaultAllows(account, dialogId, kind)
        val title = LocaleController.getString(
            if (kind == ArchiveScope.Kind.DELETED) R.string.InuDeleteExclusion else R.string.InuEditExclusion
        )
        val builder = RadioDialogBuilder(context, fragment.resourceProvider)
            .setTitle(title)
            .setItems(OPTIONS.map { RadioDialogBuilder.Item(optionLabel(it, defaultAllows)) }, OPTIONS.indexOf(current)) { _, which ->
                val chosen = OPTIONS[which]
                if (chosen == current || !InuHooks.isCurrentSlot(account, generation)) return@setItems
                ArchiveScope.setOverride(account, kind, dialogId, chosen)
                if (BulletinFactory.canShowBulletin(fragment)) {
                    BulletinFactory.of(fragment)
                        .createSimpleBulletin(R.raw.info, title, optionLabel(chosen, defaultAllows))
                        .show()
                }
            }
        if (DialogObject.isUserDialog(dialogId)) {
            builder.setSubtitle(LocaleController.getString(R.string.InuArchiveExclusionUserNote))
        }
        fragment.showDialog(builder.create())
    }

    private fun optionLabel(override: ArchiveScope.Override, defaultAllows: Boolean): String = LocaleController.getString(
        when (override) {
            ArchiveScope.Override.DEFAULT ->
                if (defaultAllows) R.string.InuArchiveExclusionDefaultAlways else R.string.InuArchiveExclusionDefaultNever
            ArchiveScope.Override.NEVER -> R.string.InuArchiveExclusionNever
            ArchiveScope.Override.ALWAYS -> R.string.InuArchiveExclusionAlways
        }
    )
}
