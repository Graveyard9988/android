package desu.inugram.helpers.pillstack.pills

import android.annotation.SuppressLint
import android.content.Context
import desu.inugram.helpers.pillstack.PillType
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.Theme
import java.util.Calendar
import java.util.Date
import org.telegram.tlgen.*

// entiny: shows when the current account was last seen online, i.e. what others see while Ghost Mode hides you
@SuppressLint("ViewConstructor")
class LastSeenPill(context: Context, resourcesProvider: Theme.ResourcesProvider?) : BasePill(context, resourcesProvider) {
    private val seenCal = Calendar.getInstance()
    private val nowCal = Calendar.getInstance()

    init {
        setupPill(R.drawable.entiny_eye)
        onUpdateData(false)
    }

    override fun getPillId(): Int = PillType.LAST_SEEN.id

    override fun getRefreshInterval(): Long = 30_000L

    override fun onUpdateData(force: Boolean) {
        textView.setText(statusText(), force)
        markDataUpdated()
    }

    private fun statusText(): String {
        return when (val status = UserConfig.getInstance(UserConfig.selectedAccount).getCurrentUser()?.status) {
            is TLGen_UserStatus_userStatusOnline -> LocaleController.getString(R.string.Online)
            is TLGen_UserStatus_userStatusOffline -> formatSeen(status.expires.toLong() * 1000L)
            is TLGen_UserStatus_userStatusRecently -> LocaleController.getString(R.string.Lately)
            else -> "—"
        }
    }

    private fun formatSeen(millis: Long): String {
        seenCal.timeInMillis = millis
        nowCal.timeInMillis = System.currentTimeMillis()
        val sameDay = seenCal.get(Calendar.YEAR) == nowCal.get(Calendar.YEAR) &&
            seenCal.get(Calendar.DAY_OF_YEAR) == nowCal.get(Calendar.DAY_OF_YEAR)
        val formatter = if (sameDay) LocaleController.getInstance().getFormatterDay() else LocaleController.getInstance().getFormatterDayMonth()
        return formatter.format(Date(millis))
    }

    override fun onPillClicked() {
        onUpdateData(true)
    }

    override fun onPillLongClicked(): Boolean = showPillMenu { addSettingsEntry() }

    override fun updateColors() = applyPillColors()
}
