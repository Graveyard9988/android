package desu.inugram.helpers.chat

import android.graphics.Color
import desu.inugram.InuConfig
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.blur3.drawable.color.BlurredBackgroundColorProviderThemed
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl

object ActionButtonStyle {
    const val ACCENT = 0
    const val NEUTRAL = 1
    const val WHITE = 2

    @JvmStatic
    fun getCurrentStyle(): Int = InuConfig.ACTION_BUTTON_STYLE.value

    @JvmStatic
    fun resolveBackgroundColor(resourcesProvider: Theme.ResourcesProvider?): Int {
        return when (getCurrentStyle()) {
            NEUTRAL -> Theme.getColor(Theme.key_chat_messagePanelBackground, resourcesProvider)
            WHITE -> Color.WHITE
            else -> Theme.getColor(Theme.key_chat_messagePanelSend, resourcesProvider)
        }
    }

    @JvmStatic
    fun resolveIconColor(resourcesProvider: Theme.ResourcesProvider?): Int {
        return when (getCurrentStyle()) {
            NEUTRAL -> Theme.getColor(Theme.key_glass_defaultIcon, resourcesProvider)
            WHITE -> Color.BLACK
            else -> Color.WHITE
        }
    }

    @JvmStatic
    fun resolveBubbleColorProvider(
        whiteColorProvider: BlurredBackgroundColorProviderThemed?,
        neutralColorProvider: BlurredBackgroundColorProviderThemed?,
        accentColorProvider: BlurredBackgroundColorProviderThemed?,
    ): BlurredBackgroundColorProviderThemed? {
        return when (getCurrentStyle()) {
            WHITE -> whiteColorProvider ?: neutralColorProvider
            NEUTRAL -> neutralColorProvider
            else -> accentColorProvider ?: neutralColorProvider
        }
    }

    @JvmStatic
    fun createAccentBubbleColorProvider(
        resourcesProvider: Theme.ResourcesProvider?,
    ): BlurredBackgroundColorProviderThemed {
        return object : BlurredBackgroundColorProviderThemed(resourcesProvider, Theme.key_chat_messagePanelSend) {
            override fun getStrokeColorTop(): Int = 0
            override fun getStrokeColorBottom(): Int = 0
        }
    }

    @JvmStatic
    fun createWhiteSendBubbleColorProvider(
        currentAccount: Int,
        resourcesProvider: Theme.ResourcesProvider?,
    ): BlurredBackgroundColorProviderThemed {
        return object : BlurredBackgroundColorProviderThemed(resourcesProvider, Theme.key_windowBackgroundWhite) {
            override fun getBackgroundColor(): Int {
                if (!BlurredBackgroundProviderImpl.checkBlurEnabled(currentAccount, resourcesProvider)) {
                    return 0xFFFFFFFF.toInt()
                }
                val isThemeLight = resourcesProvider != null && !resourcesProvider.isDark
                // entiny: translucent white vanished into light chat panels; keep the circle solid
                return if (isThemeLight) 0xFFFFFFFF.toInt() else 0xC2FFFFFF.toInt()
            }
        }
    }

    @JvmStatic
    fun usesCustomSendColors(filled: Boolean, isNewDesign: Boolean, shouldDrawBackground: Boolean): Boolean =
        getCurrentStyle() != ACCENT && !filled && (isNewDesign || shouldDrawBackground)

    @JvmStatic
    fun resolveSendIconColor(
        themeColor: Int,
        filled: Boolean,
        isNewDesign: Boolean,
        shouldDrawBackground: Boolean,
        resourcesProvider: Theme.ResourcesProvider?,
    ): Int {
        if (filled) return Color.WHITE
        if (getCurrentStyle() == ACCENT) {
            return if (isNewDesign || IosInputHelper.isAppearance()) Color.WHITE else themeColor
        }
        if (isNewDesign || shouldDrawBackground) {
            return resolveIconColor(resourcesProvider)
        }
        return themeColor
    }

    @JvmStatic
    fun resolveSendInverseColor(
        iconColor: Int,
        filled: Boolean,
        isNewDesign: Boolean,
        shouldDrawBackground: Boolean,
        resourcesProvider: Theme.ResourcesProvider?,
    ): Int {
        if (usesCustomSendColors(filled, isNewDesign, shouldDrawBackground)) {
            return iconColor
        }
        return Theme.getColor(Theme.key_chat_messagePanelVoicePressed, resourcesProvider)
    }
}
