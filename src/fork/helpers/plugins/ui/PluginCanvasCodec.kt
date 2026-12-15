package desu.inugram.helpers.plugins.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.os.Build
import desu.inugram.core.plugins.PluginWire.refuse
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object PluginCanvasCodec {
    const val FIELD = '\u001e'
    const val ITEM = '\u001f'

    const val STYLE_COLOR = 0
    const val STYLE_LINEAR = 1
    const val STYLE_RADIAL = 2
    const val STYLE_CONIC = 3
    const val STYLE_PATTERN = 4

    const val SOURCE_IMAGE = 0
    const val SOURCE_CANVAS = 1

    private const val BLUR_SIGMA_PER_RADIUS = 0.57735f

    val NO_BYTES = ByteArray(0)
    private val NO_FLOATS = FloatArray(0)
    private val NO_INTS = IntArray(0)
    private val EMPTY_STOP_COLORS = intArrayOf(0, 0)
    private val UNIT_STOPS = floatArrayOf(0f, 1f)

    class PaintSpec {
        var alpha = 1f
        var composite = 0
        var shadowBlur = 0f
        var shadowDx = 0f
        var shadowDy = 0f
        var shadowColor = 0
        var style = STYLE_COLOR
        var color = 0
        val coords = FloatArray(6)
        var stopCount = 0
        var stopOffsets: FloatArray = NO_FLOATS
        var stopColors: IntArray = NO_INTS
        var patternSource = 0
        var patternId = 0L
        var repeat = 0
        val patternMatrix = Matrix()
    }

    class StrokeSpec {
        var width = 0f
        var cap = 0
        var join = 0
        var miter = 0f
        var dashOffset = 0f
        var dash: FloatArray = NO_FLOATS
    }

    fun decodeTable(strings: String): List<String> {
        val out = ArrayList<String>()
        var at = 0
        while (at < strings.length) {
            val separator = strings.indexOf(ITEM, at)
            if (separator < 0) break
            val length = strings.substring(at, separator).toIntOrNull() ?: break
            val start = separator + 1
            val end = (start + length).coerceIn(start, strings.length)
            out.add(strings.substring(start, end))
            at = end
        }
        return out
    }

    class Reader(bytes: ByteArray, private val strings: String = "") {
        private val buffer: ByteBuffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        private val table: List<String> by lazy { decodeTable(strings) }
        private val matrixValues = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f)
        private val commandMatrix = Matrix()
        private val scratchPath = Path()
        private val scratchPaintSpec = PaintSpec()
        private val scratchStrokeSpec = StrokeSpec()

        fun text(): String = table.getOrNull(i32()) ?: refuse("internal", "canvas: no such entry in the string table")

        fun has(): Boolean = buffer.hasRemaining()
        fun u8(): Int = buffer.get().toInt() and 0xff
        fun i32(): Int = buffer.int
        fun i64(): Long = buffer.long
        fun f(): Float = buffer.float

        private fun readMatrix(target: Matrix): Matrix {
            matrixValues[0] = f()
            matrixValues[3] = f()
            matrixValues[1] = f()
            matrixValues[4] = f()
            matrixValues[2] = f()
            matrixValues[5] = f()
            target.setValues(matrixValues)
            return target
        }

        fun matrix(): Matrix = readMatrix(commandMatrix)

        fun paint(): PaintSpec {
            val spec = scratchPaintSpec
            spec.alpha = f()
            spec.composite = u8()
            spec.shadowBlur = f()
            spec.shadowDx = f()
            spec.shadowDy = f()
            spec.shadowColor = i32()
            spec.style = u8()
            spec.stopCount = 0
            when (spec.style) {
                STYLE_COLOR -> spec.color = i32()
                STYLE_PATTERN -> {
                    spec.patternSource = u8()
                    spec.patternId = i64()
                    spec.repeat = u8()
                    readMatrix(spec.patternMatrix)
                }
                else -> {
                    val count = when (spec.style) {
                        STYLE_LINEAR -> 4
                        STYLE_RADIAL -> 6
                        else -> 3
                    }
                    for (i in 0 until count) spec.coords[i] = f()
                    val n = i32()
                    spec.stopCount = n
                    if (n == 0) {
                        spec.stopOffsets = NO_FLOATS
                        spec.stopColors = NO_INTS
                    } else {
                        val offsets = FloatArray(n)
                        val colors = IntArray(n)
                        for (i in 0 until n) {
                            offsets[i] = f()
                            colors[i] = i32()
                        }
                        spec.stopOffsets = offsets
                        spec.stopColors = colors
                    }
                }
            }
            return spec
        }

        fun stroke(): StrokeSpec {
            val spec = scratchStrokeSpec
            spec.width = f()
            spec.cap = u8()
            spec.join = u8()
            spec.miter = f()
            spec.dashOffset = f()
            val n = i32()
            spec.dash = if (n == 0) NO_FLOATS else FloatArray(n) { f() }
            return spec
        }

        fun path(rule: Int): Path {
            val path = scratchPath
            path.rewind()
            path.fillType = if (rule == 1) Path.FillType.EVEN_ODD else Path.FillType.WINDING
            val n = i32()
            for (i in 0 until n) {
                when (u8()) {
                    0 -> path.moveTo(f(), f())
                    1 -> path.lineTo(f(), f())
                    2 -> path.cubicTo(f(), f(), f(), f(), f(), f())
                    4 -> path.quadTo(f(), f(), f(), f())
                    else -> path.close()
                }
            }
            return path
        }
    }

    fun buildPaint(
        paint: Paint,
        spec: PaintSpec,
        stroke: StrokeSpec?,
        conicMatrix: Matrix,
        resolveBitmap: (Int, Long) -> Bitmap,
    ): Paint {
        paint.reset()
        paint.isAntiAlias = true
        when (spec.style) {
            STYLE_COLOR -> paint.color = spec.color
            else -> paint.shader = buildShader(spec, conicMatrix, resolveBitmap)
        }
        paint.alpha = ((if (spec.style == STYLE_COLOR) (spec.color ushr 24) and 0xff else 255) * spec.alpha)
            .toInt()
            .coerceIn(0, 255)
        applyShadow(paint, spec)
        if (stroke != null) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = stroke.width
            paint.strokeCap = when (stroke.cap) {
                1 -> Paint.Cap.ROUND
                2 -> Paint.Cap.SQUARE
                else -> Paint.Cap.BUTT
            }
            paint.strokeJoin = when (stroke.join) {
                0 -> Paint.Join.ROUND
                1 -> Paint.Join.BEVEL
                else -> Paint.Join.MITER
            }
            paint.strokeMiter = stroke.miter
            if (stroke.dash.isNotEmpty() && stroke.dash.any { it > 0f }) {
                paint.pathEffect = DashPathEffect(stroke.dash, stroke.dashOffset)
            }
        } else {
            paint.style = Paint.Style.FILL
        }
        return paint
    }

    fun applyShadow(paint: Paint, spec: PaintSpec) {
        if (spec.shadowColor ushr 24 == 0) return
        if (spec.shadowBlur <= 0f && spec.shadowDx == 0f && spec.shadowDy == 0f) return
        val radius = (spec.shadowBlur / 2f) / BLUR_SIGMA_PER_RADIUS
        paint.setShadowLayer(radius.coerceAtLeast(0.01f), spec.shadowDx, spec.shadowDy, spec.shadowColor)
    }

    fun applyBlend(paint: Paint, composite: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            paint.blendMode = BLEND_MODES[composite]
            return
        }
        val mode = PORTER_DUFF[composite]
            ?: refuse("unsupported", "canvas: this blend mode needs android 10 or newer")
        paint.xfermode = PorterDuffXfermode(mode)
    }

    private fun buildShader(spec: PaintSpec, conicMatrix: Matrix, resolveBitmap: (Int, Long) -> Bitmap): Shader = when (spec.style) {
        STYLE_LINEAR -> {
            val (colors, stops) = expandStops(spec)
            LinearGradient(spec.coords[0], spec.coords[1], spec.coords[2], spec.coords[3], colors, stops, Shader.TileMode.CLAMP)
        }
        STYLE_RADIAL -> radialShader(spec)
        STYLE_CONIC -> {
            val (colors, stops) = expandStops(spec)
            val shader = SweepGradient(spec.coords[1], spec.coords[2], colors, stops)
            conicMatrix.setRotate(Math.toDegrees(spec.coords[0].toDouble()).toFloat(), spec.coords[1], spec.coords[2])
            shader.setLocalMatrix(conicMatrix)
            shader
        }
        else -> patternShader(spec, resolveBitmap)
    }

    private fun radialShader(spec: PaintSpec): Shader {
        val x0 = spec.coords[0]
        val y0 = spec.coords[1]
        val r0 = spec.coords[2]
        val x1 = spec.coords[3]
        val y1 = spec.coords[4]
        val r1 = spec.coords[5]
        if (x0 != x1 || y0 != y1) {
            refuse("unsupported", "canvas: a radial gradient whose circles are not concentric has no equivalent here")
        }
        if (r1 <= 0f) refuse("invalid-argument", "canvas: a radial gradient needs an outer radius")
        val (colors, stops) = expandStops(spec)
        val mapped = FloatArray(stops.size) { (r0 + stops[it] * (r1 - r0)) / r1 }
        return RadialGradient(x1, y1, r1, colors, mapped, Shader.TileMode.CLAMP)
    }

    private fun patternShader(spec: PaintSpec, resolveBitmap: (Int, Long) -> Bitmap): Shader {
        val bitmap = resolveBitmap(spec.patternSource, spec.patternId)
        val decal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Shader.TileMode.DECAL
        } else if (spec.repeat == 0) {
            Shader.TileMode.CLAMP
        } else {
            refuse("unsupported", "canvas: a pattern that does not repeat in both directions needs android 12 or newer")
        }
        val tileX = if (spec.repeat == 0 || spec.repeat == 1) Shader.TileMode.REPEAT else decal
        val tileY = if (spec.repeat == 0 || spec.repeat == 2) Shader.TileMode.REPEAT else decal
        val shader = BitmapShader(bitmap, tileX, tileY)
        shader.setLocalMatrix(spec.patternMatrix)
        return shader
    }

    private fun expandStops(spec: PaintSpec): Pair<IntArray, FloatArray> = when (spec.stopCount) {
        0 -> Pair(EMPTY_STOP_COLORS, UNIT_STOPS)
        1 -> Pair(intArrayOf(spec.stopColors[0], spec.stopColors[0]), UNIT_STOPS)
        else -> Pair(spec.stopColors, spec.stopOffsets)
    }

    fun createStyledTypeface(base: Typeface, weight: Int, italic: Boolean): Typeface {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return Typeface.create(base, weight.coerceIn(1, 1000), italic)
        }
        val style = when {
            weight >= 600 && italic -> Typeface.BOLD_ITALIC
            weight >= 600 -> Typeface.BOLD
            italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        return Typeface.create(base, style)
    }

    fun baselineOffset(paint: Paint, metrics: Paint.FontMetrics, baseline: Int): Float {
        paint.getFontMetrics(metrics)
        return when (baseline) {
            0 -> -metrics.top
            1 -> -metrics.ascent * 0.8f
            2 -> -(metrics.ascent + metrics.descent) / 2f
            4, 5 -> -metrics.bottom
            else -> 0f
        }
    }

    private val BLEND_MODES: Array<BlendMode> by lazy {
        arrayOf(
            BlendMode.SRC_OVER, BlendMode.SRC_IN, BlendMode.SRC_OUT, BlendMode.SRC_ATOP,
            BlendMode.DST_OVER, BlendMode.DST_IN, BlendMode.DST_OUT, BlendMode.DST_ATOP,
            BlendMode.PLUS, BlendMode.SRC, BlendMode.XOR,
            BlendMode.MULTIPLY, BlendMode.SCREEN, BlendMode.OVERLAY, BlendMode.DARKEN, BlendMode.LIGHTEN,
            BlendMode.COLOR_DODGE, BlendMode.COLOR_BURN, BlendMode.HARD_LIGHT, BlendMode.SOFT_LIGHT,
            BlendMode.DIFFERENCE, BlendMode.EXCLUSION,
            BlendMode.HUE, BlendMode.SATURATION, BlendMode.COLOR, BlendMode.LUMINOSITY,
        )
    }

    private val PORTER_DUFF: Array<PorterDuff.Mode?> = arrayOf(
        PorterDuff.Mode.SRC_OVER, PorterDuff.Mode.SRC_IN, PorterDuff.Mode.SRC_OUT, PorterDuff.Mode.SRC_ATOP,
        PorterDuff.Mode.DST_OVER, PorterDuff.Mode.DST_IN, PorterDuff.Mode.DST_OUT, PorterDuff.Mode.DST_ATOP,
        PorterDuff.Mode.ADD, PorterDuff.Mode.SRC, PorterDuff.Mode.XOR,
    )
}
