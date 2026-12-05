package desu.inugram.helpers.theme

import android.os.Build
import com.google.android.material.color.utilities.DynamicScheme
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.MaterialDynamicColors
import com.google.android.material.color.utilities.TonalPalette
import com.google.android.material.color.utilities.Variant

class MonetMaterialPalette private constructor(dark: Boolean, private val amoled: Boolean) {
    private val scheme = DynamicScheme(
        Hct.fromInt(MonetHelper.getColor("a1_600")),
        Variant.TONAL_SPOT,
        dark,
        0.0,
        systemPalette("a1"),
        systemPalette("a2"),
        systemPalette("a3"),
        systemPalette("n1"),
        systemPalette("n2"),
    )
    private val colors = MaterialDynamicColors()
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
            "m3_primary" -> colors.primary().getArgb(scheme)
            "m3_on_primary" -> colors.onPrimary().getArgb(scheme)
            "m3_primary_container" -> colors.primaryContainer().getArgb(scheme)
            "m3_on_primary_container" -> colors.onPrimaryContainer().getArgb(scheme)
            "m3_secondary" -> colors.secondary().getArgb(scheme)
            "m3_secondary_container" -> colors.secondaryContainer().getArgb(scheme)
            "m3_tertiary" -> colors.tertiary().getArgb(scheme)
            "m3_on_tertiary" -> colors.onTertiary().getArgb(scheme)
            "m3_surface" -> colors.surface().getArgb(scheme)
            "m3_surface_dim" -> colors.surfaceDim().getArgb(scheme)
            "m3_surface_container" -> colors.surfaceContainer().getArgb(scheme)
            "m3_surface_container_low" -> colors.surfaceContainerLow().getArgb(scheme)
            "m3_surface_container_high" -> colors.surfaceContainerHigh().getArgb(scheme)
            "m3_surface_container_highest" -> colors.surfaceContainerHighest().getArgb(scheme)
            "m3_on_surface" -> colors.onSurface().getArgb(scheme)
            "m3_on_surface_variant" -> colors.onSurfaceVariant().getArgb(scheme)
            "m3_outline_variant" -> colors.outlineVariant().getArgb(scheme)
            "m3_error" -> colors.error().getArgb(scheme)
            "m3_on_error" -> colors.onError().getArgb(scheme)
            "m3_success" -> success.tone(if (scheme.isDark) 80 else 40)
            "m3_on_success" -> success.tone(if (scheme.isDark) 20 else 100)
            else -> null
        }
    }

    companion object {
        private val success = TonalPalette.fromHueAndChroma(150.0, 48.0)
        private val blackSurfaces = setOf("m3_surface", "m3_surface_dim", "m3_surface_container_lowest")

        private fun systemPalette(family: String): TonalPalette =
            TonalPalette.fromHct(Hct.fromInt(MonetHelper.getColor(family + "_500")))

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
