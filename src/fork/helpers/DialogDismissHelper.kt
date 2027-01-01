package desu.inugram.helpers

import android.app.Dialog
import android.content.DialogInterface
import java.util.WeakHashMap

object DialogDismissHelper {
    private val active = WeakHashMap<Dialog, Any>()

    @JvmStatic
    fun begin(dialog: Dialog?): Any {
        val token = Any()
        if (dialog != null) {
            synchronized(active) {
                active[dialog] = token
            }
        }
        return token
    }

    @JvmStatic
    fun finish(dialog: DialogInterface?, token: Any): Boolean {
        val d = dialog as? Dialog ?: return true
        if (d.isShowing) {
            return false
        }
        val current = synchronized(active) {
            if (active[d] !== token) return false
            active.remove(d)
            true
        }
        if (current) {
            d.setOnDismissListener(null)
        }
        return current
    }

    @JvmStatic
    fun cancel(dialog: Dialog?, token: Any): Boolean {
        if (dialog == null) return false
        val current = synchronized(active) {
            if (active[dialog] !== token) return false
            active.remove(dialog)
            true
        }
        if (current && !dialog.isShowing) {
            dialog.setOnDismissListener(null)
        }
        return current
    }

    @JvmStatic
    fun isActive(dialog: DialogInterface?): Boolean {
        val d = dialog as? Dialog ?: return false
        return synchronized(active) { active.containsKey(d) } || d.isShowing
    }
}
