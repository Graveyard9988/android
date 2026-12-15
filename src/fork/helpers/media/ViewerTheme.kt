package desu.inugram.helpers.media

import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.drawable.Drawable
import org.telegram.ui.ActionBar.Theme

class ViewerTheme(private val current: () -> Theme.ResourcesProvider?) : Theme.ResourcesProvider {
    override fun getColor(key: Int) = current()?.getColor(key) ?: Theme.getColor(key)
    override fun getColorOrDefault(key: Int) = current()?.getColorOrDefault(key) ?: Theme.getColor(key)
    override fun getCurrentColor(key: Int) = current()?.getCurrentColor(key) ?: Theme.getCurrentColor(key)
    override fun isDark() = current()?.isDark ?: Theme.isCurrentThemeDark()
    override fun isCompactMode() = Theme.isCompactMode(current())
    override fun getPaint(paintKey: String): Paint? = Theme.getThemePaint(paintKey, current())
    override fun getDrawable(drawableKey: String): Drawable? = current()?.getDrawable(drawableKey)
    override fun getAnimatedEmojiColorFilter(): ColorFilter? = Theme.getAnimatedEmojiColorFilter(current())
    override fun hasGradientService() = current()?.hasGradientService() == true

    override fun setAnimatedColor(key: Int, color: Int) {
        current()?.setAnimatedColor(key, color)
    }

    override fun applyServiceShaderMatrix(w: Int, h: Int, translationX: Float, translationY: Float) {
        current()?.applyServiceShaderMatrix(w, h, translationX, translationY)
            ?: Theme.applyServiceShaderMatrix(w, h, translationX, translationY)
    }
}
