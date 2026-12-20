package desu.inugram.ui.settings

import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.menu.MenuOrderEntry
import desu.inugram.helpers.menu.ProfileMenuConfig
import desu.inugram.helpers.menu.ProfileRow
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R

class ProfileSettingsMenuOrderActivity : MenuOrderActivity<ProfileRow>() {
    override val config get() = InuConfig.PROFILE_SETTINGS_ROWS
    override val infoStringRes = R.string.InuProfileSettingsRowsOrderInfo
    override val headerStringRes = R.string.InuProfileSettingsRowsItems
    override val resetStringRes = R.string.InuProfileSettingsRowsReset

    override fun rowVisible(entry: MenuOrderEntry<ProfileRow>): Boolean = when (entry.item) {
        ProfileMenuConfig.Item.ROUND_VIDEO,
        ProfileMenuConfig.Item.AUDIO_RECORDER,
        ProfileMenuConfig.Item.HEADER_SETTINGS -> false
        else -> true
    }

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuProfileSettingsRowsOrder)

    companion object {
        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "profile-settings-rows-order",
            titleRes = R.string.InuProfileSettingsRowsOrder,
            iconRes = R.drawable.entiny_profile_settings_order,
            factory = ::ProfileSettingsMenuOrderActivity,
            parentTitleRes = R.string.InuMenuItemsVisibility,
        )
    }
}
