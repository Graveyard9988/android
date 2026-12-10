package desu.inugram.helpers.chat

import android.util.TypedValue
import org.telegram.ui.ChatActivity
import org.telegram.ui.LaunchActivity
import kotlin.math.abs

object ChatInputSizeHelper {
    const val MIN_SIZE = 12f
    const val MAX_SIZE = 40f

    @JvmStatic
    fun clamp(size: Float): Float = size.coerceIn(MIN_SIZE, MAX_SIZE)

    // entiny: the enter view reads the size once, when its field is built, so a chat that is
    // already open under the settings screen would keep the old size until it was reopened
    @JvmStatic
    fun applyToOpenChats() {
        val activity = LaunchActivity.instance ?: return
        val size = ChatHelper.getChatInputTextSize()
        val layouts = listOfNotNull(activity.actionBarLayout, activity.rightActionBarLayout, activity.layersActionBarLayout)
        for (layout in layouts) {
            val fragments = layout.fragmentStack ?: continue
            for (fragment in ArrayList(fragments)) {
                val enterView = (fragment as? ChatActivity)?.chatActivityEnterView ?: continue
                val field = enterView.editField ?: continue
                val px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, size, field.resources.displayMetrics)
                if (abs(field.textSize - px) < 0.5f) continue
                field.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
                // entiny: the placeholder is a StaticLayout measured at the old size, and
                // setHintText keeps it when the text is unchanged, so blank it before the rebuild
                field.setHintText("", false)
                enterView.updateFieldHint(false)
            }
        }
    }
}
