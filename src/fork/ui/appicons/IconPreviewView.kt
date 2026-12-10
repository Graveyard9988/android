package desu.inugram.ui.appicons

import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import android.view.View
import androidx.core.content.ContextCompat
import org.telegram.ui.LauncherIconController.LauncherIcon

class IconPreviewView(context: Context, icon: LauncherIcon) : View(context) {
    private val layers = listOfNotNull(
        ContextCompat.getDrawable(context, icon.background),
        ContextCompat.getDrawable(context, icon.foreground),
    )
    private val mask = Path()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val bleed = minOf(w, h) / 4
        for (layer in layers) layer.setBounds(-bleed, -bleed, w + bleed, h + bleed)
        val radius = minOf(w, h) * 0.24f
        mask.rewind()
        mask.addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), radius, radius, Path.Direction.CW)
    }

    override fun onDraw(canvas: Canvas) {
        val save = canvas.save()
        canvas.clipPath(mask)
        for (layer in layers) layer.draw(canvas)
        canvas.restoreToCount(save)
    }
}
