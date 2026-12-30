package desu.inugram.helpers.media

import android.graphics.Bitmap
import android.opengl.GLES20.*
import android.os.SystemClock
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import desu.inugram.InuConfig
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Owned by one round recorder. Only the GL thread touches textures. */
class RoundPortrait private constructor(private val blur: Boolean, private val light: Boolean) {
    companion object {
        private const val SIZE = 128

        @JvmStatic fun create(): RoundPortrait? {
            val blur = InuConfig.ROUND_PORTRAIT_BLUR.value
            val light = InuConfig.ROUND_STUDIO_LIGHT.value
            if (!blur && !light) return null
            return try {
                RoundPortrait(blur, light)
            } catch (_: RuntimeException) {
                null
            }
        }
    }

    private val client = Segmentation.getClient(SelfieSegmenterOptions.Builder()
        .setDetectorMode(SelfieSegmenterOptions.STREAM_MODE).build())
    private val textures = IntArray(2)
    private val frame = IntArray(1)
    private val pixels = ByteBuffer.allocateDirect(SIZE * SIZE * 4).order(ByteOrder.nativeOrder())
    private val rows = IntArray(SIZE * SIZE)
    private var sampleTime = -1000L
    private var applied = -1000L
    private var generation = 0
    private var disabled = false
    @Volatile private var closed = false
    @Volatile private var busy = false
    @Volatile private var pending: Mask? = null
    private class Mask(val version: Int, val time: Long, val bytes: ByteBuffer)

    fun reset() {
        generation++
        applied = -1000L
        pending = null
    }

    private fun allocate() {
        glGenTextures(2, textures, 0)
        glActiveTexture(GL_TEXTURE3)
        for (index in textures.indices) {
            glBindTexture(GL_TEXTURE_2D, textures[index])
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
            val format = if (index == 0) GL_RGBA else GL_LUMINANCE
            glTexImage2D(GL_TEXTURE_2D, 0, format, SIZE, SIZE, 0, format, GL_UNSIGNED_BYTE, null)
        }
        if (textures.any { it == 0 }) {
            disabled = true
            return
        }
        glGenFramebuffers(1, frame, 0)
        if (frame[0] == 0) {
            disabled = true
            return
        }
        glBindFramebuffer(GL_FRAMEBUFFER, frame[0])
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, textures[0], 0)
        disabled = glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
    }

    fun sample(draw: Runnable) {
        val now = SystemClock.elapsedRealtime()
        if (disabled || busy || now - sampleTime < 100) return
        sampleTime = now
        try {
            if (frame[0] == 0) allocate()
            if (disabled) return
            glBindFramebuffer(GL_FRAMEBUFFER, frame[0])
            glViewport(0, 0, SIZE, SIZE)
            draw.run()
            pixels.clear()
            glReadPixels(0, 0, SIZE, SIZE, GL_RGBA, GL_UNSIGNED_BYTE, pixels)
            // Read back bottom-up RGBA, convert to upright ARGB for the detector.
            val input = pixels.asIntBuffer()
            for (y in 0 until SIZE) for (x in 0 until SIZE) {
                val rgba = input.get(y * SIZE + x)
                rows[(SIZE - 1 - y) * SIZE + x] = (rgba and 0xff00ff00.toInt()) or
                    ((rgba and 255) shl 16) or ((rgba ushr 16) and 255)
            }
            val bitmap = Bitmap.createBitmap(rows, SIZE, SIZE, Bitmap.Config.ARGB_8888)
            val version = generation
            busy = true
            client.process(InputImage.fromBitmap(bitmap, 0)).addOnCompleteListener { task ->
                try {
                    if (!closed && task.isSuccessful) {
                        val result = task.result
                        if (result.width == SIZE && result.height == SIZE && result.buffer.remaining() >= SIZE * SIZE * 4) {
                            val mask = result.buffer.order(ByteOrder.nativeOrder()).asFloatBuffer()
                            val bytes = ByteBuffer.allocateDirect(SIZE * SIZE)
                            for (i in 0 until SIZE * SIZE) bytes.put((mask[i].coerceIn(0f, 1f) * 255).toInt().toByte())
                            bytes.rewind()
                            pending = Mask(version, now, bytes)
                        }
                    }
                } finally {
                    bitmap.recycle()
                    busy = false
                }
            }
        } catch (_: RuntimeException) {
            disabled = true
            reset()
        } finally {
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            glActiveTexture(GL_TEXTURE0)
        }
    }

    fun ready(): Boolean {
        if (disabled) return false
        val mask = pending
        if (mask != null) {
            pending = null
            if (mask.version == generation) {
                glActiveTexture(GL_TEXTURE3)
                glBindTexture(GL_TEXTURE_2D, textures[1])
                glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, SIZE, SIZE, GL_LUMINANCE, GL_UNSIGNED_BYTE, mask.bytes)
                applied = mask.time
            }
        }
        return SystemClock.elapsedRealtime() - applied < 500
    }

    fun bind(program: Int, flip: Boolean) {
        glActiveTexture(GL_TEXTURE3)
        glBindTexture(GL_TEXTURE_2D, textures[1])
        glUniform1f(glGetUniformLocation(program, "maskFlip"), if (flip) 1f else 0f)
        glUniform1i(glGetUniformLocation(program, "personMask"), 3)
    }

    fun release() {
        reset()
        closed = true
        client.close()
        glDeleteTextures(2, textures, 0)
        glDeleteFramebuffers(1, frame, 0)
    }

    fun shader(source: String): String {
        val body = StringBuilder("""
            uniform sampler2D personMask;
            uniform float maskFlip;
            vec3 portrait(vec2 uv, vec2 screen) {
                screen.x = mix(screen.x, 1.0 - screen.x, maskFlip);
                float person = smoothstep(0.18, 0.86, texture2D(personMask, vec2(screen.x, 1.0 - screen.y)).r);
                vec3 color = texture2D(sTexture, uv).rgb;
        """)
        if (blur) body.append("""
                vec3 sum = color * 4.0;
                for (int i = -1; i <= 1; i++) {
                    for (int j = -1; j <= 1; j++) {
                        vec2 d = vec2(float(i), float(j)) * 0.007;
                        sum += texture2D(sTexture, uv + d).rgb * 2.0;
                        sum += texture2D(sTexture, uv + d * 2.0).rgb;
                    }
                }
                color = mix(sum / 31.0, color, person);
        """)
        if (light) body.append("""
                float key = 1.0 - smoothstep(0.0, 0.9, distance(screen, vec2(0.35, 0.7)));
                color += color * (1.0 - color) * person * (0.36 + 0.55 * key);
        """)
        body.append("return color; }\n")
        return source.replace("texture2D(sTexture, vTextureCoord).rgb", "portrait(vTextureCoord, vScreenTextureCoord)")
            .replace("gl_FragColor = texture2D(sTexture, vTextureCoord);", "gl_FragColor = vec4(portrait(vTextureCoord, vScreenTextureCoord), 1.0);")
            .replace("void main()", body.toString() + "void main()")
    }
}
