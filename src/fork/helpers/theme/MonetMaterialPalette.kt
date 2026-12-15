package desu.inugram.helpers.theme

import android.os.Build
import google_material.Hct

class MonetMaterialPalette private constructor(private val dark: Boolean, private val amoled: Boolean) {
    private val primary = systemPalette("a1")
    private val secondary = systemPalette("a2")
    private val tertiary = systemPalette("a3")
    private val neutral = systemPalette("n1")
    private val neutralVariant = systemPalette("n2")
    private val resolvedRoles = HashMap<String, Int>()

    fun resolve(value: String): Int? {
        val token = value.substringBefore('@')
        val color = when {
            token.startsWith("m3_") -> resolvedRoles[token] ?: (role(token) ?: return null).also { resolvedRoles[token] = it }
            token.startsWith("a") || token.startsWith("n") -> MonetHelper.getColor(token)
            else -> return null
        }
        if ('@' !in value) return color
        val percent = value.substringAfter('@').toIntOrNull() ?: return null
        if (percent !in 0..100) return null
        return (color and 0x00FFFFFF) or (((percent * 255 + 50) / 100) shl 24)
    }

    private fun role(token: String): Int? {
        if (amoled && token in blackSurfaces) return 0xFF000000.toInt()
        return when (token) {
            "m3_primary" -> primary.tone(40, 80)
            "m3_on_primary" -> primary.tone(100, 20)
            "m3_primary_container" -> primary.tone(90, 30)
            "m3_on_primary_container" -> primary.tone(10, 90)
            "m3_secondary" -> secondary.tone(40, 80)
            "m3_secondary_container" -> secondary.tone(90, 30)
            "m3_tertiary" -> tertiary.tone(40, 80)
            "m3_on_tertiary" -> tertiary.tone(100, 20)
            "m3_surface" -> neutral.tone(98, 6)
            "m3_surface_dim" -> neutral.tone(87, 6)
            "m3_surface_container" -> neutral.tone(94, 12)
            "m3_surface_container_low" -> neutral.tone(96, 10)
            "m3_surface_container_high" -> neutral.tone(92, 17)
            "m3_surface_container_highest" -> neutral.tone(90, 22)
            "m3_on_surface" -> neutral.tone(10, 90)
            "m3_on_surface_variant" -> neutralVariant.tone(30, 80)
            "m3_outline_variant" -> neutralVariant.tone(80, 30)
            "m3_error" -> tone(25.0, 84.0, 40, 80)
            "m3_on_error" -> tone(25.0, 84.0, 100, 20)
            "m3_success" -> tone(150.0, 48.0, 40, 80)
            "m3_on_success" -> tone(150.0, 48.0, 100, 20)
            else -> null
        }
    }

    private fun Hct.tone(light: Int, night: Int) = tone(hue, chroma, light, night)

    private fun tone(hue: Double, chroma: Double, light: Int, night: Int) =
        Hct.from(hue, chroma, (if (dark) night else light).toDouble()).toInt()

    companion object {
        private val blackSurfaces = setOf("m3_surface", "m3_surface_dim", "m3_surface_container_lowest")

        private fun systemPalette(family: String) = Hct.fromInt(MonetHelper.getColor(family + "_500"))

        @JvmStatic
        fun forAsset(assetName: String?): MonetMaterialPalette? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
            return when (MonetStyle.asset(assetName)) {
                "monet_light_m3.attheme" -> MonetMaterialPalette(dark = false, amoled = false)
                "monet_dark_m3.attheme" -> MonetMaterialPalette(dark = true, amoled = false)
                "monet_amoled_m3.attheme" -> MonetMaterialPalette(dark = true, amoled = true)
                else -> null
            }
        }
    }
}
