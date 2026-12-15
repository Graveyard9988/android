package desu.inugram.callrec

import android.app.Activity
import android.content.Intent
import android.view.View
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.ui.settings.RadioItemOptions
import desu.inugram.ui.settings.SettingsPageActivity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class CallRecordingSettingsActivity : SettingsPageActivity() {

    private var sizeValue = ""

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuCallRecording)

    override fun onResume() {
        super.onResume()
        refreshSize()
    }

    private fun refreshSize() {
        Utilities.globalQueue.postRunnable {
            CallRecordingStorage.prune()
            val list = CallRecordingStorage.list()
            val value = if (list.isEmpty()) "" else AndroidUtilities.formatFileSize(list.sumOf { it.size })
            AndroidUtilities.runOnUIThread {
                if (value != sizeValue) {
                    sizeValue = value
                    listView?.adapter?.update(true)
                }
            }
        }
    }

    private fun keepLabel(days: Int): String = LocaleController.getString(
        when (days) {
            7 -> R.string.InuCallRecKeepWeek
            30 -> R.string.InuCallRecKeepMonth
            90 -> R.string.InuCallRecKeepMonths3
            else -> R.string.InuCallRecKeepForever
        }
    )

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(UItem.asTopView(LocaleController.getString(R.string.InuCallRecordingInfo), R.raw.utyan_call))
        items.add(
            UItem.asCheck(TOGGLE_ENABLED, LocaleController.getString(R.string.InuCallRecording))
                .setChecked(InuConfig.CALL_REC_ENABLED.value)
        )
        if (InuConfig.CALL_REC_ENABLED.value) {
            items.add(
                UItem.asCheck(TOGGLE_AUTO, LocaleController.getString(R.string.InuCallRecAuto))
                    .setChecked(InuConfig.CALL_REC_AUTO.value)
            )
            if (InuConfig.CALL_REC_AUTO.value) {
                val scope = InuConfig.CALL_REC_AUTO_SCOPE.value
                items.add(UItem.asShadow(null))
                items.add(UItem.asHeader(LocaleController.getString(R.string.InuCallRecAutoScope)))
                items.add(
                    UItem.asRadio(SCOPE_PRIVATE, LocaleController.getString(R.string.InuCallRecScopePrivate))
                        .setChecked(scope == "private")
                )
                items.add(
                    UItem.asRadio(SCOPE_GROUP, LocaleController.getString(R.string.InuCallRecScopeGroup))
                        .setChecked(scope == "group")
                )
                items.add(
                    UItem.asRadio(SCOPE_ALL, LocaleController.getString(R.string.InuCallRecScopeAll))
                        .setChecked(scope == "all")
                )
                items.add(
                    UItem.asRadio(SCOPE_CHATS, LocaleController.getString(R.string.InuCallRecScopeChats))
                        .setChecked(scope == "chats")
                )
                if (scope == "chats") {
                    items.add(
                        UItem.asButton(
                            BUTTON_CHATS, R.drawable.msg_groups,
                            LocaleController.getString(R.string.InuCallRecChats), CallRecordingChats.list(currentAccount).size.toString(),
                        )
                    )
                }
            }
            items.add(UItem.asShadow(null))

            val quality = CallRecordingQuality.current()
            items.add(UItem.asHeader(LocaleController.getString(R.string.InuCallRecVideoQuality)))
            items.add(
                UItem.asRadio(QUALITY_AUDIO, LocaleController.getString(R.string.InuCallRecQualityAudio))
                    .setChecked(quality == CallRecordingQuality.AUDIO_ONLY)
            )
            items.add(
                UItem.asRadio(QUALITY_SAVER, LocaleController.getString(R.string.InuCallRecQualitySaver))
                    .setChecked(quality == CallRecordingQuality.BATTERY_SAVER)
            )
            items.add(
                UItem.asRadio(QUALITY_HIGH, LocaleController.getString(R.string.InuCallRecQualityHigh))
                    .setChecked(quality == CallRecordingQuality.HIGH)
            )
        }
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuCallRecRecordingsHeader)))
        items.add(
            UItem.asButton(
                BUTTON_RECORDINGS, R.drawable.msg_calls,
                LocaleController.getString(R.string.InuCallRecordings), sizeValue,
            )
        )
        items.add(
            UItem.asButton(
                BUTTON_KEEP, R.drawable.msg_autodelete,
                LocaleController.getString(R.string.InuCallRecKeep), keepLabel(InuConfig.CALL_REC_KEEP_DAYS.value),
            )
        )
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuCallRecKeepInfo)))

        if (InuConfig.CALL_REC_ENABLED.value) {
            items.add(
                UItem.asButton(
                    BUTTON_FOLDER, R.drawable.msg_download,
                    LocaleController.getString(R.string.InuCallRecFolder),
                    if (CallRecordingMirror.isSet()) CallRecordingMirror.label() else LocaleController.getString(R.string.InuCallRecFolderNone),
                )
            )
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuCallRecFolderInfo)))
            items.add(
                UItem.asCheck(TOGGLE_CHAT_NOTICE, LocaleController.getString(R.string.InuCallRecChatNotice))
                    .setChecked(InuConfig.CALL_REC_CHAT_NOTICE.value)
            )
            items.add(
                UItem.asCheck(TOGGLE_NOTIFY, LocaleController.getString(R.string.InuCallRecNotify))
                    .setChecked(InuConfig.CALL_REC_NOTIFY.value)
            )
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuCallRecNotifyInfo)))
            if (CallAudioRecorder.opusAvailable()) {
                items.add(
                    UItem.asCheck(TOGGLE_OPUS, LocaleController.getString(R.string.InuCallRecOpus))
                        .setChecked(InuConfig.CALL_REC_OPUS.value)
                )
                items.add(UItem.asShadow(LocaleController.getString(R.string.InuCallRecOpusInfo)))
            }
        }
    }

    private fun launchFolderPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        )
        try {
            startActivityForResult(intent, REQ_FOLDER)
        } catch (e: Exception) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.ErrorOccurred)).show()
        }
    }

    private fun onFolderClick(view: View) {
        if (!CallRecordingMirror.isSet()) {
            launchFolderPicker()
            return
        }
        val options = ItemOptions.makeOptions(this, view)
        options.add(R.drawable.msg_edit, LocaleController.getString(R.string.InuCallRecFolderChange)) { launchFolderPicker() }
        options.add(R.drawable.msg_delete, LocaleController.getString(R.string.InuCallRecFolderClear)) {
            CallRecordingMirror.clear()
            listView?.adapter?.update(true)
        }
        options.show()
    }

    override fun onActivityResultFragment(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQ_FOLDER || resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        if (!CallRecordingMirror.choose(uri)) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.ErrorOccurred)).show()
        }
        listView?.adapter?.update(true)
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            TOGGLE_ENABLED -> InuConfig.CALL_REC_ENABLED.toggle()
            TOGGLE_AUTO -> InuConfig.CALL_REC_AUTO.toggle()
            TOGGLE_CHAT_NOTICE -> InuConfig.CALL_REC_CHAT_NOTICE.toggle()
            TOGGLE_NOTIFY -> InuConfig.CALL_REC_NOTIFY.toggle()
            TOGGLE_OPUS -> InuConfig.CALL_REC_OPUS.toggle()
            SCOPE_PRIVATE -> InuConfig.CALL_REC_AUTO_SCOPE.value = "private"
            SCOPE_GROUP -> InuConfig.CALL_REC_AUTO_SCOPE.value = "group"
            SCOPE_ALL -> InuConfig.CALL_REC_AUTO_SCOPE.value = "all"
            SCOPE_CHATS -> InuConfig.CALL_REC_AUTO_SCOPE.value = "chats"
            BUTTON_CHATS -> presentFragment(CallRecordingChatsActivity())
            BUTTON_FOLDER -> onFolderClick(view)
            BUTTON_RECORDINGS -> presentFragment(CallRecordingsListScreen())
            BUTTON_KEEP -> {
                val options = CallRecordingStorage.KEEP_DAYS_OPTIONS
                RadioItemOptions.show(
                    this, view,
                    options.map { keepLabel(it) },
                    options.indexOf(InuConfig.CALL_REC_KEEP_DAYS.value).coerceAtLeast(0),
                ) { which ->
                    InuConfig.CALL_REC_KEEP_DAYS.value = options[which]
                    listView?.adapter?.update(true)
                    refreshSize()
                }
            }
            QUALITY_AUDIO -> InuConfig.CALL_REC_QUALITY.value = CallRecordingQuality.AUDIO_ONLY.key
            QUALITY_SAVER -> InuConfig.CALL_REC_QUALITY.value = CallRecordingQuality.BATTERY_SAVER.key
            QUALITY_HIGH -> InuConfig.CALL_REC_QUALITY.value = CallRecordingQuality.HIGH.key
        }
    }

    companion object {
        private val TOGGLE_ENABLED = InuUtils.generateId()
        private val TOGGLE_AUTO = InuUtils.generateId()
        private val QUALITY_AUDIO = InuUtils.generateId()
        private val QUALITY_SAVER = InuUtils.generateId()
        private val QUALITY_HIGH = InuUtils.generateId()
        private val BUTTON_RECORDINGS = InuUtils.generateId()
        private val BUTTON_KEEP = InuUtils.generateId()
        private val SCOPE_PRIVATE = InuUtils.generateId()
        private val SCOPE_GROUP = InuUtils.generateId()
        private val SCOPE_ALL = InuUtils.generateId()
        private val SCOPE_CHATS = InuUtils.generateId()
        private val BUTTON_CHATS = InuUtils.generateId()
        private val BUTTON_FOLDER = InuUtils.generateId()
        private val TOGGLE_CHAT_NOTICE = InuUtils.generateId()
        private val TOGGLE_NOTIFY = InuUtils.generateId()
        private val TOGGLE_OPUS = InuUtils.generateId()
        private const val REQ_FOLDER = 4180

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "call-recording",
            titleRes = R.string.InuCallRecording,
            iconRes = R.drawable.entiny_phone,
            factory = ::CallRecordingSettingsActivity,
            aliases = listOf("call recording", "record calls", "calls"),
            entries = listOf(
                SearchRegistry.Entry("call-recording-enabled", R.string.InuCallRecording, TOGGLE_ENABLED),
                SearchRegistry.Entry("call-recording-auto", R.string.InuCallRecAuto, TOGGLE_AUTO, visible = { InuConfig.CALL_REC_ENABLED.value }),
                SearchRegistry.Entry("call-recording-scope", R.string.InuCallRecAutoScope, SCOPE_PRIVATE, visible = { InuConfig.CALL_REC_ENABLED.value && InuConfig.CALL_REC_AUTO.value }),
                SearchRegistry.Entry("call-recording-quality", R.string.InuCallRecVideoQuality, QUALITY_SAVER, visible = { InuConfig.CALL_REC_ENABLED.value }),
                SearchRegistry.Entry("call-recording-folder", R.string.InuCallRecFolder, BUTTON_FOLDER, visible = { InuConfig.CALL_REC_ENABLED.value }),
                SearchRegistry.Entry("call-recording-chat-notice", R.string.InuCallRecChatNotice, TOGGLE_CHAT_NOTICE, visible = { InuConfig.CALL_REC_ENABLED.value }),
                SearchRegistry.Entry("call-recording-notify", R.string.InuCallRecNotify, TOGGLE_NOTIFY, visible = { InuConfig.CALL_REC_ENABLED.value }),
                SearchRegistry.Entry("call-recording-opus", R.string.InuCallRecOpus, TOGGLE_OPUS, visible = { InuConfig.CALL_REC_ENABLED.value && CallAudioRecorder.opusAvailable() }),
                SearchRegistry.Entry("call-recording-list", R.string.InuCallRecordings, BUTTON_RECORDINGS),
                SearchRegistry.Entry("call-recording-keep", R.string.InuCallRecKeep, BUTTON_KEEP),
            ),
        )
    }
}
