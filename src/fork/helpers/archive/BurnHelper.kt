package desu.inugram.helpers.archive

import android.content.Context
import org.telegram.messenger.ApplicationLoader

// entiny: "burn" revokes your own message for the other side, and the remembered id makes the keep path hold your local copy whatever the anti-deletion switches say
object BurnHelper {
    private val prefs by lazy { ApplicationLoader.applicationContext.getSharedPreferences("inugram_burned", Context.MODE_PRIVATE) }
    private val burned by lazy {
        prefs.all.mapNotNullTo(HashSet<String>()) { (key, value) -> key.takeIf { value == true } }
    }

    private fun key(account: Int, dialogId: Long, id: Int) = "$account:$dialogId:$id"

    fun clearAccount(account: Int) {
        synchronized(burned) {
            val prefix = "$account:"
            val editor = prefs.edit()
            val iterator = burned.iterator()
            while (iterator.hasNext()) {
                val key = iterator.next()
                if (!key.startsWith(prefix)) continue
                editor.remove(key)
                iterator.remove()
            }
            editor.apply()
        }
    }

    @JvmStatic
    fun mark(account: Int, dialogId: Long, id: Int) {
        val key = key(account, dialogId, id)
        synchronized(burned) {
            prefs.edit().putBoolean(key, true).apply()
            burned.add(key)
        }
    }

    @JvmStatic
    fun isBurned(account: Int, dialogId: Long, id: Int): Boolean = id > 0 && synchronized(burned) {
        burned.isNotEmpty() && key(account, dialogId, id) in burned
    }

    @JvmStatic
    fun anyBurned(account: Int, dialogId: Long, ids: List<Int>): Boolean = ids.any { isBurned(account, dialogId, it) }

    @JvmStatic
    fun forget(account: Int, dialogId: Long, id: Int) {
        synchronized(burned) {
            if (burned.isEmpty()) return
            val key = key(account, dialogId, id)
            if (burned.remove(key)) prefs.edit().remove(key).apply()
        }
    }
}
