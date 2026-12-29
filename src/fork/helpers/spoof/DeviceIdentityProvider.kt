package desu.inugram.helpers.spoof

import android.content.Context
import desu.inugram.InuConfig
import org.telegram.messenger.ApplicationLoader

object DeviceIdentityProvider {
    private const val PREFS = "inu_device_pin"
    private val FIELDS = listOf("model", "system", "app", "installer", "tz")

    private class Pin(
        val model: String?,
        val system: String?,
        val app: String?,
        val hideInstaller: Boolean,
        val hideTz: Boolean,
    )

    // ConnectionsManager reads several fields in one synchronous init per account.
    private val active = ThreadLocal<Pin>()

    private val prefs
        get() = ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun current(): Pin {
        if (!InuConfig.DEVICE_SPOOF.value) return Pin(null, null, null, false, false)
        val chosen = configured()
        return Pin(
            chosen.deviceModel,
            chosen.systemVersion,
            chosen.appVersion,
            InuConfig.DEVICE_SPOOF_HIDE_INSTALLER.value,
            InuConfig.DEVICE_SPOOF_HIDE_TZ.value,
        )
    }

    private fun load(key: String): Pin? {
        val p = prefs
        if (!p.getBoolean(key, false)) return null
        return Pin(
            p.getString("$key.model", null),
            p.getString("$key.system", null),
            p.getString("$key.app", null),
            p.getBoolean("$key.installer", false),
            p.getBoolean("$key.tz", false),
        )
    }

    private fun save(key: String, pin: Pin) {
        prefs.edit()
            .putBoolean(key, true)
            .putString("$key.model", pin.model)
            .putString("$key.system", pin.system)
            .putString("$key.app", pin.app)
            .putBoolean("$key.installer", pin.hideInstaller)
            .putBoolean("$key.tz", pin.hideTz)
            .apply()
    }

    private fun clear(key: String) {
        val e = prefs.edit().remove(key)
        FIELDS.forEach { e.remove("$key.$it") }
        e.apply()
    }

    // entiny: a logged-in account keeps the identity it logged in with, changing it mid-session makes the server drop the session
    @JvmStatic
    @Synchronized
    fun begin(account: Int, userId: Long) {
        active.remove()
        val selected = try {
            if (userId == 0L) {
                clear("pin$account")
                current().also { save("pending$account", it) }
            } else {
                load("pin$account") ?: (load("pending$account") ?: current()).also {
                    save("pin$account", it)
                    clear("pending$account")
                }
            }
        } catch (_: Throwable) {
            null
        }
        if (selected != null) active.set(selected)
    }

    fun resolve(real: DeviceIdentity): DeviceIdentity {
        if (!InuConfig.DEVICE_SPOOF.value) return real
        val chosen = configured()
        return DeviceIdentity(
            chosen.deviceModel ?: real.deviceModel,
            chosen.systemVersion ?: real.systemVersion,
            chosen.appVersion ?: real.appVersion,
        )
    }

    @JvmStatic
    @Synchronized
    fun sessionIdentity(account: Int, real: DeviceIdentity): DeviceIdentity? {
        // A newly authorized account still has a pending identity until its next init.
        val pin = load("pin$account") ?: load("pending$account") ?: return null
        return DeviceIdentity(pin.model ?: real.deviceModel, pin.system ?: real.systemVersion, pin.app ?: real.appVersion)
    }

    fun configured(): DeviceIdentity {
        val preset = DevicePresets.find(InuConfig.DEVICE_SPOOF_PRESET.value)
        val model = preset?.deviceModel ?: DeviceIdentityValidator.model(InuConfig.DEVICE_SPOOF_MODEL.value)
        val system = preset?.systemVersion ?: DeviceIdentityValidator.system(InuConfig.DEVICE_SPOOF_SYSTEM.value)
        val app = DeviceIdentityValidator.app(InuConfig.DEVICE_SPOOF_APP.value)
        return DeviceIdentity(model, system, app)
    }

    @JvmStatic
    fun deviceModel(real: String): String = safe("device_model", real) { active.get()?.model }

    @JvmStatic
    fun systemVersion(real: String): String = safe("system_version", real) { active.get()?.system }

    @JvmStatic
    fun appVersion(real: String): String = safe("app_version", real) { active.get()?.app }

    @JvmStatic
    fun installer(real: String): String {
        // Last field read by the init hook.
        val pin = active.get()
        active.remove()
        return if (pin?.hideInstaller == true) "" else real
    }

    @JvmStatic
    fun timezoneOffset(real: Int): Int =
        try {
            if (active.get()?.hideTz == true) {
                0
            } else {
                real
            }
        } catch (_: Throwable) {
            real
        }

    private inline fun safe(name: String, real: String, block: () -> String?): String =
        try {
            val value = block() ?: real
            value
        } catch (_: Throwable) {
            real
        }
}
