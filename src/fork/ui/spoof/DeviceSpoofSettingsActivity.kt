package desu.inugram.ui.spoof

import android.view.View
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.spoof.DeviceIdentity
import desu.inugram.helpers.spoof.DeviceIdentityProvider
import desu.inugram.helpers.spoof.DeviceIdentityValidator
import desu.inugram.helpers.spoof.DevicePresets
import desu.inugram.ui.settings.RadioItemOptions
import desu.inugram.ui.settings.SettingsPageActivity
import desu.inugram.ui.showInputDialog
import android.os.Build
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.tl.TL_account
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.ui.Cells.NotificationsCheckCell
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class DeviceSpoofSettingsActivity : SettingsPageActivity() {

    private var beforeLogin = false
    private var verificationId = 0

    private fun canVerify() = !beforeLogin && UserConfig.getInstance(currentAccount).isClientActivated()

    private fun realIdentity() = DeviceIdentity(Build.MANUFACTURER + Build.MODEL, "SDK " + Build.VERSION.SDK_INT, null)

    override fun getTitle(): CharSequence = getString(R.string.InuDeviceSpoof)

    private val isCustom: Boolean get() = DevicePresets.find(InuConfig.DEVICE_SPOOF_PRESET.value) == null

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(mkTwoLineCheckItem(TOGGLE_SPOOF, R.string.InuDeviceSpoof, R.string.InuDeviceSpoofInfo, InuConfig.DEVICE_SPOOF.value))
        items.add(UItem.asShadow(getString(R.string.InuDeviceSpoofLoginHint)))
        val real = realIdentity()
        items.add(UItem.asShadow(getString(R.string.InuDeviceSpoofPresetReal) + ": " + describe(real)))
        if (canVerify()) {
            DeviceIdentityProvider.sessionIdentity(currentAccount, real)?.let {
                items.add(UItem.asShadow(getString(R.string.InuDeviceSpoofSession) + ": " + describe(it)))
            }
        }
        val enabled = InuConfig.DEVICE_SPOOF.value
        if (enabled) addConfiguration(items, real)

        items.add(UItem.asButton(BUTTON_APPLY, R.drawable.msg_retry, getString(R.string.InuDeviceSpoofApply)))
        if (canVerify()) items.add(UItem.asButton(BUTTON_VERIFY, R.drawable.msg_info, getString(R.string.InuDeviceSpoofVerify)))
        if (enabled) items.add(UItem.asShadow(getString(R.string.InuDeviceSpoofWarning)))
    }

    private fun addConfiguration(items: ArrayList<UItem>, real: DeviceIdentity) {
        items.add(UItem.asButton(BUTTON_PRESET, getString(R.string.InuDeviceSpoofPreset), presetLabel()))
        if (isCustom) {
            items.add(UItem.asButton(BUTTON_MODEL, getString(R.string.InuDeviceSpoofModel), valueOrNotSet(InuConfig.DEVICE_SPOOF_MODEL.value)))
            items.add(UItem.asButton(BUTTON_SYSTEM, getString(R.string.InuDeviceSpoofSystem), valueOrNotSet(InuConfig.DEVICE_SPOOF_SYSTEM.value)))
        }
        items.add(UItem.asButton(BUTTON_APP, getString(R.string.InuDeviceSpoofApp), valueOrNotSet(InuConfig.DEVICE_SPOOF_APP.value)))
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(getString(R.string.InuDeviceSpoofExtras)))
        items.add(mkTwoLineCheckItem(TOGGLE_HIDE_TZ, R.string.InuDeviceSpoofHideTz, R.string.InuDeviceSpoofHideTzInfo, InuConfig.DEVICE_SPOOF_HIDE_TZ.value))
        items.add(mkTwoLineCheckItem(TOGGLE_HIDE_INSTALLER, R.string.InuDeviceSpoofHideInstaller, R.string.InuDeviceSpoofHideInstallerInfo, InuConfig.DEVICE_SPOOF_HIDE_INSTALLER.value))
        // A restart picks a new random model, so this launch cannot preview it.
        if (InuConfig.DEVICE_SPOOF_PRESET.value == DevicePresets.RANDOM_ID) return
        items.add(UItem.asShadow(getString(R.string.InuDeviceSpoofPreview) + ":\n" + describe(DeviceIdentityProvider.resolve(real))))
    }

    private fun presetLabel(): String =
        if (InuConfig.DEVICE_SPOOF_PRESET.value == DevicePresets.RANDOM_ID) getString(R.string.InuDeviceSpoofPresetRandom)
        else DevicePresets.find(InuConfig.DEVICE_SPOOF_PRESET.value)?.name ?: getString(R.string.InuDeviceSpoofPresetCustom)

    private fun valueOrNotSet(value: String): String =
        value.ifBlank { getString(R.string.InuDeviceSpoofNotSet) }

    private fun describe(identity: DeviceIdentity): String =
        listOfNotNull(identity.deviceModel, identity.systemVersion, identity.appVersion).joinToString(", ")

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            TOGGLE_SPOOF -> {
                val new = InuConfig.DEVICE_SPOOF.toggle()
                (view as? NotificationsCheckCell)?.isChecked = new
                listView?.adapter?.update(true)
            }

            BUTTON_PRESET -> {
                val presets = DevicePresets.all
                val labels = presets.map { it.name } + getString(R.string.InuDeviceSpoofPresetRandom) + getString(R.string.InuDeviceSpoofPresetCustom) + getString(R.string.InuDeviceSpoofPresetReal)
                val saved = InuConfig.DEVICE_SPOOF_PRESET.value
                val current = if (saved == DevicePresets.RANDOM_ID) presets.size
                else presets.indexOfFirst { it.id == saved }.let { if (it < 0) presets.size + 1 else it }
                RadioItemOptions.show(this, view, labels, current) { which ->
                    when {
                        which < presets.size -> InuConfig.DEVICE_SPOOF_PRESET.value = presets[which].id
                        which == presets.size -> InuConfig.DEVICE_SPOOF_PRESET.value = DevicePresets.RANDOM_ID
                        which == presets.size + 1 -> InuConfig.DEVICE_SPOOF_PRESET.value = DevicePresets.CUSTOM_ID
                        else -> InuConfig.DEVICE_SPOOF.value = false
                    }
                    listView?.adapter?.update(true)
                }
            }

            BUTTON_MODEL -> edit(R.string.InuDeviceSpoofModel, InuConfig.DEVICE_SPOOF_MODEL, DeviceIdentityValidator.MODEL_MAX, false, DeviceIdentityValidator::model)

            BUTTON_SYSTEM -> edit(R.string.InuDeviceSpoofSystem, InuConfig.DEVICE_SPOOF_SYSTEM, DeviceIdentityValidator.SYSTEM_MAX, false, DeviceIdentityValidator::system)

            BUTTON_APP -> edit(R.string.InuDeviceSpoofApp, InuConfig.DEVICE_SPOOF_APP, DeviceIdentityValidator.APP_MAX, true, DeviceIdentityValidator::app)

            BUTTON_APPLY -> parentActivity?.let { InuUtils.restartApp(it) }

            BUTTON_VERIFY -> verify()

            TOGGLE_HIDE_TZ -> {
                (view as? NotificationsCheckCell)?.isChecked = InuConfig.DEVICE_SPOOF_HIDE_TZ.toggle()
            }

            TOGGLE_HIDE_INSTALLER -> {
                (view as? NotificationsCheckCell)?.isChecked = InuConfig.DEVICE_SPOOF_HIDE_INSTALLER.toggle()
            }
        }
    }

    private fun verify() {
        if (!canVerify()) return
        val ctx = parentActivity ?: return
        val account = currentAccount
        val userId = UserConfig.getInstance(account).clientUserId
        val request = ++verificationId
        ConnectionsManager.getInstance(account).sendRequest(TL_account.getAuthorizations()) { response, error ->
            AndroidUtilities.runOnUIThread {
                if (request != verificationId || isFinished || parentActivity !== ctx || ctx.isFinishing || ctx.isDestroyed ||
                    currentAccount != account || !canVerify() || UserConfig.getInstance(account).clientUserId != userId
                ) return@runOnUIThread
                val expected = DeviceIdentityProvider.sessionIdentity(account, realIdentity())
                val current = (response as? TL_account.authorizations)?.authorizations?.firstOrNull { it.current }
                if (error != null || current == null || expected == null) {
                    BulletinFactory.of(this).createErrorBulletin(getString(R.string.InuDeviceSpoofVerifyFailed)).show()
                    return@runOnUIThread
                }
                val matches = current.device_model == expected.deviceModel && current.system_version == expected.systemVersion
                val verdict = getString(if (matches) R.string.InuDeviceSpoofVerifyMatch else R.string.InuDeviceSpoofVerifyMismatch)
                val message = LocaleController.formatString(
                    R.string.InuDeviceSpoofVerifyResult,
                    current.device_model, current.system_version, current.app_name, current.app_version,
                    expected.deviceModel, expected.systemVersion, verdict,
                )
                AlertDialog.Builder(ctx, resourceProvider)
                    .setTitle(getString(R.string.InuDeviceSpoofVerify))
                    .setMessage(message)
                    .setPositiveButton(getString(R.string.OK), null)
                    .show()
            }
        }
    }

    private fun edit(titleRes: Int, item: InuConfig.StringItem, max: Int, allowEmpty: Boolean, validate: (String) -> String?) {
        showInputDialog(this, getString(titleRes), initialText = item.value, selectAll = true) { text ->
            val trimmed = text.trim()
            val cleaned = if (trimmed.isEmpty() && allowEmpty) "" else validate(trimmed)
            if (cleaned == null) {
                BulletinFactory.of(this).createErrorBulletin(LocaleController.formatString(R.string.InuDeviceSpoofInvalid, max)).show()
                false
            } else {
                item.value = cleaned
                listView?.adapter?.update(true)
                true
            }
        }
    }

    companion object {
        fun forLogin() = DeviceSpoofSettingsActivity().apply { beforeLogin = true }

        private val TOGGLE_SPOOF = InuUtils.generateId()
        private val BUTTON_PRESET = InuUtils.generateId()
        private val BUTTON_MODEL = InuUtils.generateId()
        private val BUTTON_SYSTEM = InuUtils.generateId()
        private val BUTTON_APP = InuUtils.generateId()
        private val BUTTON_APPLY = InuUtils.generateId()
        private val BUTTON_VERIFY = InuUtils.generateId()
        private val TOGGLE_HIDE_TZ = InuUtils.generateId()
        private val TOGGLE_HIDE_INSTALLER = InuUtils.generateId()

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "device-spoof",
            titleRes = R.string.InuDeviceSpoof,
            iconRes = R.drawable.entiny_device_spoof,
            factory = ::DeviceSpoofSettingsActivity,
            parentTitleRes = R.string.InuRootPrivacy,
            entries = listOf(
                SearchRegistry.Entry("device-spoof-model", R.string.InuDeviceSpoofModel, BUTTON_MODEL,
                    visible = { InuConfig.DEVICE_SPOOF.value && DevicePresets.find(InuConfig.DEVICE_SPOOF_PRESET.value) == null },
                ),
                SearchRegistry.Entry("device-spoof-system", R.string.InuDeviceSpoofSystem, BUTTON_SYSTEM,
                    visible = { InuConfig.DEVICE_SPOOF.value && DevicePresets.find(InuConfig.DEVICE_SPOOF_PRESET.value) == null },
                ),
                SearchRegistry.Entry("device-spoof-apply", R.string.InuDeviceSpoofApply, BUTTON_APPLY),
                SearchRegistry.Entry("device-spoof-verify", R.string.InuDeviceSpoofVerify, BUTTON_VERIFY),
                SearchRegistry.Entry("device-spoof-hide-tz", R.string.InuDeviceSpoofHideTz, TOGGLE_HIDE_TZ,
                    visible = { InuConfig.DEVICE_SPOOF.value },
                ),
                SearchRegistry.Entry("device-spoof-hide-installer", R.string.InuDeviceSpoofHideInstaller, TOGGLE_HIDE_INSTALLER,
                    visible = { InuConfig.DEVICE_SPOOF.value },
                ),
                SearchRegistry.Entry("device-spoof-toggle", R.string.InuDeviceSpoof, TOGGLE_SPOOF),
                SearchRegistry.Entry("device-spoof-preset", R.string.InuDeviceSpoofPreset, BUTTON_PRESET),
                SearchRegistry.Entry("device-spoof-app", R.string.InuDeviceSpoofApp, BUTTON_APP),
            ),
        )
    }
}
