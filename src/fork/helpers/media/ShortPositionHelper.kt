package desu.inugram.helpers.media

import desu.inugram.InuConfig
import org.telegram.messenger.MessageObject

object ShortPositionHelper {
    private const val SHORT_SECONDS = 10

    @JvmStatic
    fun minSeconds(stock: Int): Int = if (InuConfig.REMEMBER_SHORT_POSITION.value) minOf(stock, SHORT_SECONDS) else stock

    // entiny: a finished track must lose its saved position, or repeat-one resumes at the last second
    @JvmStatic
    fun remembersShortVoice(message: MessageObject): Boolean =
        InuConfig.REMEMBER_SHORT_POSITION.value && message.duration >= SHORT_SECONDS &&
            (message.isVoice && message.duration < 5 * 60 || message.isMusic && message.duration < 10 * 60)
}
