package desu.inugram.ui.settings

import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.menu.ForwardProButtonsConfig
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R

class ForwardProOrderActivity : MenuOrderActivity<ForwardProButtonsConfig.Item>() {
    override val config get() = InuConfig.FORWARD_PRO_BUTTONS
    override val infoStringRes = R.string.InuForwardProOrderInfo
    override val headerStringRes = R.string.InuForwardProControls
    override val resetStringRes = R.string.InuProfileInfoRowsReset

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuForwardProOrder)

    override fun isToggleable(item: ForwardProButtonsConfig.Item): Boolean = false

    companion object {
        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "forward-pro-order",
            titleRes = R.string.InuForwardProOrder,
            iconRes = R.drawable.entiny_forward_order,
            factory = ::ForwardProOrderActivity,
            parentTitleRes = R.string.InuForwardPro,
        )
    }
}
