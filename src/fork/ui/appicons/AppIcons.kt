package desu.inugram.ui.appicons

// entiny: ported from exteraless (app.exteraless.appicons), GPL-3.0

import desu.inugram.helpers.security.ParanoiaHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.ui.LauncherIconController
import org.telegram.ui.LauncherIconController.LauncherIcon

object AppIcons {
    private val descriptions = mapOf(
        LauncherIcon.DEFAULT to R.string.InuAppIconDescDefault,
        LauncherIcon.OLD to R.string.InuAppIconDescOld,
        LauncherIcon.INU_TRIBUTE to R.string.InuAppIconDescInuTribute,
        LauncherIcon.RADAR to R.string.InuAppIconDescRadar,
        LauncherIcon.CONSTELLATION to R.string.InuAppIconDescConstellation,
        LauncherIcon.ORBIT to R.string.InuAppIconDescOrbit,
        LauncherIcon.AVATAR to R.string.InuAppIconDescAvatar,
        LauncherIcon.NOTHING to R.string.InuAppIconDescNothing,
        LauncherIcon.MONO to R.string.InuAppIconDescMono,
        LauncherIcon.SUNSET to R.string.InuAppIconDescSunset,
        LauncherIcon.AMETHYST to R.string.InuAppIconDescAmethyst,
        LauncherIcon.AURORA to R.string.InuAppIconDescAurora,
        LauncherIcon.GOOGLE26 to R.string.InuAppIconDescGoogle26,
        LauncherIcon.LUNAR to R.string.InuAppIconDescLunar,
        LauncherIcon.MATHBOOK to R.string.InuAppIconDescMathBook,
        LauncherIcon.JUNGLE to R.string.InuAppIconDescJungle,
        LauncherIcon.GOLD to R.string.InuAppIconDescGold,
        LauncherIcon.DISH to R.string.InuAppIconDescDish,
        LauncherIcon.BLUSH to R.string.InuAppIconDescBlush,
        LauncherIcon.NOX_SKY to R.string.InuAppIconDescNoxSky,
        LauncherIcon.INVERSE to R.string.InuAppIconDescInverse,
        LauncherIcon.OSU to R.string.InuAppIconDescOsu,
        LauncherIcon.AMONG_US to R.string.InuAppIconDescAmongUs,
        LauncherIcon.CRIMSON to R.string.InuAppIconDescCrimson,
    )

    private val authors = mapOf(
        LauncherIcon.ORBIT to "@xiurann",
        LauncherIcon.AVATAR to "@xiurann",
        LauncherIcon.NOTHING to "@xiurann",
        LauncherIcon.MONO to "@xiurann",
        LauncherIcon.SUNSET to "@xiurann",
        LauncherIcon.AMETHYST to "@xiurann",
        LauncherIcon.AURORA to "@xiurann",
        LauncherIcon.GOOGLE26 to "@xiurann",
        LauncherIcon.LUNAR to "@xiurann",
        LauncherIcon.MATHBOOK to "@xiurann",
        LauncherIcon.JUNGLE to "@xiurann",
        LauncherIcon.BLUSH to "@xiurann",
        LauncherIcon.NOX_SKY to "@xiurann",
        LauncherIcon.INVERSE to "@xiurann",
        LauncherIcon.OSU to "@xiurann",
        LauncherIcon.AMONG_US to "@xiurann",
        LauncherIcon.CRIMSON to "@mkr_infinity",
    )


    @Volatile
    private var pending: LauncherIcon? = null
    val isApplying: Boolean get() = pending != null
    private val listeners = LinkedHashSet<() -> Unit>()

    fun addChangeListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeChangeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun title(icon: LauncherIcon): CharSequence = LocaleController.getString(
        if (icon == LauncherIcon.DISGUISE && !ParanoiaHelper.isDisguised()) R.string.InuDisguiseName else icon.title,
    )

    fun description(icon: LauncherIcon): CharSequence? {
        val text = LocaleController.getString(descriptions[icon] ?: return null)
        val author = authors[icon] ?: return text
        return text + " · " + LocaleController.formatString(R.string.InuAppIconBy, author)
    }

    fun available(account: Int): List<LauncherIcon> {
        val icons = ArrayList(LauncherIcon.values().asList())
        ParanoiaHelper.filterLauncherIcons(icons)
        if (LauncherIcon.DISGUISE !in icons) {
            icons.add(icons.indexOf(LauncherIcon.STOCK) + 1, LauncherIcon.DISGUISE)
        }
        if (MessagesController.getInstance(account).premiumFeaturesBlocked()) {
            icons.removeAll { it.premium }
        }
        return icons
    }

    fun locked(icon: LauncherIcon): Boolean = icon.premium && !UserConfig.hasPremiumOnAccounts()

    fun current(): LauncherIcon {
        pending?.let { return it }
        return LauncherIcon.values().firstOrNull { LauncherIconController.isEnabled(it) } ?: LauncherIcon.DEFAULT
    }

    fun apply(icon: LauncherIcon, onComplete: (Boolean) -> Unit) {
        if (isApplying) return
        pending = icon
        Utilities.globalQueue.postRunnable {
            val applied = try {
                LauncherIconController.setIcon(icon)
                LauncherIconController.isEnabled(icon)
            } catch (e: RuntimeException) {
                FileLog.e(e)
                false
            }
            AndroidUtilities.runOnUIThread {
                pending = null
                listeners.toList().forEach { it() }
                onComplete(applied)
            }
        }
    }
}
