package desu.inugram.helpers.feed

import org.telegram.messenger.UserConfig
import java.util.concurrent.atomic.AtomicIntegerArray

sealed class FeedScope {
    object Global : FeedScope()
}

object FeedChannelSet {
    private val generations = AtomicIntegerArray(UserConfig.MAX_ACCOUNT_COUNT)

    fun generation(account: Int): Int =
        if (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) generations.get(account) else 0

    fun invalidate(account: Int) {
        if (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) generations.incrementAndGet(account)
    }

    fun invalidateAll() {
        for (i in 0 until UserConfig.MAX_ACCOUNT_COUNT) generations.incrementAndGet(i)
    }
}
