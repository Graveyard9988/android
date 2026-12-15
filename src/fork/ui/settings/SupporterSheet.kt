package desu.inugram.ui.settings

import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import desu.inugram.helpers.badges.BadgeRegistry
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.messenger.browser.Browser
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.BottomSheet
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Stories.recorder.ButtonWithCounterView

object SupporterSheet {
    fun show(fragment: BaseFragment, badge: BadgeRegistry.Badge? = null) {
        val context = fragment.context ?: return
        val provider = fragment.resourceProvider
        val accent = Theme.getColor(Theme.key_featuredStickers_addButton, provider)
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20f), dp(20f), dp(20f), dp(8f))
        }
        content.addView(ImageView(context).apply {
            background = Theme.createCircleDrawable(dp(76f), Theme.multAlpha(accent, 0.15f))
            setPadding(dp(18f), dp(18f), dp(18f), dp(18f))
            setImageResource(R.drawable.entiny_support)
            setColorFilter(accent)
        }, LayoutHelper.createLinear(76, 76))

        fun label(value: String, heading: Boolean = false) {
            content.addView(TextView(context).apply {
                text = value
                gravity = Gravity.CENTER
                textSize = if (heading) 21f else 15f
                if (heading) typeface = AndroidUtilities.bold()
                setTextColor(Theme.getColor(if (heading) Theme.key_windowBackgroundWhiteBlackText else Theme.key_windowBackgroundWhiteGrayText, provider))
            }, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 4f, 12f, 4f, 0f))
        }
        label(badge?.let { BadgeRegistry.localizedTitle(it) }?.takeIf { it.isNotBlank() }
            ?: getString(R.string.InuDonateSheetTitle), true)
        if (badge != null) {
            label(getString(R.string.InuSupporterProfile))
            if (badge.slug != "supporter") {
                BadgeRegistry.localizedDescription(badge).takeIf { it.isNotBlank() }?.let { label(it) }
            }
        }
        label(getString(R.string.InuSupporterInfo))
        label(getString(R.string.InuSupporterThanks))
        val scroll = ScrollView(context).apply { addView(content) }
        val sheet = BottomSheet.Builder(context, false, provider).setCustomView(scroll).create()
        fun action(title: Int, filled: Boolean, click: () -> Unit) {
            content.addView(ButtonWithCounterView(context, filled, provider).apply {
                setRoundRadius(24)
                setText(getString(title), false)
                setOnClickListener {
                    sheet.dismiss()
                    click()
                }
            }, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0f, if (filled) 20f else 4f, 0f, 0f))
        }
        action(R.string.InuDonateRow, true) { fragment.presentFragment(DonateActivity()) }
        action(R.string.InuSupporterMine, false) { Browser.openUrl(context, "https://t.me/entinyapp?start=badge") }
        sheet.useBackgroundTopPadding = false
        sheet.fixNavigationBar()
        fragment.showDialog(sheet)
    }
}
