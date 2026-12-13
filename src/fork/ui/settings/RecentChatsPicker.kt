package desu.inugram.ui.settings

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.TypedValue
import android.view.Gravity
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import desu.inugram.InuConfig
import desu.inugram.helpers.dialogs.RecentChatsHelper
import desu.inugram.helpers.theme.SpringFloat
import desu.inugram.helpers.theme.SpringMotion
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.UItem

internal class RecentChatsPicker private constructor(context: Context, private val styles: Boolean) : LinearLayout(context) {
    companion object {
        private val limits = intArrayOf(25, 100, 500, 0)
        private val titles = intArrayOf(R.string.InuRecentChatsStylePopup, R.string.InuRecentChatsStyleSidebar,
            R.string.InuRecentChatsStylePage, R.string.InuRecentChatsStyleStrip)

        fun item(page: SchemaPageActivity, id: Int, styles: Boolean): UItem {
            val picker = page.remember(id) { RecentChatsPicker(page.context!!, styles) }
            picker.bind(false)
            return UItem.asCustom(id, picker).also { it.intValue = LayoutParams.WRAP_CONTENT }
        }
    }

    private val options = ArrayList<Option>(4)
    private val heading = TextView(context)

    init {
        orientation = VERTICAL
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutDirection = if (LocaleController.isRTL) LAYOUT_DIRECTION_RTL else LAYOUT_DIRECTION_LTR
        setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        heading.typeface = AndroidUtilities.bold()
        heading.setPadding(dp(4f), 0, dp(4f), dp(8f))
        addView(heading)
        val columns = if (styles) 2 else 4
        repeat(4 / columns) { row ->
            val line = LinearLayout(context).apply { isBaselineAligned = false }
            addView(line, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                if (row > 0) topMargin = dp(8f)
            })
            repeat(columns) { column ->
                val index = row * columns + column
                val option = Option(context, if (styles) index else null)
                options.add(option)
                line.addView(option, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                    if (column > 0) marginStart = dp(if (styles) 8f else 4f)
                })
                option.setOnClickListener {
                    if (option.isSelected) return@setOnClickListener
                    if (styles) {
                        InuConfig.RECENT_CHATS_STYLE.value = index
                        RecentChatsHelper.notifyChanged()
                    } else {
                        InuConfig.RECENT_CHATS_LIMIT.value = limits[index]
                    }
                    bind(true)
                }
            }
        }
    }

    private fun bind(animated: Boolean) {
        heading.text = getString(if (styles) R.string.InuRecentChatsStyle else R.string.InuRecentChatsLimit)
        heading.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader))
        val selected = if (styles) InuConfig.RECENT_CHATS_STYLE.value else limits.indexOf(InuConfig.RECENT_CHATS_LIMIT.value)
        options.forEachIndexed { i, option ->
            val label = when {
                styles -> getString(titles[i])
                limits[i] == 0 -> getString(R.string.InuRecentChatsLimitUnlimited)
                else -> limits[i].toString()
            }
            option.text = if (!styles && limits[i] == 0) "∞" else label
            option.contentDescription = "${heading.text}, $label"
            option.select(i == selected, animated)
        }
    }

    private class Option(context: Context, private val style: Int?) : TextView(context) {
        private val previewPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val motion = SpringFloat(0f) { invalidate() }

        init {
            gravity = Gravity.CENTER
            minimumHeight = dp(48f)
            typeface = AndroidUtilities.bold()
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (style == null) 15f else 13f)
            setPadding(dp(4f), dp(if (style == null) 8f else 68f), dp(4f), dp(8f))
            isFocusable = true
        }

        fun select(checked: Boolean, animated: Boolean) {
            isSelected = checked
            setTextColor(Theme.getColor(if (checked) Theme.key_windowBackgroundWhiteBlueText else Theme.key_windowBackgroundWhiteBlackText))
            val target = if (checked) 1f else 0f
            if (animated && SpringMotion.enabled()) motion.animateTo(target) else motion.snapTo(target)
            invalidate()
        }

        override fun onDetachedFromWindow() {
            motion.snapTo(if (isSelected) 1f else 0f)
            super.onDetachedFromWindow()
        }

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.className = RadioButton::class.java.name
            info.isCheckable = true
            info.isChecked = isSelected
        }

        override fun onDraw(canvas: Canvas) {
            val surface = Theme.getColor(Theme.key_windowBackgroundWhite)
            val ink = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)
            val accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText)
            val progress = motion.value.coerceIn(0f, 1f)
            val radius = dp(14f).toFloat()
            previewPaint.color = ColorUtils.blendARGB(surface, ColorUtils.blendARGB(ink, accent, progress),
                if (isPressed || isFocused) 0.2f else 0.055f + progress * 0.065f)
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, previewPaint)
            if (progress > 0f || isFocused) {
                previewPaint.style = Paint.Style.STROKE
                previewPaint.strokeWidth = dp(2f).toFloat()
                val inset = previewPaint.strokeWidth / 2f
                previewPaint.color = Theme.multAlpha(accent, if (isFocused) 1f else progress)
                canvas.drawRoundRect(inset, inset, width - inset, height - inset, radius, radius, previewPaint)
                previewPaint.style = Paint.Style.FILL
            }
            if (style != null) {
                canvas.save()
                canvas.translate(width / 2f, dp(34f).toFloat())
                val scale = minOf((width - dp(12f)) / 96f, dp(54f) / 56f).coerceAtLeast(0f)
                val zoom = scale * (0.93f + 0.07f * motion.value)
                canvas.scale(zoom, zoom)
                canvas.translate(-48f, -28f)
                preview(canvas, style, surface, ColorUtils.blendARGB(surface, ink, 0.22f), accent)
                canvas.restore()
            }
            super.onDraw(canvas)
        }

        private fun preview(c: Canvas, mode: Int, surface: Int, muted: Int, accent: Int) {
            previewPaint.color = surface
            c.drawRoundRect(0f, 0f, 96f, 56f, 7f, 7f, previewPaint)
            val page = mode == InuConfig.RecentChatsStyleItem.PAGE
            val strip = mode == InuConfig.RecentChatsStyleItem.STRIP
            previewPaint.color = if (page) accent else muted
            c.drawRoundRect(6f, 5f, 37f, 9f, 2f, 2f, previewPaint)
            repeat(if (strip) 2 else 3) { i ->
                val y = (if (strip) 34f else 19f) + 14f * i
                previewPaint.color = if (page) accent else muted
                c.drawCircle(11f, y, 5f, previewPaint)
                previewPaint.color = muted
                c.drawRoundRect(20f, y - 3f, 56f - i * 5f, y, 1.5f, 1.5f, previewPaint)
                c.drawRoundRect(20f, y + 2f, 74f - i * 6f, y + 4f, 1f, 1f, previewPaint)
            }
            previewPaint.color = accent
            when (mode) {
                InuConfig.RecentChatsStyleItem.POPUP -> {
                    c.drawRoundRect(39f, 7f, 91f, 49f, 6f, 6f, previewPaint)
                    previewPaint.color = surface
                    repeat(3) { i ->
                        val y = 16f + 12f * i
                        c.drawCircle(48f, y, 4f, previewPaint)
                        c.drawRoundRect(56f, y - 1.5f, 84f, y + 1.5f, 1.5f, 1.5f, previewPaint)
                    }
                }
                InuConfig.RecentChatsStyleItem.SIDEBAR -> {
                    c.drawRoundRect(74f, 3f, 92f, 53f, 8f, 8f, previewPaint)
                    previewPaint.color = surface
                    repeat(3) { c.drawCircle(83f, 14f + it * 14f, 5f, previewPaint) }
                }
                InuConfig.RecentChatsStyleItem.STRIP -> {
                    c.drawRoundRect(4f, 12f, 92f, 26f, 7f, 7f, previewPaint)
                    previewPaint.color = surface
                    repeat(6) { c.drawCircle(13f + it * 14f, 19f, 4.5f, previewPaint) }
                }
            }
        }
    }
}
