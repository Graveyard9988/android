package desu.inugram.callrec

import desu.inugram.InuConfig

enum class CallRecordingQuality(val key: String, val width: Int, val height: Int, val framesPerSecond: Int, val bitRate: Int) {
    AUDIO_ONLY("audio", 0, 0, 0, 0),

    // entiny: 480x848 keeps the saver's rate above Android's minimum-quality floor, so the file really is half of high
    BATTERY_SAVER("saver", 480, 848, 15, 1_250_000),
    HIGH("high", 720, 1280, 30, 2_500_000);

    val recordsVideo: Boolean get() = this != AUDIO_ONLY

    companion object {
        fun of(key: String?): CallRecordingQuality = values().firstOrNull { it.key == key } ?: BATTERY_SAVER

        fun current(): CallRecordingQuality = of(InuConfig.CALL_REC_QUALITY.value)
    }
}
