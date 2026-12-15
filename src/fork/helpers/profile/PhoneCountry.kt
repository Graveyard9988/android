package desu.inugram.helpers.profile

import desu.inugram.InuConfig
import org.telegram.PhoneFormat.PhoneFormat
import org.telegram.messenger.LocaleController
import org.telegram.messenger.LocationController
import org.telegram.messenger.R
import java.util.Locale

object PhoneCountry {
    private val countries by lazy { Locale.getISOCountries().toSet() }

    @JvmStatic
    fun subtitle(phone: String?, anonymous: Boolean): String {
        val fallback = if (anonymous) R.string.AnonymousNumber else R.string.PhoneMobile
        if (!InuConfig.PHONE_COUNTRY.value || phone.isNullOrBlank()) return LocaleController.getString(fallback)
        val digits = PhoneFormat.stripExceptNumbers(phone)
        if (anonymous || digits.startsWith("888") && digits.length == 11) {
            return LocaleController.getString(R.string.InuAnonymousPhoneNumber)
        }
        val iso = region(digits) ?: return LocaleController.getString(fallback)
        val locale = LocaleController.getInstance().currentLocale ?: Locale.getDefault()
        val name = Locale("", iso).getDisplayCountry(locale)
        if (name.isBlank() || name == iso) return LocaleController.getString(fallback)
        return "${LocationController.countryCodeToEmoji(iso)} $name"
    }

    private fun region(digits: String): String? {
        if (digits.length !in 5..15) return null
        return when (digits[0]) {
            '1' -> if (digits.length == 11) northAmerica(digits.substring(1, 4).toInt()) else null
            '7' -> if (digits.length != 11) null else when (digits[1]) {
                '0', '6', '7' -> "KZ"
                '2', '3', '4', '5', '8', '9' -> "RU"
                else -> null
            }
            else -> {
                val info = PhoneFormat.getInstance().findCallingCodeInfo(digits) ?: return null
                info.countries.firstNotNullOfOrNull { it.uppercase(Locale.US).takeIf(countries::contains) }
            }
        }
    }

    // entiny: +1 geographic area codes from libphonenumber PhoneNumberMetadata.xml, excluding shared services.
    private fun northAmerica(area: Int): String? = when (area) {
        268 -> "AG"
        264 -> "AI"
        684 -> "AS"
        246 -> "BB"
        441 -> "BM"
        242 -> "BS"
        204, 226, 236, 249, 250, 257, 263, 273, 289, 306, 343, 354, 365, 367, 368, 382, 403, 416, 418,
        428, 431, 437, 438, 450, 468, 474, 506, 514, 519, 548, 579, 581, 584, 587, 604, 613, 639, 647,
        672, 683, 705, 709, 742, 753, 778, 780, 782, 807, 819, 825, 867, 873, 879, 902, 905, 942 -> "CA"
        767 -> "DM"
        809, 829, 849 -> "DO"
        473 -> "GD"
        671 -> "GU"
        658, 876 -> "JM"
        869 -> "KN"
        345 -> "KY"
        758 -> "LC"
        670 -> "MP"
        664 -> "MS"
        787, 939 -> "PR"
        721 -> "SX"
        649 -> "TC"
        868 -> "TT"
        201, 202, 203, 205, 206, 207, 208, 209, 210, 212, 213, 214, 215, 216, 217, 218, 219, 220, 223,
        224, 225, 227, 228, 229, 231, 234, 235, 239, 240, 248, 251, 252, 253, 254, 256, 260, 262, 267,
        269, 270, 272, 274, 276, 279, 281, 283, 301, 302, 303, 304, 305, 307, 308, 309, 310, 312, 313,
        314, 315, 316, 317, 318, 319, 320, 321, 323, 324, 325, 326, 327, 329, 330, 331, 332, 334, 336,
        337, 339, 341, 346, 347, 350, 351, 352, 353, 360, 361, 363, 364, 369, 380, 385, 386, 401, 402,
        404, 405, 406, 407, 408, 409, 410, 412, 413, 414, 415, 417, 419, 423, 424, 425, 430, 432, 434,
        435, 440, 442, 443, 445, 447, 448, 458, 463, 464, 469, 470, 472, 475, 478, 479, 480, 484, 501,
        502, 503, 504, 505, 507, 508, 509, 510, 512, 513, 515, 516, 517, 518, 520, 530, 531, 534, 539,
        540, 541, 551, 557, 559, 561, 562, 563, 564, 567, 570, 571, 572, 573, 574, 575, 580, 582, 585,
        586, 601, 602, 603, 605, 606, 607, 608, 609, 610, 612, 614, 615, 616, 617, 618, 619, 620, 623,
        626, 628, 629, 630, 631, 636, 640, 641, 645, 646, 650, 651, 656, 657, 659, 660, 661, 662, 667,
        669, 678, 680, 681, 682, 686, 689, 701, 702, 703, 704, 706, 707, 708, 712, 713, 714, 715, 716,
        717, 718, 719, 720, 724, 725, 726, 727, 728, 730, 731, 732, 734, 737, 738, 740, 743, 747, 748,
        754, 757, 760, 762, 763, 765, 769, 770, 771, 772, 773, 774, 775, 779, 781, 785, 786, 801, 802,
        803, 804, 805, 806, 808, 810, 812, 813, 814, 815, 816, 817, 818, 820, 821, 826, 828, 830, 831,
        832, 835, 838, 839, 840, 843, 845, 847, 848, 850, 854, 856, 857, 858, 859, 860, 862, 863, 864,
        865, 870, 872, 878, 901, 903, 904, 906, 907, 908, 909, 910, 912, 913, 914, 915, 916, 917, 918,
        919, 920, 925, 928, 929, 930, 931, 934, 936, 937, 938, 940, 941, 943, 945, 947, 948, 949, 951,
        952, 954, 956, 959, 970, 971, 972, 973, 975, 978, 979, 980, 983, 984, 985, 986, 989 -> "US"
        784 -> "VC"
        284 -> "VG"
        340 -> "VI"
        else -> null
    }
}
