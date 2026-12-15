package desu.inugram.ui.appicons

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ActionBar.ThemeBind
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.LauncherIconController.LauncherIcon

class AppIconCell(
    context: Context,
    private val provider: Theme.ResourcesProvider?,
    val icon: LauncherIcon,
) : LinearLayout(context) {
    private val title = TextView(context)
    private val status = ImageView(context)

    init {
        orientation = VERTICAL
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        minimumHeight = dp(98f)
        setPadding(dp(4f), dp(8f), dp(4f), dp(8f))
        isFocusable = true

        val artwork = FrameLayout(context)
        artwork.isDuplicateParentStateEnabled = true
        artwork.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val preview = IconPreviewView(context, icon)
        preview.isDuplicateParentStateEnabled = true
        preview.foreground = Theme.createRadSelectorDrawable(Theme.getColor(Theme.key_listSelector, provider), 13, 13)
        artwork.addView(preview, LayoutHelper.createFrame(52, 52, Gravity.CENTER))
        status.scaleType = ImageView.ScaleType.CENTER_INSIDE
        status.setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
        status.setColorFilter(Color.WHITE)
        artwork.addView(status, LayoutHelper.createFrame(18f, 18f, Gravity.END or Gravity.BOTTOM, 0f, 0f, 0f, 0f))
        addView(artwork, LayoutParams(dp(60f), dp(58f)))

        title.text = AppIcons.title(icon)
        title.textSize = 12f
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        title.gravity = Gravity.CENTER
        title.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        ThemeBind.textColor(title, Theme.key_windowBackgroundWhiteBlackText, provider)
        val titleParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        titleParams.topMargin = dp(4f)
        addView(title, titleParams)
        contentDescription = AppIcons.description(icon)?.let { "${title.text}. $it" } ?: title.text
    }

    fun bindSelection(selected: Boolean) {
        isSelected = selected
        val locked = AppIcons.locked(icon)
        val accent = Theme.getColor(Theme.key_featuredStickers_addButton, provider)
        status.visibility = if (selected || locked) VISIBLE else GONE
        status.setImageResource(if (selected) R.drawable.msg_check_s else R.drawable.entiny_app_passcode)
        val statusColor = if (selected) accent else Color.DKGRAY
        status.background = Theme.createCircleDrawable(dp(18f), statusColor)
    }
}
