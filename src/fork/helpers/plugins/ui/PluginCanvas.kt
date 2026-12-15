package desu.inugram.helpers.plugins.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import desu.inugram.core.plugins.PluginRefusal
import desu.inugram.core.plugins.PluginWire
import desu.inugram.core.plugins.PluginWire.refuse
import desu.inugram.helpers.font.FontId
import desu.inugram.helpers.font.FontLibrary
import desu.inugram.helpers.plugins.CanvasListener
import desu.inugram.helpers.plugins.EngineDispatch
import desu.inugram.helpers.plugins.PluginSession
import desu.inugram.helpers.plugins.QuickJs
import desu.inugram.helpers.plugins.SessionResource
import desu.inugram.helpers.plugins.io.PluginBlobs
import desu.inugram.helpers.plugins.ui.PluginCanvasCodec.Reader
import java.io.File
import java.util.ArrayDeque
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import org.json.JSONArray
import org.json.JSONObject

object PluginCanvas : SessionResource {
    const val OP_CREATE = 0
    const val OP_DESTROY = 1
    const val OP_REPLAY = 2
    const val OP_MEASURE = 3
    const val OP_AVERAGE = 4
    const val OP_ENCODE = 5
    const val OP_DECODE = 6
    const val OP_RELEASE_IMAGE = 7
    const val OP_LOAD_FONT = 8
    const val OP_CAPABILITIES = 9
    const val OP_DECODE_ANIMATION = 10
    const val OP_ANIMATION_FRAME = 11
    const val OP_RELEASE_ANIMATION = 12
    const val OP_ENCODER_CREATE = 13
    const val OP_ENCODER_FRAME = 14
    const val OP_ENCODER_FINISH = 15
    const val OP_ENCODER_DESTROY = 16
    const val OP_ANIMATION_NEXT = 17
    const val OP_LIST_FONTS = 18

    private const val CMD_SAVE = 0
    private const val CMD_RESTORE = 1
    private const val CMD_RESET = 2
    private const val CMD_CLIP = 3
    private const val CMD_FILL = 4
    private const val CMD_STROKE = 5
    private const val CMD_CLEAR = 6
    private const val CMD_TEXT = 7
    private const val CMD_IMAGE = 8

    internal const val MAX_DECODED_PIXELS = 16_000_000L
    internal const val MAX_FRAME_SIDE = 2048

    private const val ENCODED_DIR = "canvas"

