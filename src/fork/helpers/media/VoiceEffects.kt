package desu.inugram.helpers.media

import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import kotlin.math.PI
import kotlin.math.sin

// entiny: streaming voice effects run on the 48 khz mono samples before opus: echo and cave are delay networks, the voice changers are a two-tap delay-line pitch shifter that keeps the length
class VoiceEffects private constructor(private val kind: Int) {
    companion object {
        const val NONE = 0
        const val ECHO = 1
        const val CAVE = 2
        const val HELIUM = 3
        const val MONSTER = 4
        const val MAN = 5
        const val WOMAN = 6
        const val ROBOT = 7
        const val NOISE = 8
        const val DEEP = 9

        private const val RATE = 48_000

        val NAMES = intArrayOf(
            R.string.InuVoiceFxNone, R.string.InuVoiceFxEcho, R.string.InuVoiceFxCave, R.string.InuVoiceFxHelium, R.string.InuVoiceFxMonster,
            R.string.InuVoiceFxMan, R.string.InuVoiceFxWoman, R.string.InuVoiceFxRobot, R.string.InuVoiceFxNoise, R.string.InuVoiceFxDeep,
        )

        fun name(kind: Int): String = LocaleController.getString(NAMES.getOrElse(kind) { NAMES[0] })

        fun create(kind: Int): VoiceEffects? = if (kind <= NONE || kind >= NAMES.size) null else VoiceEffects(kind)
    }

    private val ratio = when (kind) {
        HELIUM -> 1.65f
        MONSTER -> 0.62f
        MAN -> 0.84f
        WOMAN -> 1.28f
        DEEP -> 0.5f
        else -> 1f
    }

    private val window = 2048
    private val ring = FloatArray(window * 2)
    private var writePos = 0
    private var readPos = 0f

    private val echo = if (kind == ECHO) FloatArray(RATE * 280 / 1000) else null
    private var echoPos = 0

    private val combs = if (kind == CAVE) intArrayOf(1557, 1617, 1491, 1422).map { FloatArray(it * 2) } else emptyList()
    private val combPos = IntArray(4)
    private val allpasses = if (kind == CAVE) intArrayOf(556, 441).map { FloatArray(it * 2) } else emptyList()
    private val allPos = IntArray(2)

    private var phase = 0.0
    private val random = java.util.Random(7)

    fun process(input: Float): Float {
        val x = input / 32768f
        val y = when (kind) {
            ECHO -> {
                val buf = echo!!
                val delayed = buf[echoPos]
                buf[echoPos] = x + delayed * 0.45f
                echoPos = (echoPos + 1) % buf.size
                x * 0.75f + delayed * 0.55f
            }
            CAVE -> {
                var sum = 0f
                for (i in combs.indices) {
                    val buf = combs[i]
                    val d = buf[combPos[i]]
                    buf[combPos[i]] = x + d * 0.84f
                    combPos[i] = (combPos[i] + 1) % buf.size
                    sum += d
                }
                var s = sum * 0.25f
                for (i in allpasses.indices) {
                    val buf = allpasses[i]
                    val d = buf[allPos[i]]
                    val v = s + d * 0.5f
                    buf[allPos[i]] = v
                    allPos[i] = (allPos[i] + 1) % buf.size
                    s = d - v * 0.5f
                }
                x * 0.6f + s * 0.7f
            }
            ROBOT -> {
                phase += 2 * PI * 55.0 / RATE
                if (phase > 2 * PI) phase -= 2 * PI
                (x * sin(phase).toFloat()) * 1.6f
            }
            NOISE -> x + (random.nextFloat() * 2f - 1f) * 0.06f
            else -> shift(x)
        }
        return (y * 32768f).coerceIn(-32768f, 32767f)
    }

    // entiny: two read taps half a window apart slide through a ring at the pitch ratio, faded by a triangle so the jump at the wrap is never heard
    private fun shift(x: Float): Float {
        val size = ring.size
        ring[writePos] = x
        writePos = (writePos + 1) % size
        readPos += ratio
        if (readPos >= size) readPos -= size
        var distance = writePos - readPos
        if (distance < 0) distance += size
        val d1 = distance % window
        val d2 = (d1 + window / 2) % window
        val a = sample(writePos - d1 - 1)
        val b = sample(writePos - d2 - 1)
        val g1 = 1f - kotlin.math.abs(d1 - window / 2f) / (window / 2f)
        val g2 = 1f - kotlin.math.abs(d2 - window / 2f) / (window / 2f)
        return a * g1 + b * g2
    }

    private fun sample(pos: Float): Float {
        val size = ring.size
        var p = pos % size
        if (p < 0) p += size
        val i = p.toInt()
        val f = p - i
        val n = (i + 1) % size
        return ring[i] * (1 - f) + ring[n] * f
    }
}
