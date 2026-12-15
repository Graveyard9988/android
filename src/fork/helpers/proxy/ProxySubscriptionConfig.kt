package desu.inugram.helpers.proxy

import desu.inugram.InuConfig

// entiny: subscription prefs live here, not in InuConfig.kt, so this patch touches no existing
// config file. register() is called from InuHooks.preInit BEFORE InuConfig.load(), so the items
// are in InuConfig.items by the time ConfigSanitizer runs and the keys are never wiped.
object ProxySubscriptionConfig {
    @JvmField
    val ENABLED = InuConfig.BoolItem("proxy_subscriptions_enabled", false)

    // true = merge (keep old, add new), false = replace (drop this sub's old proxies first)
    @JvmField
    val MERGE = InuConfig.BoolItem("proxy_subscription_merge", true)

    @JvmField
    val AUTO = InuConfig.BoolItem("proxy_subscription_auto", false)

    @JvmField
    val INTERVAL_H = InuConfig.IntItem("proxy_subscription_interval_h", 6)

    // json array of subscriptions; device-local, holds urls not secrets, not exported
    @JvmField
    val STORE = InuConfig.StringItem("proxy_subscriptions", "", exportable = false)

    @JvmStatic
    fun register() = Unit
}
