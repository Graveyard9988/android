package desu.inugram.callrec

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
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            TOGGLE_ENABLED -> InuConfig.CALL_REC_ENABLED.toggle()
            TOGGLE_AUTO -> InuConfig.CALL_REC_AUTO.toggle()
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
                SearchRegistry.Entry("call-recording-quality", R.string.InuCallRecVideoQuality, QUALITY_SAVER, visible = { InuConfig.CALL_REC_ENABLED.value }),
                SearchRegistry.Entry("call-recording-list", R.string.InuCallRecordings, BUTTON_RECORDINGS),
                SearchRegistry.Entry("call-recording-keep", R.string.InuCallRecKeep, BUTTON_KEEP),
            ),
        )
    }
}
