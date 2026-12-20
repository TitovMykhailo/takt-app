package app.takt.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.math.PI
import kotlin.math.cos

/**
 * The meeting player on Windows and Linux: WAV (PCM or µ-law, as Takt records there) through Java Sound.
 * Faster speech keeps its voice: 1.5× and 2× are made by overlap-add with a search for the best join (WSOLA).
 * Files Java cannot read (m4a, mp3) return null, and the meeting opens them in the system player instead.
 */
class JvmPlayer : app.takt.domain.contracts.SoundPlayer {
    private var samples = ShortArray(0)
    private var rate = 16_000
    @Volatile private var thread: Thread? = null
    @Volatile private var stopFlag = false
    @Volatile private var at = 0.0
    @Volatile private var on = false

    override suspend fun load(bytes: ByteArray, name: String): Double? = withContext(Dispatchers.IO) {
        close()
        runCatching {
            AudioSystem.getAudioInputStream(ByteArrayInputStream(bytes)).use { src ->
                val f = src.format
                val pcm = AudioFormat(f.sampleRate, 16, f.channels, true, false)
                AudioSystem.getAudioInputStream(pcm, src).use { s ->
                    val raw = ByteArrayOutputStream().also { s.copyTo(it) }.toByteArray()
                    val ch = f.channels.coerceAtLeast(1)
                    val frames = raw.size / (2 * ch)
                    val mono = ShortArray(frames)
                    for (i in 0 until frames) {
                        var sum = 0
                        for (c in 0 until ch) {
                            val o = (i * ch + c) * 2
                            sum += ((raw[o + 1].toInt() shl 8) or (raw[o].toInt() and 0xFF)).toShort().toInt()
                        }
                        mono[i] = (sum / ch).toShort()
                    }
                    samples = mono
                    rate = f.sampleRate.toInt()
                    at = 0.0
                    frames.toDouble() / rate
                }
            }
        }.getOrNull()
    }

    override fun play(fromSecond: Double, rate: Float) {
        halt()
        if (samples.isEmpty()) return
        val start = (fromSecond * this.rate).toInt().coerceIn(0, samples.size - 1)
        at = start.toDouble() / this.rate
        on = true
        stopFlag = false
        val speed = rate.coerceIn(0.5f, 3f)
        thread = Thread({ runCatching { loop(start, speed) }; on = false }, "takt-player").apply { isDaemon = true; start() }
    }

    override fun pause() { halt(); on = false }
    override fun position(): Double = at
    override fun isPlaying(): Boolean = on

    override fun close() {
        halt()
        on = false
        samples = ShortArray(0)
    }

    private fun halt() {
        stopFlag = true
        thread?.let { it.interrupt(); it.join(500) }
        thread = null
    }

    private fun loop(start: Int, speed: Float) {
        val format = AudioFormat(rate.toFloat(), 16, 1, true, false)
        val line = AudioSystem.getSourceDataLine(format)
        line.open(format, rate / 5 * 2)
        line.start()
        try {
            val stretch = Stretch(samples, rate, speed, start)
            val out = ByteArray(stretch.hop * 2)
            while (!stopFlag) {
                val n = stretch.next(out) ?: break
                line.write(out, 0, n)
                // What is heard lags what is written by the line's buffer.
                val queued = (line.bufferSize - line.available()) / 2
                at = ((stretch.position - queued * speed) / rate).coerceAtLeast(0.0)
            }
            if (!stopFlag) line.drain()
        } finally {
            line.stop(); line.flush(); line.close()
        }
        if (!stopFlag) { at = samples.size.toDouble() / rate }
    }

    /** Overlap-add with a search for the best join: speech speed changes, its pitch does not. */
    private class Stretch(private val x: ShortArray, rate: Int, private val speed: Float, start: Int) {
        private val win = (rate * 0.04).toInt() and 1.inv()
        val hop = win / 2
        private val tolerance = hop / 2
        private val window = FloatArray(win) { (0.5 - 0.5 * cos(2 * PI * it / win)).toFloat() }
        private val acc = FloatArray(win)
        private var nominal = start.toDouble()
        private var natural = start
        var position = start.toDouble()
            private set

        /** The next [hop] samples, little-endian, or null at the end. */
        fun next(out: ByteArray): Int? {
            if (speed == 1f) {
                val from = position.toInt()
                if (from >= x.size) return null
                val n = minOf(hop, x.size - from)
                for (i in 0 until n) { val v = x[from + i].toInt(); out[2 * i] = v.toByte(); out[2 * i + 1] = (v shr 8).toByte() }
                position += n
                return n * 2
            }
            val target = nominal.toInt()
            if (target + win + tolerance >= x.size) return null
            var best = target
            if (target != natural) {
                var bestScore = Double.NEGATIVE_INFINITY
                val lo = (target - tolerance).coerceAtLeast(0)
                val hi = target + tolerance
                var d = lo
                while (d <= hi) {
                    var score = 0.0
                    var i = 0
                    while (i < hop) { score += x[d + i].toDouble() * x[natural + i]; i += 2 }
                    if (score > bestScore) { bestScore = score; best = d }
                    d += 2
                }
            }
            for (i in 0 until win) acc[i] += x[best + i] * window[i]
            for (i in 0 until hop) {
                val v = acc[i].toInt().coerceIn(-32768, 32767)
                out[2 * i] = v.toByte(); out[2 * i + 1] = (v shr 8).toByte()
            }
            System.arraycopy(acc, hop, acc, 0, win - hop)
            java.util.Arrays.fill(acc, win - hop, win, 0f)
            natural = best + hop
            nominal += hop * speed
            position = nominal
            return hop * 2
        }
    }
}
