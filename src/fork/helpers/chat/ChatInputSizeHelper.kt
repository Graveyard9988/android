package desu.inugram.helpers.chat

import android.util.TypedValue
import org.telegram.ui.ChatActivity
import org.telegram.ui.LaunchActivity

object ChatInputSizeHelper {
    const val MIN_SIZE = 12f
    const val MAX_SIZE = 40f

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
                val field = (fragment as? ChatActivity)?.chatActivityEnterView?.editField ?: continue
                field.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
            }
        }
    }
}
