package desu.inugram.ui.settings

import android.view.View
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.chat.AttachHideHelper
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.Cells.TextCheckCell
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class AttachMenuHideSettingsActivity : SettingsPageActivity() {

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuAttachHideMenu)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuAttachHideMenu)))
        AttachHideHelper.items.forEachIndexed { index, (key, textRes) ->
            items.add(
                UItem.asCheck(BASE_ID + index, LocaleController.getString(textRes))
                    .setChecked(AttachHideHelper.isHidden(key))
            )
        }
        items.add(UItem.asShadow(null))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        val index = item.id - BASE_ID
        if (index !in AttachHideHelper.items.indices) return
        val key = AttachHideHelper.items[index].first
        val nowHidden = !AttachHideHelper.isHidden(key)
        AttachHideHelper.setHidden(key, nowHidden)
        (view as? TextCheckCell)?.isChecked = nowHidden
    }

    companion object {
        private val BASE_ID = InuUtils.generateId()
    }
}
