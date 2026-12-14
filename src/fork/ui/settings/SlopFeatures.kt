package desu.inugram.ui.settings

import desu.inugram.helpers.update.BuildVariantSwitch
// #if PLUGINS
import desu.inugram.helpers.plugins.PluginManager
import desu.inugram.helpers.plugins.ui.PluginUi
// #endif
import org.telegram.messenger.BuildConfig
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog

internal object SlopFeatures {
    fun openPlugin(page: SettingsPageActivity, titleRes: Int, pluginSlug: String) {
        val context = page.parentActivity ?: return
        // #if PLUGINS
        if (BuildConfig.INU_EXTERNAL_ENGINES && !PluginManager.isSupported) {
            page.presentFragment(PluginsActivity())
            return
        }
        val plugin = PluginManager.plugins().firstOrNull { it.manifest.declaredId == "entinygram.$pluginSlug" }
        if (plugin != null) {
            PluginUi.openRegisteredSettings(plugin, page) {
                page.presentFragment(PluginInfoActivity(plugin))
            }
            return
        }
        // #endif
        val dialog = AlertDialog.Builder(context, page.resourceProvider)
            .setTitle(getString(titleRes))
            .setNegativeButton(getString(R.string.Cancel), null)
        if (BuildConfig.INU_PLUGINLESS) {
            dialog.setMessage(getString(R.string.InuSlopPluginless))
                .setPositiveButton(getString(R.string.InuSwitchToFull)) { _, _ -> BuildVariantSwitch.start(page) }
        } else {
            dialog.setMessage(getString(R.string.InuSlopMovedToPlugin))
                .setPositiveButton(getString(R.string.InuSlopOpenPlugin)) { _, _ ->
                    // #if PLUGINS
                    page.presentFragment(MarketActivity(pluginSlug, officialOnly = true))
                    // #endif
                }
        }
        page.showDialog(dialog.create())
    }
}