    internal fun decodeBounded(path: String): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalArgumentException("this is not an image the device can decode")
        var sample = 1
        while (bounds.outWidth.toLong() * bounds.outHeight / (sample.toLong() * sample) > MAX_DECODED_PIXELS) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(path, opts)
            ?: throw IllegalArgumentException("this is not an image the device can decode")
    }

    internal fun decodeTable(strings: String): List<String> = PluginCanvasCodec.decodeTable(strings)

    private val work by lazy {
        Executors.newFixedThreadPool(2, ThreadFactory { r ->
            Thread(r, "inuPluginCanvas").apply { isDaemon = true }
        })
    }

    fun listenerFor(session: PluginSession): CanvasListener = Session(session)

    override fun detach(session: PluginSession) {
        (session.engine.listener?.canvas as? Session)?.close()
    }

    fun wipe(installId: String) {
        val root = PluginBlobs.dirFor(installId)
        if (root.isEmpty()) return
        File(root, ENCODED_DIR).deleteRecursively()
    }

    private class Session(private val session: PluginSession) : CanvasListener {
        private val onHost = EngineDispatch.createHostDispatcher()
        private val canvases = HashMap<Long, Surface>()
        private val images = HashMap<Long, Bitmap>()
        private val animations = HashMap<Long, PluginAnimationDecoder>()
        private val encoders = HashMap<Long, Pipeline>()

        private class Pipeline(val encoder: PluginVideoEncoder) {
            var inFlight = 0
            val waiting = ArrayDeque<Long>()
            var failure: String? = null
        }

        private val fonts = HashMap<String, Typeface>()
        private val typefaces = HashMap<String, Typeface>()
        private var typefaceRoster = FontLibrary.rosterGeneration
        private val scratch = Paint(Paint.ANTI_ALIAS_FLAG)
        private val scratchDrawPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val scratchLayerPaint = Paint()
        private val scratchImagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
        private val scratchSrcRect = Rect()
        private val scratchDstRect = RectF()
        private val scratchBounds = Rect()
        private val scratchMetrics = Paint.FontMetrics()
        private val scratchConicMatrix = Matrix()
        private var nextFile = 0L

        private class Surface(val bitmap: Bitmap) {
            val canvas = Canvas(bitmap)
        }

        override fun canvas(op: Int, id: Long, arg: String, bytes: ByteArray?): String = try {
            run(op, id, arg, bytes)
        } catch (e: PluginRefusal) {
            e.wire
        } catch (e: Throwable) {
            encodeFailure(e)
        }

        private fun run(op: Int, id: Long, arg: String, bytes: ByteArray?): String {
            return when (op) {
                OP_CAPABILITIES -> """J{"blend":${Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q}}"""
                OP_DESTROY -> {
                    onHost { destroy(id) }
                    ""
                }
                OP_RELEASE_IMAGE -> {
                    onHost { releaseImage(id) }
                    ""
                }
                OP_RELEASE_ANIMATION -> {
                    onHost { releaseAnimation(id) }
                    ""
                }
                OP_ENCODER_DESTROY -> {
                    onHost { releaseEncoder(id) }
                    ""
                }
                else -> {
                    val reader = Reader(bytes ?: PluginCanvasCodec.NO_BYTES, arg)
                    when (op) {
                        OP_CREATE -> create(id, reader)
                        OP_REPLAY -> replay(id, reader)
                        OP_MEASURE -> measure(reader)
                        OP_AVERAGE -> average(id, reader)
                        OP_ENCODE -> encode(id, reader)
                        OP_DECODE -> decode(id, reader)
                        OP_LOAD_FONT -> loadFont(reader)
                        OP_LIST_FONTS -> listFonts(reader)
                        OP_DECODE_ANIMATION -> decodeAnimation(id, reader)
                        OP_ANIMATION_FRAME -> animationFrame(id, reader)
                        OP_ANIMATION_NEXT -> animationNext(id, reader)
                        OP_ENCODER_CREATE -> createEncoder(id, reader)
                        OP_ENCODER_FRAME -> encoderFrame(id, reader)
                        OP_ENCODER_FINISH -> encoderFinish(id, reader)
                        else -> PluginWire.encodePluginError("invalid-argument", "canvas: unknown op $op")
                    }
                }
            }
        }

        private fun create(id: Long, reader: Reader): String {
            val width = reader.i32()
            val height = reader.i32()
            FontLibrary.loadStorage()
            canvases.remove(id)?.bitmap?.recycle()
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(0)
            canvases[id] = Surface(bitmap)
            return ""
        }

        private fun destroy(id: Long) {
            canvases.remove(id)?.bitmap?.recycle()
        }

        private fun getSurface(id: Long): Surface =
            canvases[id] ?: refuse("handle-expired", "canvas: that canvas is gone")

        private fun getImage(id: Long): Bitmap =
            images[id] ?: refuse("handle-expired", "canvas: that image was disposed")

        private fun getAnimation(id: Long): PluginAnimationDecoder =
            animations[id] ?: refuse("handle-expired", "canvas: that animation is gone")

        private fun getPipeline(id: Long): Pipeline {
            val pipeline = encoders[id] ?: refuse("handle-expired", "canvas: that encoder is gone")
            pipeline.failure?.let { throw PluginRefusal(it) }
            return pipeline
        }

        private fun releaseImage(id: Long) {
            images.remove(id)?.recycle()
        }

        private fun replay(id: Long, reader: Reader): String {
            val surface = getSurface(id)
            while (reader.has()) {
                when (val command = reader.u8()) {
                    CMD_SAVE -> surface.canvas.save()
                    CMD_RESTORE -> if (surface.canvas.saveCount > 1) surface.canvas.restore()
                    CMD_RESET -> {
                        surface.canvas.restoreToCount(1)
                        surface.bitmap.eraseColor(0)
                    }
                    CMD_CLIP -> clip(surface.canvas, reader)
                    CMD_FILL -> fillOrStroke(surface.canvas, reader, stroked = false)
                    CMD_STROKE -> fillOrStroke(surface.canvas, reader, stroked = true)
                    CMD_CLEAR -> clear(surface.canvas, reader)
                    CMD_TEXT -> text(surface.canvas, reader)
                    CMD_IMAGE -> image(surface.canvas, reader)
                    else -> refuse("internal", "canvas: unknown command $command")
                }
            }
            return ""
        }

        private fun clip(canvas: Canvas, reader: Reader) {
            val matrix = reader.matrix()
            val rule = reader.u8()
            val path = reader.path(rule)
            canvas.concat(matrix)
            canvas.clipPath(path)
            canvas.setMatrix(null)
        }

        private fun fillOrStroke(canvas: Canvas, reader: Reader, stroked: Boolean) {
            val matrix = reader.matrix()
            val paint = reader.paint()
            val stroke = if (stroked) reader.stroke() else null
            val rule = if (stroked) 0 else reader.u8()
            val path = reader.path(rule)
            val brush = buildPaint(paint, stroke)
            drawComposited(canvas, matrix, paint.composite) { it.drawPath(path, brush) }
        }

        private fun clear(canvas: Canvas, reader: Reader) {
            val matrix = reader.matrix()
            val path = reader.path(0)
            canvas.save()
            canvas.concat(matrix)
            canvas.drawPath(path, clearPaint)
            canvas.restore()
        }

        private fun text(canvas: Canvas, reader: Reader) {
            val matrix = reader.matrix()
            val stroked = reader.u8() == 1
            val paint = reader.paint()
            val stroke = if (stroked) reader.stroke() else null
            val font = reader.text()
            val align = reader.u8()
            val baseline = reader.u8()
            val x = reader.f()
            val y = reader.f()
            val maxWidth = reader.f()
            val body = reader.text()

            val brush = buildPaint(paint, stroke)
            applyFont(brush, font)
            brush.textAlign = when (align) {
                2, 0 -> Paint.Align.LEFT
                3, 1 -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            val dy = PluginCanvasCodec.baselineOffset(brush, scratchMetrics, baseline)
            val width = brush.measureText(body)
            drawComposited(canvas, matrix, paint.composite) {
                if (maxWidth > 0f && width > maxWidth) {
                    it.save()
                    it.scale(maxWidth / width, 1f, x, y)
                    it.drawText(body, x, y + dy, brush)
                    it.restore()
                } else {
                    it.drawText(body, x, y + dy, brush)
                }
            }
        }

        private fun image(canvas: Canvas, reader: Reader) {
            val matrix = reader.matrix()
            val paint = reader.paint()
            val kind = reader.u8()
            val id = reader.i64()
            val srcLeft = reader.f()
            val srcTop = reader.f()
            val srcRight = srcLeft + reader.f()
            val srcBottom = srcTop + reader.f()
            val dstLeft = reader.f()
            val dstTop = reader.f()
            scratchDstRect.set(dstLeft, dstTop, dstLeft + reader.f(), dstTop + reader.f())

            val bitmap = when (kind) {
                PluginCanvasCodec.SOURCE_IMAGE -> getImage(id)
                PluginCanvasCodec.SOURCE_CANVAS -> getSurface(id).bitmap
                else -> refuse("internal", "canvas: unknown image source")
            }
            // entiny: drawing a canvas onto itself would read and write the same pixels
            val source = if (bitmap === getCanvasBitmap(canvas)) bitmap.copy(bitmap.config ?: Bitmap.Config.ARGB_8888, false) else bitmap
            scratchImagePaint.reset()
            scratchImagePaint.isFilterBitmap = true
            scratchImagePaint.alpha = (paint.alpha * 255f).toInt().coerceIn(0, 255)
            PluginCanvasCodec.applyShadow(scratchImagePaint, paint)
            scratchSrcRect.set(
                srcLeft.toInt().coerceIn(0, source.width),
                srcTop.toInt().coerceIn(0, source.height),
                srcRight.toInt().coerceIn(0, source.width),
                srcBottom.toInt().coerceIn(0, source.height),
            )
            drawComposited(canvas, matrix, paint.composite) { it.drawBitmap(source, scratchSrcRect, scratchDstRect, scratchImagePaint) }
            if (source !== bitmap) source.recycle()
        }

        private fun getCanvasBitmap(canvas: Canvas): Bitmap? =
            canvases.values.firstOrNull { it.canvas === canvas }?.bitmap

        private fun drawComposited(canvas: Canvas, matrix: Matrix, composite: Int, draw: (Canvas) -> Unit) {
            canvas.save()
            if (composite != 0) {
                scratchLayerPaint.reset()
                PluginCanvasCodec.applyBlend(scratchLayerPaint, composite)
                canvas.saveLayer(null, scratchLayerPaint)
                canvas.concat(matrix)
                draw(canvas)
                canvas.restore()
            } else {
                canvas.concat(matrix)
                draw(canvas)
            }
            canvas.restore()
        }

        private fun buildPaint(spec: PluginCanvasCodec.PaintSpec, stroke: PluginCanvasCodec.StrokeSpec?): Paint =
            PluginCanvasCodec.buildPaint(scratchDrawPaint, spec, stroke, scratchConicMatrix) { source, id ->
                if (source == PluginCanvasCodec.SOURCE_IMAGE) getImage(id) else getSurface(id).bitmap
            }

        private fun applyFont(paint: Paint, wire: String) {
            val sizeEnd = wire.indexOf(PluginCanvasCodec.FIELD)
            if (sizeEnd < 0) {
                paint.textSize = 10f
                paint.isFakeBoldText = false
                paint.typeface = Typeface.DEFAULT
                return
            }
            paint.textSize = wire.substring(0, sizeEnd).toFloatOrNull() ?: 10f
            paint.isFakeBoldText = false
            if (!FontLibrary.isRosterCurrent(typefaceRoster)) {
                typefaces.clear()
                typefaceRoster = FontLibrary.rosterGeneration
            }
            paint.typeface = typefaces.getOrPut(wire.substring(sizeEnd + 1)) {
                val fields = wire.split(PluginCanvasCodec.FIELD)
                val weight = fields.getOrNull(1)?.toIntOrNull() ?: 400
                val italic = fields.getOrNull(2) == "1"
                val families = fields.getOrNull(4)?.split(PluginCanvasCodec.ITEM).orEmpty().filter { it.isNotEmpty() }
                typefaceFor(families, weight, italic)
            }
        }

        private fun typefaceFor(families: List<String>, weight: Int, italic: Boolean): Typeface {
            for (family in families) {
                fonts.entries.firstOrNull { it.key.equals(family, ignoreCase = true) }?.value?.let {
                    return PluginCanvasCodec.createStyledTypeface(it, weight, italic)
                }
                FontLibrary.getTypefaceByName(family, weight, italic)?.let { return it }
                Typeface.create(family, Typeface.NORMAL).takeIf { it != Typeface.DEFAULT }?.let {
                    return PluginCanvasCodec.createStyledTypeface(it, weight, italic)
                }
            }
            return PluginCanvasCodec.createStyledTypeface(Typeface.DEFAULT, weight, italic)
        }

        private fun measure(reader: Reader): String {
            val font = reader.text()
            val align = reader.u8()
            val text = reader.text()
            val paint = scratch
            applyFont(paint, font)
            val width = paint.measureText(text)
            val bounds = scratchBounds
            paint.getTextBounds(text, 0, text.length, bounds)
            val anchor = when (align) {
                3, 1 -> width
                4 -> width / 2f
                else -> 0f
            }
            val metrics = scratchMetrics
            paint.getFontMetrics(metrics)
            return "J" + JSONObject()
                .put("width", width.toDouble())
                .put("actualBoundingBoxLeft", (anchor - bounds.left).toDouble())
                .put("actualBoundingBoxRight", (bounds.right - anchor).toDouble())
                .put("actualBoundingBoxAscent", (-bounds.top).toDouble())
                .put("actualBoundingBoxDescent", bounds.bottom.toDouble())
                .put("fontBoundingBoxAscent", (-metrics.ascent).toDouble())
                .put("fontBoundingBoxDescent", metrics.descent.toDouble())
                .toString()
        }

        private fun average(id: Long, reader: Reader): String {
            val surface = getSurface(id)
            var left = reader.f()
            var top = reader.f()
            var right = left + reader.f()
            var bottom = top + reader.f()
            if (right < left) { val t = left; left = right; right = t }
            if (bottom < top) { val t = top; top = bottom; bottom = t }
            val x = left.toInt().coerceIn(0, surface.bitmap.width)
            val y = top.toInt().coerceIn(0, surface.bitmap.height)
            val w = right.toInt().coerceIn(0, surface.bitmap.width) - x
            val h = bottom.toInt().coerceIn(0, surface.bitmap.height) - y
            if (w <= 0 || h <= 0) {
                refuse("invalid-argument", "canvas: that region is empty once clipped to the canvas")
            }
            val pixels = IntArray(w * h)
            surface.bitmap.getPixels(pixels, 0, w, x, y, w, h)
            var alpha = 0L
            var red = 0L
            var green = 0L
            var blue = 0L
            for (pixel in pixels) {
                val a = (pixel ushr 24) and 0xff
                alpha += a
                red += ((pixel ushr 16) and 0xff).toLong() * a
                green += ((pixel ushr 8) and 0xff).toLong() * a
                blue += (pixel and 0xff).toLong() * a
            }
            val json = JSONObject()
            if (alpha == 0L) {
                json.put("r", 0).put("g", 0).put("b", 0).put("a", 0)
            } else {
                json.put("r", (red / alpha).toInt())
                    .put("g", (green / alpha).toInt())
                    .put("b", (blue / alpha).toInt())
                    .put("a", (alpha / pixels.size).toInt())
            }
            return "J$json"
        }

        private fun encode(id: Long, reader: Reader): String {
            val surface = getSurface(id)
            val requestId = reader.i64()
            val mime = reader.text()
            val quality = reader.f()
            val dir = encodedDir()
            val format = when (mime) {
                "image/jpeg" -> Bitmap.CompressFormat.JPEG
                "image/webp" -> webpFormat()
                else -> Bitmap.CompressFormat.PNG
            }
            val snapshot = surface.bitmap.copy(surface.bitmap.config ?: Bitmap.Config.ARGB_8888, false)
            val file = File(dir, "out-${++nextFile}.bin")
            submit(requestId) {
                try {
                    file.outputStream().use { out ->
                        if (!snapshot.compress(format, (quality * 100f).toInt().coerceIn(0, 100), out)) {
                            throw IllegalStateException("the encoder refused this bitmap")
                        }
                    }
                    "J" + JSONObject().put("path", file.absolutePath).put("type", mime).toString()
                } finally {
                    snapshot.recycle()
                }
            }
            return ""
        }

        @Suppress("DEPRECATION")
        private fun webpFormat(): Bitmap.CompressFormat =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                Bitmap.CompressFormat.WEBP
            }

        private fun decode(id: Long, reader: Reader): String {
            val requestId = reader.i64()
            val path = reader.text()
            submitBitmap(requestId, id) { decodeBounded(path) }
            return ""
        }

        private fun loadFont(reader: Reader): String {
            val requestId = reader.i64()
            val family = reader.text()
            val path = reader.text()
            work.execute {
                val loaded = runCatching { Typeface.createFromFile(path) }
                EngineDispatch.onEngine(session) {
                    val wire = loaded.fold(
                        onSuccess = { fonts[family] = it; typefaces.clear(); "" },
                        onFailure = { PluginWire.encodePluginError("invalid-argument", "canvas: this is not a font file") },
                    )
                    session.engine.settle(QuickJs.SETTLE_CANVAS, requestId, wire)
                }
            }
            return ""
        }

        private fun listFonts(reader: Reader): String {
            val requestId = reader.i64()
            val own = fonts.keys.toList()
            submit(requestId) {
                val ownLower = own.mapTo(HashSet(own.size)) { it.lowercase() }
                val out = JSONArray()
                for (name in own) {
                    out.put(JSONObject().put("name", name).put("source", "plugin").put("hidden", false))
                }
                for (font in FontLibrary.getCachedRoster()) {
                    val name = FontLibrary.getFontName(font)
                    if (name.lowercase() in ownLower) continue
                    val source = when (font) {
                        is FontId.Builtin -> "builtin"
                        is FontId.System -> "device"
                        is FontId.Family -> "imported"
                    }
                    out.put(
                        JSONObject()
                            .put("name", name)
                            .put("source", source)
                            .put("hidden", FontLibrary.isHidden(font)),
                    )
                }
                "J$out"
            }
            return ""
        }

        private fun submitBitmap(requestId: Long, imageId: Long, produce: () -> Bitmap) {
            submitOwned(requestId, work, produce, discard = Bitmap::recycle) { bitmap ->
                images[imageId] = bitmap
                "J" + JSONObject().put("width", bitmap.width).put("height", bitmap.height).toString()
            }
        }

        private fun <T> submitOwned(
            requestId: Long,
            on: Executor,
            produce: () -> T,
            discard: (T) -> Unit,
            register: (T) -> String,
        ) {
            on.execute {
                val result = runCatching(produce)
                EngineDispatch.onEngine(session, onDropped = { result.getOrNull()?.let(discard) }) {
                    val wire = result.fold(
                        onSuccess = register,
                        onFailure = { PluginWire.encodePluginError("invalid-argument", "canvas: ${it.message ?: "the decode failed"}") },
                    )
                    session.engine.settle(QuickJs.SETTLE_CANVAS, requestId, wire)
                }
            }
        }

        private fun submit(requestId: Long, on: Executor = work, produce: () -> String) {
            on.execute {
                val wire = runCatching(produce).getOrElse(::encodeFailure)
                EngineDispatch.onEngine(session) { session.engine.settle(QuickJs.SETTLE_CANVAS, requestId, wire) }
            }
        }

        private fun decodeAnimation(id: Long, reader: Reader): String {
            val requestId = reader.i64()
            val width = reader.i32()
            val height = reader.i32()
            val fps = reader.i32()
            val path = reader.text()
            submitOwned(
                requestId,
                work,
                produce = { PluginAnimationDecoder.open(work, path, width, height, fps) },
                discard = PluginAnimationDecoder::close,
            ) { decoder ->
                animations[id] = decoder
                "J" + JSONObject()
                    .put("width", decoder.width)
                    .put("height", decoder.height)
                    .put("frameCount", decoder.frameCount)
                    .put("duration", decoder.duration)
                    .put("fps", decoder.fps)
                    .toString()
            }
            return ""
        }

        private fun animationFrame(id: Long, reader: Reader): String {
            val requestId = reader.i64()
            val imageId = reader.i64()
            val index = reader.i32()
            val decoder = getAnimation(id)
            submitFrame(requestId, imageId, decoder) { decoder.readFrame(index) }
            return ""
        }

        private fun animationNext(id: Long, reader: Reader): String {
            val requestId = reader.i64()
            val imageId = reader.i64()
            val decoder = getAnimation(id)
            submitFrame(requestId, imageId, decoder) { decoder.readNext() }
            return ""
        }

        private fun submitFrame(
            requestId: Long,
            imageId: Long,
            decoder: PluginAnimationDecoder,
            produce: () -> PluginAnimationDecoder.Frame?,
        ) {
            submitOwned(requestId, decoder.queue, produce, discard = { it?.bitmap?.recycle() }) { frame ->
                if (frame == null) return@submitOwned """J{"end":true}"""
                images[imageId] = frame.bitmap
                "J" + JSONObject()
                    .put("width", frame.bitmap.width)
                    .put("height", frame.bitmap.height)
                    .put("timestamp", frame.timestampMs)
                    .toString()
            }
        }

        private fun releaseAnimation(id: Long) {
            animations.remove(id)?.close()
        }

        private fun createEncoder(id: Long, reader: Reader): String {
            val requestId = reader.i64()
            val mime = reader.text()
            if (mime != "video/mp4") refuse("invalid-argument", "canvas: '$mime' is not an encoding this device writes")
            val width = reader.i32()
            val height = reader.i32()
            val fps = reader.i32()
            val bitrate = reader.i64()
            val dir = encodedDir()
            val output = File(dir, "out-${++nextFile}.mp4")
            submitOwned(
                requestId,
                work,
                produce = { PluginVideoEncoder.open(work, output, width, height, fps, bitrate) },
                discard = PluginVideoEncoder::close,
            ) { encoder ->
                encoders[id] = Pipeline(encoder)
                ""
            }
            return ""
        }

        private fun encoderFrame(id: Long, reader: Reader): String {
            val requestId = reader.i64()
            val kind = reader.u8()
            val sourceId = reader.i64()
            val duration = reader.f().toDouble()
            val pipeline = getPipeline(id)
            val source = if (kind == PluginCanvasCodec.SOURCE_CANVAS) {
                getSurface(sourceId).bitmap
            } else {
                getImage(sourceId)
            }
            val encoder = pipeline.encoder
            val pixels = encoder.snapshot(source)
            pipeline.inFlight++
            encoder.queue.execute {
                val result = runCatching { encoder.addFrame(pixels, duration) }
                EngineDispatch.onEngine(session) {
                    pipeline.inFlight--
                    result.exceptionOrNull()?.let { failed ->
                        if (pipeline.failure == null) pipeline.failure = encodeFailure(failed)
                    }
                    session.engine.settle(QuickJs.SETTLE_CANVAS, requestId, pipeline.failure ?: "")
                    pipeline.waiting.poll()?.let { answerFrame(pipeline, it) }
                }
            }
            if (pipeline.inFlight <= PluginVideoEncoder.FRAMES_IN_FLIGHT) {
                EngineDispatch.onEngine(session) { answerFrame(pipeline, requestId) }
            } else {
                pipeline.waiting.add(requestId)
            }
            return ""
        }

        private fun answerFrame(pipeline: Pipeline, requestId: Long) {
            session.engine.settle(QuickJs.SETTLE_CANVAS, requestId, "A" + (pipeline.failure ?: ""))
        }

        private fun encodeFailure(failed: Throwable): String = when (failed) {
            is OutOfMemoryError -> PluginWire.encodePluginError("quota-exceeded", "canvas: out of memory")
            else -> PluginWire.encodePluginError("internal", "canvas: ${failed.message ?: failed.toString()}")
        }

        private fun encoderFinish(id: Long, reader: Reader): String {
            val requestId = reader.i64()
            val pipeline = getPipeline(id)
            submit(requestId, pipeline.encoder.queue) {
                val file = pipeline.encoder.finish()
                "J" + JSONObject().put("path", file.absolutePath).put("type", "video/mp4").toString()
            }
            return ""
        }

        private fun releaseEncoder(id: Long) {
            encoders.remove(id)?.encoder?.close()
        }

        private fun encodedDir(): File {
            val root = PluginBlobs.dirFor(session.plugin.id)
            val dir = if (root.isEmpty()) null else File(root, ENCODED_DIR)
            if (dir == null || (!dir.isDirectory && !dir.mkdirs())) {
                refuse("internal", "canvas: there is nowhere to write the result")
            }
            return dir
        }

        fun close() {
            for (surface in canvases.values) surface.bitmap.recycle()
            canvases.clear()
            for (image in images.values) image.recycle()
            images.clear()
            for (animation in animations.values) animation.close()
            animations.clear()
            for (pipeline in encoders.values) pipeline.encoder.close()
            encoders.clear()
            fonts.clear()
            typefaces.clear()
        }
    }
}
