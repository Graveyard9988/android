package desu.inugram.helpers.archive

import android.content.Context
import org.telegram.messenger.ApplicationLoader

// entiny: "burn" revokes your own message for the other side, and the remembered id makes the keep path hold your local copy whatever the anti-deletion switches say
object BurnHelper {
    private val prefs by lazy { ApplicationLoader.applicationContext.getSharedPreferences("inugram_burned", Context.MODE_PRIVATE) }

    private fun key(account: Int, dialogId: Long, id: Int) = "$account:$dialogId:$id"

    fun clearAccount(account: Int) {
        val editor = prefs.edit()
        for (key in prefs.all.keys) {
            if (key.startsWith("$account:")) editor.remove(key)
        }
        editor.apply()
    }

    @JvmStatic
    fun mark(account: Int, dialogId: Long, id: Int) {
        prefs.edit().putBoolean(key(account, dialogId, id), true).apply()
    }

    @JvmStatic
    fun isBurned(account: Int, dialogId: Long, id: Int): Boolean = id > 0 && prefs.getBoolean(key(account, dialogId, id), false)

    @JvmStatic
    fun anyBurned(account: Int, dialogId: Long, ids: List<Int>): Boolean = ids.any { isBurned(account, dialogId, it) }

    @JvmStatic
    fun forget(account: Int, dialogId: Long, id: Int) {
        prefs.edit().remove(key(account, dialogId, id)).apply()
    }
}
