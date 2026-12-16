package desu.inugram.helpers.pillstack.custom

import android.content.Context
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import desu.inugram.helpers.pillstack.pills.BasePill
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.Emoji
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.AnimatedEmojiDrawable
import org.telegram.ui.Components.IconBackgroundColors

internal object PillStyle {
    val icons = linkedMapOf(
        "msg_filled_datausage" to R.drawable.entiny_activity,
        "pillstack_code" to R.drawable.entiny_server,
        "pillstack_btc" to R.drawable.entiny_bitcoin,
        "pillstack_usd" to R.drawable.entiny_currency_dollar,
        "pillstack_github" to R.drawable.msg_link,
        "pillstack_status" to R.drawable.entiny_signal,
        "weather_cloudy" to R.drawable.entiny_sun,
        "pillstack_wallet" to R.drawable.entiny_coins_stack,
        "filled_poll_deadline_24" to R.drawable.entiny_clock,
        "msg_folder" to R.drawable.msg2_folder,
        "msg_download" to R.drawable.msg_download,
        "msg_channel" to R.drawable.msg_channel,
        "msg_archive" to R.drawable.msg_archive,
        "inu_ghost" to R.drawable.inu_ghost,
        "proxy_on_solar" to R.drawable.proxy_on_solar,
        "entiny_eye" to R.drawable.entiny_eye,
    )
    val colors = IconBackgroundColors.values().associate { it.name to it.top } + mapOf(
        "ORANGE_BRIGHT" to 0xFFEFA612.toInt(), "YELLOW" to 0xFFF4C430.toInt(),
        "GREEN_DEEP" to 0xFF1D8B5D.toInt(), "TEAL" to 0xFF2BB8A3.toInt(),
        "INDIGO" to 0xFF7A77F5.toInt(), "PINK" to 0xFFF46FAE.toInt(),
        "BROWN" to 0xFFB08463.toInt(), "GRAPHITE" to 0xFF5D6670.toInt(),
    )
    private val hex = Regex("#[0-9A-Fa-f]{6}")

    fun resource(icon: PillIcon) = icons[icon.value] ?: R.drawable.entiny_activity

    fun color(value: String) = colors[value] ?: if (hex.matches(value)) Color.parseColor(value) else null
}

internal abstract class FacePill(context: Context, theme: Theme.ResourcesProvider?, private val pillId: Int) :
    BasePill(context, theme) {

    private var face: PillFace? = null
    private var animatedIcon: AnimatedEmojiDrawable? = null
    protected var selectedInStack = false
        private set

    init {
        setupPill()
        textView.setMaxWidth(AndroidUtilities.dp(156f))
    }

    final override fun getPillId() = pillId

    fun showFace(next: PillFace) {
        val previous = face
        if (previous == next) return
        face = next
        if (next.text != previous?.text) {
            val animate = previous != null && isShown
            if (animate && previous?.text?.length != next.text.length) animateSizeChange()
            textView.setText(next.text, animate)
            contentDescription = next.text
        }
        if (previous?.icon != next.icon) {
            animatedIcon?.removeView(iconView)
            animatedIcon = null
            iconView.clearColorFilter()
            val icon = next.icon
            when (icon.type) {
                "emoji" -> {
                    val drawable = Emoji.getEmojiDrawable(icon.value)
                    if (drawable != null) iconView.setImageDrawable(drawable) else iconView.setImageResource(PillStyle.resource(icon))
                }
                "custom_emoji" -> {
                    animatedIcon = AnimatedEmojiDrawable.make(UserConfig.selectedAccount,
                        AnimatedEmojiDrawable.CACHE_TYPE_ALERT_PREVIEW, icon.value.toLong())
                    iconView.setImageDrawable(animatedIcon)
                    if (isAttachedToWindow && selectedInStack) animatedIcon?.addView(iconView)
                }
                else -> iconView.setImageResource(PillStyle.resource(icon))
            }
        }
        if (previous?.color != next.color || previous.icon != next.icon) updateColors()
    }

    override fun applyIconColor(color: Int) {
        if (face?.icon?.type == "res") iconView.setColorFilter(color) else iconView.clearColorFilter()
    }

    final override fun updateColors() {
        val base = face?.let { PillStyle.color(it.color) }
        if (base == null) return applyPillColors()
        val background = getThemedColor(Theme.key_windowBackgroundWhite) or Color.BLACK
        val foreground = if (Theme.isCurrentThemeDark()) Color.WHITE else Color.BLACK
        var accent: Int = base
        while (ColorUtils.calculateContrast(accent, background) < 3.5 && accent != foreground) {
            val blended = ColorUtils.blendARGB(accent, foreground, 0.12f)
            if (blended == accent) break
            accent = blended
        }
        applyPillColors(accent)
    }

    override fun onPillSelected() {
        selectedInStack = true
        if (isAttachedToWindow) animatedIcon?.addView(iconView)
    }

    override fun onPillUnselected() {
        selectedInStack = false
        animatedIcon?.removeView(iconView)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (selectedInStack) animatedIcon?.addView(iconView)
    }

    override fun onDetachedFromWindow() {
        animatedIcon?.removeView(iconView)
        super.onDetachedFromWindow()
    }
}
