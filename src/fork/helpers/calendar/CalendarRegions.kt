package desu.inugram.helpers.calendar

import android.icu.util.ULocale
import desu.inugram.InuConfig
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R

// entiny: the regions Calendar Pro can switch to, each one maps to an ICU calendar
object CalendarRegions {
    const val OFF_ID = "off"

    enum class Group(val titleRes: Int) {
        PERSIAN(R.string.InuCalendarGroupPersian),
        HIJRI(R.string.InuCalendarGroupHijri),
        OTHER(R.string.InuCalendarGroupOther),
    }

    class Region(val id: String, val calendar: String, val group: Group)

    val REGIONS: List<Region> = listOf(
        Region("ir", "persian", Group.PERSIAN),
        Region("af", "persian", Group.PERSIAN),
        Region("sa", "islamic-umalqura", Group.HIJRI),
        Region("ae", "islamic-umalqura", Group.HIJRI),
        Region("eg", "islamic-civil", Group.HIJRI),
        Region("iq", "islamic-civil", Group.HIJRI),
        Region("pk", "islamic-civil", Group.HIJRI),
        Region("my", "islamic", Group.HIJRI),
        Region("ma", "islamic", Group.HIJRI),
        Region("id", "islamic-tbla", Group.HIJRI),
        Region("in", "indian", Group.OTHER),
        Region("il", "hebrew", Group.OTHER),
        Region("th", "buddhist", Group.OTHER),
        Region("kh", "buddhist", Group.OTHER),
        Region("jp", "japanese", Group.OTHER),
        Region("tw", "roc", Group.OTHER),
        Region("cn", "chinese", Group.OTHER),
        Region("kr", "dangi", Group.OTHER),
        Region("et", "ethiopic", Group.OTHER),
        Region("er", "ethiopic", Group.OTHER),
        Region("cop", "coptic", Group.OTHER),
    )

    fun find(id: String?): Region? = REGIONS.firstOrNull { it.id == id }

    // entiny: an id that is not in the list (old backup, edited prefs) counts as off
    fun current(): Region? = find(InuConfig.CALENDAR_REGION.value)

    fun currentCalendar(): String = current()?.calendar ?: ""

    // entiny: countries use the ICU name in the app language, the Coptic entry has no country of its own
    fun displayName(region: Region): String {
        if (region.id == "cop") return LocaleController.getString(R.string.InuCalendarCopts)
        val base = LocaleController.getInstance().currentLocale
        return ULocale("", region.id.uppercase()).getDisplayCountry(ULocale.forLocale(base))
    }

    fun glyphRes(calendar: String): Int = when (calendar) {
        "persian" -> R.drawable.inu_calendar_sun
        "islamic-umalqura", "islamic-civil", "islamic", "islamic-tbla" -> R.drawable.inu_calendar_moon
        "indian" -> R.drawable.inu_calendar_chakra
        "hebrew" -> R.drawable.inu_calendar_star
        "buddhist" -> R.drawable.inu_calendar_wheel
        "japanese" -> R.drawable.inu_calendar_rising
        "roc" -> R.drawable.inu_calendar_rays
        "chinese", "dangi" -> R.drawable.inu_calendar_lantern
        "ethiopic", "coptic" -> R.drawable.inu_calendar_cross
        else -> R.drawable.inu_calendar_other
    }
}
