package desu.inugram.ui.settings

import android.view.View
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.archive.ArchiveScope
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class AntiDeletionSettingsActivity : SettingsPageActivity() {

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuAntiDeletion)

    private fun photoQualities() = listOf(
        R.string.InuPhotoHistoryThumb, R.string.InuPhotoHistoryMedium, R.string.InuPhotoHistoryHigh,
    ).map { LocaleController.getString(it) }

    private fun showPhotoQuality() {
        val options = photoQualities()
        showDialog(RadioDialogBuilder(context ?: return, getResourceProvider())
            .setTitle(LocaleController.getString(R.string.InuPhotoHistoryQuality))
            .setItems(options.map { RadioDialogBuilder.Item(it) }, InuConfig.CONTACT_PHOTO_QUALITY.value) { _, index ->
                InuConfig.CONTACT_PHOTO_QUALITY.value = index
                listView?.adapter?.update(true)
            }.create())
    }

    private var deletedPreview: DeletedMessagePreviewCell? = null
    private var deletedMarkCell: DeletedMarkCell? = null

    override fun onResume() {
        super.onResume()
        listView?.adapter?.update(true)
    }

    private val keepGroup = ExpandableBoolGroup(
        LocaleController.getString(R.string.InuSelfDestructKeep),
        listOf(
            ExpandableBoolGroup.Option(R.string.InuSaveViewOnceMedia, InuConfig.SAVE_VIEW_ONCE_MEDIA, TOGGLE_SAVE_VIEW_ONCE_MEDIA),
            ExpandableBoolGroup.Option(R.string.InuSaveTimedMessages, InuConfig.SAVE_TIMED_MESSAGES, TOGGLE_SAVE_TIMED_MESSAGES),
            ExpandableBoolGroup.Option(R.string.InuSaveSelfDestructMedia, InuConfig.SAVE_SELF_DESTRUCT_MEDIA, TOGGLE_SAVE_SELF_DESTRUCT_MEDIA),
            ExpandableBoolGroup.Option(R.string.InuSaveSelfDestructText, InuConfig.SAVE_SELF_DESTRUCT_TEXT, TOGGLE_SAVE_SELF_DESTRUCT_TEXT),
        ),
        sectionId = SECTION_SELF_DESTRUCT_SAVE,
    ).apply { expanded = true }

    private val oneTimeToggles = listOf(
        ExpandableBoolGroup.Option(R.string.InuAutoSaveOneTime, InuConfig.AUTO_SAVE_ONE_TIME, TOGGLE_AUTO_SAVE_ONE_TIME),
        ExpandableBoolGroup.Option(R.string.InuViewOnceShowNormal, InuConfig.VIEW_ONCE_SHOW_NORMAL, TOGGLE_VIEW_ONCE_SHOW_NORMAL),
    )

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        if (InuConfig.SAVE_DELETED_MESSAGES.value) {
            if (deletedPreview == null) deletedPreview = DeletedMessagePreviewCell(this.context, this)
            items.add(UItem.asCustom(deletedPreview))
        }
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuSaveDeletedMessages)))
        items.add(
            mkTwoLineCheckItem(
                TOGGLE_SAVE_DELETED_MESSAGES,
                R.string.InuSaveDeletedMessages,
                R.string.InuSaveDeletedMessagesInfo,
                InuConfig.SAVE_DELETED_MESSAGES.value,
            )
        )
        if (InuConfig.SAVE_DELETED_MESSAGES.value) {
            if (deletedMarkCell == null) {
                deletedMarkCell = DeletedMarkCell(this.context) {
                    deletedPreview?.refresh()
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface)
                }
            }
            items.add(
                mkTwoLineCheckItem(
                    TOGGLE_DELETED_MESSAGES_TRANSPARENT,
                    R.string.InuDeletedMessagesTransparent,
                    R.string.InuDeletedMessagesTransparentInfo,
                    InuConfig.DELETED_MESSAGES_TRANSPARENT.value,
                )
            )
            items.add(UItem.asCustom(deletedMarkCell).apply { id = CELL_DELETED_MARK })
            items.add(UItem.asButton(BUTTON_ARCHIVE_SCOPE, R.drawable.entiny_search, LocaleController.getString(R.string.InuArchiveScope), ArchiveScopeActivity.summary(ArchiveScope.Kind.DELETED)))
            items.add(UItem.asShadow(SHADOW_SCOPE_DELETED, LocaleController.getString(R.string.InuArchiveScopeUserNote)))
            items.add(UItem.asCheck(TOGGLE_SAVE_DELETED_OWN, LocaleController.getString(R.string.InuSaveDeletedOwn)).setChecked(InuConfig.SAVE_DELETED_OWN.value))
            items.add(mkTwoLineCheckItem(TOGGLE_SKIP_DELETED_BOT, R.string.InuSkipDeletedBot, R.string.InuSkipDeletedBotInfo, InuConfig.SKIP_DELETED_BOT_MESSAGES.value))
            items.add(mkTwoLineCheckItem(TOGGLE_KEEP_DELETED_NOTIFICATIONS, R.string.InuKeepDeletedNotifications, R.string.InuKeepDeletedNotificationsInfo, InuConfig.KEEP_DELETED_NOTIFICATIONS.value))
            items.add(mkTwoLineCheckItem(TOGGLE_DISABLE_DELETED_REPLIES, R.string.InuDisableDeletedReplies, R.string.InuDisableDeletedRepliesInfo, InuConfig.DISABLE_DELETED_REPLIES.value))
            items.add(mkTwoLineCheckItem(TOGGLE_QUOTE_DELETED_REPLIES, R.string.InuQuoteDeletedReplies, R.string.InuQuoteDeletedRepliesInfo, InuConfig.QUOTE_DELETED_REPLIES.value))
            items.add(mkSplitCheckItem(TOGGLE_ARCHIVE_MEDIA_ENABLED, R.string.InuArchiveAttachmentsSave, R.string.InuArchiveAttachmentsInfo, InuConfig.ARCHIVE_MEDIA_ENABLED.value))
        }
        items.add(mkTwoLineCheckItem(TOGGLE_KEEP_REMOVED_CHATS, R.string.InuKeepRemovedChats, R.string.InuKeepRemovedChatsInfo, InuConfig.KEEP_REMOVED_CHATS.value))

        items.add(UItem.asShadow(null))
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuEditHistory)))
        items.add(
            mkTwoLineCheckItem(
                TOGGLE_SAVE_EDITED_MESSAGES,
                R.string.InuSaveEditedMessages,
                R.string.InuSaveEditedMessagesInfo,
                InuConfig.SAVE_EDITED_MESSAGES.value,
            )
        )
        if (InuConfig.SAVE_EDITED_MESSAGES.value) {
            items.add(UItem.asButton(BUTTON_SCOPE_EDITED, R.drawable.entiny_search, LocaleController.getString(R.string.InuArchiveScope), ArchiveScopeActivity.summary(ArchiveScope.Kind.EDITED)))
            items.add(UItem.asShadow(SHADOW_SCOPE_EDITED, LocaleController.getString(R.string.InuArchiveScopeUserNote)))
            items.add(
                mkTwoLineCheckItem(
                    TOGGLE_EDIT_HISTORY_DIFF,
                    R.string.InuEditHistoryDiff,
                    R.string.InuEditHistoryDiffInfo,
                    InuConfig.SHOW_EDIT_HISTORY_DIFF.value,
                )
            )
        }

        items.add(UItem.asShadow(null))
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuOneTimeHeader)))
        items.add(
            mkTwoLineCheckItem(
                TOGGLE_ONE_TIME_PEEK,
                R.string.InuOneTimePeek,
                R.string.InuOneTimePeekInfo,
                InuConfig.ONE_TIME_PEEK.value,
            )
        )
        keepGroup.addTo(items) { listView?.adapter?.update(true) }
        for (option in oneTimeToggles) {
            items.add(UItem.asCheck(option.id, LocaleController.getString(option.labelRes)).setChecked(option.config.value))
        }
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuStalkerSaved)))
        items.add(mkTwoLineCheckItem(
            TOGGLE_SAVE_LAST_SEEN, R.string.InuSaveLastSeen, R.string.InuSaveLastSeenInfo,
            InuConfig.SAVE_LAST_SEEN.value, slug = "save-confirmed-last-seen",
        ))
        items.add(mkTwoLineCheckItem(TOGGLE_SAVE_USER_INFO, R.string.InuSaveUserInfo, R.string.InuSaveUserInfoInfo, InuConfig.SAVE_USER_INFO.value, experimental = true))
        items.add(mkTwoLineCheckItem(TOGGLE_SAVE_CONTACT_PHOTOS, R.string.InuSaveContactPhotos, R.string.InuSaveContactPhotosInfo, InuConfig.SAVE_CONTACT_PHOTOS.value, experimental = true))
        if (InuConfig.SAVE_CONTACT_PHOTOS.value) {
            val quality = photoQualities().getOrNull(InuConfig.CONTACT_PHOTO_QUALITY.value)
            items.add(UItem.asButton(BUTTON_PHOTO_QUALITY, LocaleController.getString(R.string.InuPhotoHistoryQuality),
                quality ?: LocaleController.getString(R.string.InuPhotoHistoryThumb)))
        }
        items.add(mkTwoLineCheckItem(TOGGLE_SAVE_READ_TIME, R.string.InuSaveReadTime, R.string.InuSaveReadTimeInfo, InuConfig.SAVE_READ_TIME.value, experimental = true))
        items.add(mkTwoLineCheckItem(TOGGLE_READ_NOTIFICATIONS, R.string.InuReadNotifications, 0, InuConfig.READ_NOTIFICATIONS.value, slug = "read-notifications"))
        items.add(mkTwoLineCheckItem(TOGGLE_GROUP_READ_NOTIFICATIONS, R.string.InuGroupReadNotifications, 0, InuConfig.GROUP_READ_NOTIFICATIONS.value, slug = "group-read-notifications"))
        items.add(mkTwoLineCheckItem(TOGGLE_READ_NOTIFICATIONS_PICKED, R.string.InuReadNotificationsPicked, 0, InuConfig.READ_NOTIFICATIONS_PICKED.value, slug = "read-notifications-picked"))
        items.add(mkTwoLineCheckItem(TOGGLE_NOTIFY_ON_READ, R.string.InuNotifyOnRead, R.string.InuNotifyOnReadInfo, InuConfig.NOTIFY_ON_READ.value, slug = "notify-on-read"))
        items.add(UItem.asShadow(null))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (keepGroup.handleClick(item, view) { listView?.adapter?.update(true) }) return
        val toggle = oneTimeToggles.firstOrNull { it.id == item.id }
        if (toggle != null) {
            toggle.config.toggle()
            listView?.adapter?.update(true)
            return
        }
        when (item.id) {
            TOGGLE_ONE_TIME_PEEK -> view.updateSettingsCheck(InuConfig.ONE_TIME_PEEK.toggle())
            TOGGLE_SAVE_DELETED_MESSAGES -> {
                val new = InuConfig.SAVE_DELETED_MESSAGES.toggle()
                if (new) desu.inugram.helpers.media.UltraLite.restore()
                view.updateSettingsCheck(new)
                listView?.adapter?.update(true)
            }
            TOGGLE_SAVE_EDITED_MESSAGES -> {
                val new = InuConfig.SAVE_EDITED_MESSAGES.toggle()
                if (new) desu.inugram.helpers.media.UltraLite.restore()
                view.updateSettingsCheck(new)
                listView?.adapter?.update(true)
            }
            TOGGLE_EDIT_HISTORY_DIFF -> {
                view.updateSettingsCheck(InuConfig.SHOW_EDIT_HISTORY_DIFF.toggle())
            }
            TOGGLE_DELETED_MESSAGES_TRANSPARENT -> {
                val new = InuConfig.DELETED_MESSAGES_TRANSPARENT.toggle()
                view.updateSettingsCheck(new)
                deletedPreview?.refresh()
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface)
            }
            BUTTON_ARCHIVE_SCOPE -> presentFragment(ArchiveScopeActivity(ArchiveScope.Kind.DELETED))
            BUTTON_SCOPE_EDITED -> presentFragment(ArchiveScopeActivity(ArchiveScope.Kind.EDITED))
            TOGGLE_ARCHIVE_MEDIA_ENABLED -> {
                val isSwitch = view.isSettingsSwitchClick(x)
                if (isSwitch) view.updateSettingsCheck(InuConfig.ARCHIVE_MEDIA_ENABLED.toggle())
                else presentFragment(ArchiveLimitsActivity())
            }
            TOGGLE_SAVE_DELETED_OWN -> {
                InuConfig.SAVE_DELETED_OWN.toggle()
                listView?.adapter?.update(true)
            }
            TOGGLE_SKIP_DELETED_BOT -> view.updateSettingsCheck(InuConfig.SKIP_DELETED_BOT_MESSAGES.toggle())
            TOGGLE_KEEP_DELETED_NOTIFICATIONS -> view.updateSettingsCheck(InuConfig.KEEP_DELETED_NOTIFICATIONS.toggle())
            TOGGLE_DISABLE_DELETED_REPLIES -> view.updateSettingsCheck(InuConfig.DISABLE_DELETED_REPLIES.toggle())
            TOGGLE_QUOTE_DELETED_REPLIES -> view.updateSettingsCheck(InuConfig.QUOTE_DELETED_REPLIES.toggle())
            TOGGLE_KEEP_REMOVED_CHATS -> view.updateSettingsCheck(InuConfig.KEEP_REMOVED_CHATS.toggle())
            TOGGLE_SAVE_LAST_SEEN -> view.updateSettingsCheck(InuConfig.SAVE_LAST_SEEN.toggle())
            TOGGLE_SAVE_USER_INFO -> view.updateSettingsCheck(InuConfig.SAVE_USER_INFO.toggle())
            TOGGLE_SAVE_CONTACT_PHOTOS -> {
                view.updateSettingsCheck(InuConfig.SAVE_CONTACT_PHOTOS.toggle())
                listView?.adapter?.update(true)
            }
            BUTTON_PHOTO_QUALITY -> showPhotoQuality()
            TOGGLE_SAVE_READ_TIME -> view.updateSettingsCheck(InuConfig.SAVE_READ_TIME.toggle())
            TOGGLE_READ_NOTIFICATIONS -> {
                view.updateSettingsCheck(InuConfig.READ_NOTIFICATIONS.toggle())
                desu.inugram.helpers.chat.ReadNotifications.preferencesChanged()
            }
            TOGGLE_GROUP_READ_NOTIFICATIONS -> {
                view.updateSettingsCheck(InuConfig.GROUP_READ_NOTIFICATIONS.toggle())
                desu.inugram.helpers.chat.ReadNotifications.preferencesChanged()
            }
            TOGGLE_READ_NOTIFICATIONS_PICKED -> {
                view.updateSettingsCheck(InuConfig.READ_NOTIFICATIONS_PICKED.toggle())
                desu.inugram.helpers.chat.ReadNotifications.preferencesChanged()
            }
            TOGGLE_NOTIFY_ON_READ -> view.updateSettingsCheck(InuConfig.NOTIFY_ON_READ.toggle())
        }
    }

    companion object {
        private val TOGGLE_SAVE_DELETED_MESSAGES = InuUtils.generateId()
        private val TOGGLE_SKIP_DELETED_BOT = InuUtils.generateId()
        private val TOGGLE_KEEP_DELETED_NOTIFICATIONS = InuUtils.generateId()
        private val TOGGLE_DISABLE_DELETED_REPLIES = InuUtils.generateId()
        private val TOGGLE_QUOTE_DELETED_REPLIES = InuUtils.generateId()
        private val TOGGLE_DELETED_MESSAGES_TRANSPARENT = InuUtils.generateId()
        private val CELL_DELETED_MARK = InuUtils.generateId()
        private val BUTTON_ARCHIVE_SCOPE = InuUtils.generateId()
        private val BUTTON_SCOPE_EDITED = InuUtils.generateId()
        private val SHADOW_SCOPE_DELETED = InuUtils.generateId()
        private val SHADOW_SCOPE_EDITED = InuUtils.generateId()
        private val TOGGLE_ARCHIVE_MEDIA_ENABLED = InuUtils.generateId()
        private val TOGGLE_SAVE_DELETED_OWN = InuUtils.generateId()
        private val TOGGLE_KEEP_REMOVED_CHATS = InuUtils.generateId()
        private val TOGGLE_SAVE_EDITED_MESSAGES = InuUtils.generateId()
        private val TOGGLE_EDIT_HISTORY_DIFF = InuUtils.generateId()
        private val TOGGLE_SAVE_SELF_DESTRUCT_MEDIA = InuUtils.generateId()
        private val TOGGLE_SAVE_SELF_DESTRUCT_TEXT = InuUtils.generateId()
        private val TOGGLE_SAVE_VIEW_ONCE_MEDIA = InuUtils.generateId()
        private val TOGGLE_SAVE_TIMED_MESSAGES = InuUtils.generateId()
        private val TOGGLE_VIEW_ONCE_SHOW_NORMAL = InuUtils.generateId()
        private val TOGGLE_ONE_TIME_PEEK = InuUtils.generateId()
        private val TOGGLE_AUTO_SAVE_ONE_TIME = InuUtils.generateId()
        private val SECTION_SELF_DESTRUCT_SAVE = InuUtils.generateId()
        private val TOGGLE_SAVE_LAST_SEEN = InuUtils.generateId()
        private val TOGGLE_SAVE_USER_INFO = InuUtils.generateId()
        private val BUTTON_PHOTO_QUALITY = InuUtils.generateId()
        private val TOGGLE_SAVE_CONTACT_PHOTOS = InuUtils.generateId()
        private val TOGGLE_SAVE_READ_TIME = InuUtils.generateId()
        private val TOGGLE_READ_NOTIFICATIONS = InuUtils.generateId()
        private val TOGGLE_GROUP_READ_NOTIFICATIONS = InuUtils.generateId()
        private val TOGGLE_READ_NOTIFICATIONS_PICKED = InuUtils.generateId()
        private val TOGGLE_NOTIFY_ON_READ = InuUtils.generateId()

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "anti-deletion",
            titleRes = R.string.InuAntiDeletion,
            iconRes = R.drawable.entiny_anti_deletion,
            factory = ::AntiDeletionSettingsActivity,
            parentTitleRes = R.string.InuRootPrivacy,
            entries = listOf(
                SearchRegistry.Entry("photo-history-quality", R.string.InuPhotoHistoryQuality, BUTTON_PHOTO_QUALITY),
                SearchRegistry.Entry("archive-scope", R.string.InuArchiveScope, BUTTON_ARCHIVE_SCOPE),
                SearchRegistry.Entry("archive-scope-edited", R.string.InuArchiveScope, BUTTON_SCOPE_EDITED),
                SearchRegistry.Entry("archive-media-enabled", R.string.InuArchiveAttachmentsSave, TOGGLE_ARCHIVE_MEDIA_ENABLED, listOf("archive-scope-media")),
                SearchRegistry.Entry("save-deleted-messages", R.string.InuSaveDeletedMessages, TOGGLE_SAVE_DELETED_MESSAGES),
                SearchRegistry.Entry("deleted-transparent", R.string.InuDeletedMessagesTransparent, TOGGLE_DELETED_MESSAGES_TRANSPARENT),
                SearchRegistry.Entry("deleted-mark", R.string.InuDeletedMark, CELL_DELETED_MARK),
                SearchRegistry.Entry("save-deleted-own", R.string.InuSaveDeletedOwn, TOGGLE_SAVE_DELETED_OWN),
                SearchRegistry.Entry("skip-deleted-bot-messages", R.string.InuSkipDeletedBot, TOGGLE_SKIP_DELETED_BOT),
                SearchRegistry.Entry("keep-deleted-notifications", R.string.InuKeepDeletedNotifications, TOGGLE_KEEP_DELETED_NOTIFICATIONS),
                SearchRegistry.Entry("disable-deleted-replies", R.string.InuDisableDeletedReplies, TOGGLE_DISABLE_DELETED_REPLIES),
                SearchRegistry.Entry("quote-deleted-replies", R.string.InuQuoteDeletedReplies, TOGGLE_QUOTE_DELETED_REPLIES),
                SearchRegistry.Entry("keep-removed-chats", R.string.InuKeepRemovedChats, TOGGLE_KEEP_REMOVED_CHATS),
                SearchRegistry.Entry("save-edited-messages", R.string.InuSaveEditedMessages, TOGGLE_SAVE_EDITED_MESSAGES),
                SearchRegistry.Entry("edit-history-diff", R.string.InuEditHistoryDiff, TOGGLE_EDIT_HISTORY_DIFF),
                SearchRegistry.Entry("self-destruct-save", R.string.InuSelfDestructMedia, SECTION_SELF_DESTRUCT_SAVE),
                SearchRegistry.Entry("save-view-once-media", R.string.InuSaveViewOnceMedia, TOGGLE_SAVE_VIEW_ONCE_MEDIA),
                SearchRegistry.Entry("save-timed-messages", R.string.InuSaveTimedMessages, TOGGLE_SAVE_TIMED_MESSAGES),
                SearchRegistry.Entry("save-self-destruct-media", R.string.InuSaveSelfDestructMedia, TOGGLE_SAVE_SELF_DESTRUCT_MEDIA),
                SearchRegistry.Entry("save-self-destruct-text", R.string.InuSaveSelfDestructText, TOGGLE_SAVE_SELF_DESTRUCT_TEXT),
                SearchRegistry.Entry("view-once-show-normal", R.string.InuViewOnceShowNormal, TOGGLE_VIEW_ONCE_SHOW_NORMAL),
                SearchRegistry.Entry("one-time-peek", R.string.InuOneTimePeek, TOGGLE_ONE_TIME_PEEK),
                SearchRegistry.Entry("auto-save-one-time", R.string.InuAutoSaveOneTime, TOGGLE_AUTO_SAVE_ONE_TIME),
                SearchRegistry.Entry("save-confirmed-last-seen", R.string.InuSaveLastSeen, TOGGLE_SAVE_LAST_SEEN),
                SearchRegistry.Entry("save-user-info", R.string.InuSaveUserInfo, TOGGLE_SAVE_USER_INFO),
                SearchRegistry.Entry("save-contact-photos", R.string.InuSaveContactPhotos, TOGGLE_SAVE_CONTACT_PHOTOS),
                SearchRegistry.Entry("save-read-time", R.string.InuSaveReadTime, TOGGLE_SAVE_READ_TIME, Schemas.LEGACY_ENTRY_SLUGS["save-read-time"].orEmpty()),
                SearchRegistry.Entry("read-notifications", R.string.InuReadNotifications, TOGGLE_READ_NOTIFICATIONS),
                SearchRegistry.Entry("group-read-notifications", R.string.InuGroupReadNotifications, TOGGLE_GROUP_READ_NOTIFICATIONS),
                SearchRegistry.Entry("read-notifications-picked", R.string.InuReadNotificationsPicked, TOGGLE_READ_NOTIFICATIONS_PICKED),
                SearchRegistry.Entry("notify-on-read", R.string.InuNotifyOnRead, TOGGLE_NOTIFY_ON_READ),
            ),
        )
    }
}
