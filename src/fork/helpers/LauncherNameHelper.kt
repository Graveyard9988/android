package desu.inugram.helpers

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import desu.inugram.InuConfig
import org.telegram.messenger.ApplicationLoader
import org.telegram.ui.LauncherIconController.LauncherIcon

object LauncherNameHelper {
    private const val NAMED_SUFFIX = "Named"

    private fun component(ctx: Context, icon: LauncherIcon, named: Boolean): ComponentName =
        if (named) ComponentName(ctx.packageName, "org.telegram.messenger." + icon.key + NAMED_SUFFIX)
        else icon.getComponentName(ctx)

    // entiny: the disguise alias is already named Telegram and has no second variant
    private fun hasNamed(icon: LauncherIcon) = icon != LauncherIcon.DISGUISE

    private fun wantsNamed(icon: LauncherIcon) = InuConfig.APP_NAME_TELEGRAM.value && hasNamed(icon)

    private fun isOn(ctx: Context, icon: LauncherIcon, named: Boolean): Boolean {
        val state = ctx.packageManager.getComponentEnabledSetting(component(ctx, icon, named))
        return state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
            state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && !named && icon == LauncherIcon.DEFAULT
    }

    @JvmStatic
    fun isEnabled(icon: LauncherIcon): Boolean {
        val ctx = ApplicationLoader.applicationContext
        return isOn(ctx, icon, false) || hasNamed(icon) && isOn(ctx, icon, true)
    }

    @JvmStatic
    fun setIcon(icon: LauncherIcon) {
        val ctx = ApplicationLoader.applicationContext
        val target = component(ctx, icon, wantsNamed(icon))
        val changes = ArrayList<Pair<ComponentName, Int>>()
        for (other in LauncherIcon.values()) {
            for (named in booleanArrayOf(false, true)) {
                if (named && !hasNamed(other)) continue
                val name = component(ctx, other, named)
                val enable = name == target
                if (isOn(ctx, other, named) == enable) continue
                val state = if (enable) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                changes.add(name to state)
            }
        }
        if (changes.isEmpty()) return
        val pm = ctx.packageManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.setComponentEnabledSettings(changes.map { (name, state) ->
                PackageManager.ComponentEnabledSetting(name, state, PackageManager.DONT_KILL_APP)
            })
        } else {
            // entiny: enable first so the launcher never sees the app without an entry
            for ((name, state) in changes.sortedBy { it.second }) {
                pm.setComponentEnabledSetting(name, state, PackageManager.DONT_KILL_APP)
            }
        }
    }

    @JvmStatic
    fun applyName() {
        LauncherIcon.values().firstOrNull { isEnabled(it) }?.let { setIcon(it) }
    }

    // entiny: a restored backup can flip the name setting without touching the components
    @JvmStatic
    fun reconcile(current: LauncherIcon) {
        val ctx = ApplicationLoader.applicationContext
        if (!isOn(ctx, current, wantsNamed(current))) setIcon(current)
    }
}
