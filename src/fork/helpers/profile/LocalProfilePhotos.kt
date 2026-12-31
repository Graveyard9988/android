package desu.inugram.helpers.profile

import desu.inugram.InuConfig
import desu.inugram.helpers.InuPrefs
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.UserConfig

object LocalProfilePhotos {
    private val revision = java.util.concurrent.atomic.AtomicInteger()

    @JvmStatic
    fun generation() = revision.get()

    private fun prefs(account: Int) = InuPrefs.of("inu_local_profile_photos_$account")

    private fun key(account: Int, id: Long): String? {
        if (!InuConfig.LOCAL_PROFILE_PHOTOS.value || id <= 0 || account !in 0 until UserConfig.MAX_ACCOUNT_COUNT) return null
        val owner = UserConfig.getInstance(account).clientUserId
        if (owner == 0L || owner == id) return null
        return "${owner}_$id"
    }

    @JvmStatic
    fun hidden(account: Int, id: Long): Boolean {
        val key = key(account, id) ?: return false
        return prefs(account).getBoolean(key, false)
    }

    fun toggle(account: Int, id: Long) {
        val key = key(account, id) ?: return
        val prefs = prefs(account)
        val edit = prefs.edit()
        if (prefs.getBoolean(key, false)) edit.remove(key) else edit.putBoolean(key, true)
        edit.apply()
        revision.incrementAndGet()
        NotificationCenter.getInstance(account).postNotificationName(
            NotificationCenter.updateInterfaces, MessagesController.UPDATE_MASK_AVATAR,
        )
    }

    fun clearAccount(account: Int) {
        prefs(account).edit().clear().apply()
        revision.incrementAndGet()
    }
}
