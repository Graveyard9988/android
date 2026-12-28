package desu.inugram.ui.settings

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import desu.inugram.helpers.badges.BadgeRegistry
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.Emoji
import org.telegram.messenger.LocaleController
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.messenger.browser.Browser
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.BottomSheet
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.AnimatedEmojiDrawable
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Stories.recorder.ButtonWithCounterView
import java.text.SimpleDateFormat
import java.util.Date

object SupporterSheet {
    fun show(fragment: BaseFragment, badge: BadgeRegistry.Badge? = null, userId: Long = 0L) {
        val context = fragment.context ?: return
        val provider = fragment.resourceProvider
        fun color(key: Int) = Theme.getColor(key, provider)
        val accent = color(Theme.key_featuredStickers_addButton)
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16f), dp(16f), dp(16f), dp(8f))
        }

        fun text(parent: LinearLayout, value: CharSequence, size: Float, key: Int, bold: Boolean = false, top: Float = 0f): TextView {
            val view = TextView(context).apply {
                text = value
                gravity = Gravity.CENTER
                textSize = size
                if (bold) typeface = AndroidUtilities.bold()
                setTextColor(color(key))
            }
            parent.addView(view, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 4f, top, 4f, 0f))
            return view
        }

        if (badge == null) {
            content.addView(ImageView(context).apply {
                background = Theme.createCircleDrawable(dp(76f), Theme.multAlpha(accent, 0.15f))
                setPadding(dp(18f), dp(18f), dp(18f), dp(18f))
                setImageResource(R.drawable.entiny_support)
                setColorFilter(accent)
            }, LayoutHelper.createLinear(76, 76))
            text(content, getString(R.string.InuDonateSheetTitle), 21f, Theme.key_windowBackgroundWhiteBlackText, true, 12f)
            text(content, getString(R.string.InuSupporterInfo), 15f, Theme.key_windowBackgroundWhiteGrayText, top = 12f)
            text(content, getString(R.string.InuSupporterThanks), 15f, Theme.key_windowBackgroundWhiteGrayText, top = 12f)
        } else {
            val card = FrameLayout(context).apply {
                val base = color(Theme.key_dialogBackground)
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(
                        androidx.core.graphics.ColorUtils.blendARGB(base, accent, 0.30f),
                        androidx.core.graphics.ColorUtils.blendARGB(base, accent, 0.12f),
                    ),
                ).apply {
                    cornerRadius = dp(20f).toFloat()
                    setStroke(dp(1f), Theme.multAlpha(accent, 0.3f))
                }
                clipToOutline = true
            }
            card.addView(ImageView(context).apply {
                setImageResource(R.drawable.entiny_rosette)
                setColorFilter(accent)
                alpha = 0.09f
            }, LayoutHelper.createFrame(190, 190f, Gravity.TOP or Gravity.RIGHT, 0f, -40f, -46f, 0f))
            val ticket = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(14f), dp(22f), dp(14f), dp(16f))
            }
            card.addView(ticket, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat()))

            val seal = if (badge.slug == "supporter" || badge.emojiId == 0L) {
                ImageView(context).apply {
                    setImageResource(R.drawable.entiny_rosette)
                    setColorFilter(accent)
                }
            } else {
                EmojiSeal(context, badge.emojiId, accent)
            }
            ticket.addView(seal, LayoutHelper.createLinear(76, 76))

            val title = BadgeRegistry.localizedTitle(badge).ifBlank { getString(R.string.InuDonateSheetTitle) }
            text(ticket, title, 21f, Theme.key_windowBackgroundWhiteBlackText, true, 10f)
            MessagesController.getInstance(fragment.currentAccount).getUser(userId)?.let { user ->
                text(ticket, "", 14f, Theme.key_windowBackgroundWhiteGrayText, top = 2f).apply {
                    text = Emoji.replaceEmoji(UserObject.getUserName(user), paint.fontMetricsInt, false)
                }
            }
            if (badge.slug != "supporter") {
                BadgeRegistry.localizedDescription(badge).takeIf { it.isNotBlank() }?.let {
                    text(ticket, it, 14f, Theme.key_windowBackgroundWhiteGrayText, top = 8f)
                }
            }

            BadgeRegistry.ticketFor(userId)?.let { entry ->
                ticket.addView(Perforation(context, Theme.multAlpha(accent, 0.35f)),
                    LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 2, 0f, 16f, 0f, 12f))
                val row = LinearLayout(context).apply { gravity = Gravity.BOTTOM }
                fun column(caption: String, value: String, size: Float, valueColor: Int, end: Boolean) {
                    val side = if (end) Gravity.END else Gravity.START
                    val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                    text(column, caption, 12f, Theme.key_windowBackgroundWhiteGrayText).gravity = side
                    text(column, value, size, valueColor, true).gravity = side
                    row.addView(column, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
                }
                column(getString(R.string.InuSupporterNumber), "№ %04d".format(entry.number), 30f, Theme.key_featuredStickers_addButton, false)
                if (entry.since > 0) {
                    val date = SimpleDateFormat("MMMM yyyy", LocaleController.getInstance().currentLocale)
                        .format(Date(entry.since * 1000L))
                    column(getString(R.string.InuSupporterSince), date, 15f, Theme.key_windowBackgroundWhiteBlackText, true)
                }
                ticket.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
            }

            content.addView(card, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
            text(content, getString(R.string.InuSupporterCardNote), 14f, Theme.key_windowBackgroundWhiteGrayText, top = 14f)
        }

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
            }, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0f, if (filled) 18f else 4f, 0f, 0f))
        }
        action(R.string.InuDonateRow, true) { fragment.presentFragment(DonateActivity()) }
        action(R.string.InuSupporterMine, false) { Browser.openUrl(context, "https://t.me/entinyapp?start=badge") }
        sheet.useBackgroundTopPadding = false
        sheet.fixNavigationBar()
        fragment.showDialog(sheet)
    }

    private class EmojiSeal(context: Context, documentId: Long, color: Int) : View(context) {
        private val emoji = AnimatedEmojiDrawable.SwapAnimatedEmojiDrawable(this, dp(76f))

        init {
            emoji.set(documentId, false)
            emoji.setColor(color)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            emoji.attach()
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            emoji.detach()
        }

        override fun onDraw(canvas: Canvas) {
            emoji.setBounds(0, 0, width, height)
            emoji.draw(canvas)
        }
    }

    private class Perforation(context: Context, color: Int) : View(context) {
        private val path = Path()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(1.5f).toFloat()
            pathEffect = DashPathEffect(floatArrayOf(dp(5f).toFloat(), dp(4f).toFloat()), 0f)
            this.color = color
        }

        override fun onDraw(canvas: Canvas) {
            path.rewind()
            path.moveTo(0f, height / 2f)
            path.lineTo(width.toFloat(), height / 2f)
            canvas.drawPath(path, paint)
        }
    }
}
