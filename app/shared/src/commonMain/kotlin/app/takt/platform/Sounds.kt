package app.takt.platform

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The few moments that have a sound. Nothing speaks; every sound is short, soft and warm,
 * and plays only for a result (added, done, the whole day done, removed), never for taps.
 */
enum class Sound { Added, Done, DayDone, Removed, Remind }

/** Plays a ready WAV (16-bit mono). Platforms keep it quiet and follow the silent switch. */
fun interface SoundPlayer {
    fun play(name: String, wav: ByteArray)
}

/**
 * Synthesised sounds: soft-attack bell and marimba partials, a slow exponential decay, a little room reverb,
 * no clicks, peaks around −10 dBFS. Made in code so there are no audio files and no licences.
 */
object SoundSynth {
    const val RATE = 44_100
    private val cache = HashMap<Sound, ByteArray>()

    fun wav(s: Sound): ByteArray = cache.getOrPut(s) { encode(render(s)) }

    fun render(s: Sound): FloatArray = when (s) {
        // Two rising glassy notes, a fifth apart: «it's in the calendar».
        Sound.Added -> mix(1.1, listOf(Note(587.33, 0.0, 0.42, Timbre.Bell), Note(880.0, 0.075, 0.5, Timbre.Bell, 0.8)))
        // One round wooden note with a soft low body: «done».
        Sound.Done -> mix(0.55, listOf(Note(523.25, 0.0, 0.16, Timbre.Marimba), Note(261.63, 0.0, 0.12, Timbre.Pad, 0.25)))
        // A slow major arpeggio over a warm pad: the whole day is done.
        Sound.DayDone -> mix(
            2.0,
            listOf(
                Note(523.25, 0.0, 0.6, Timbre.Bell, 0.7), Note(659.25, 0.09, 0.6, Timbre.Bell, 0.65),
                Note(783.99, 0.18, 0.7, Timbre.Bell, 0.6), Note(1046.5, 0.30, 0.9, Timbre.Bell, 0.45),
                Note(130.81, 0.0, 0.9, Timbre.Pad, 0.35), Note(261.63, 0.05, 0.8, Timbre.Pad, 0.2),
            ),
        )
        // A short low falling pair: something went away (it can be undone).
        // The notification: an open, unhurried major third — a tap on the shoulder, not an alarm.
        Sound.Remind -> mix(1.5, listOf(Note(587.33, 0.0, 0.55, Timbre.Bell, 0.8), Note(739.99, 0.16, 0.6, Timbre.Bell, 0.6), Note(293.66, 0.0, 0.5, Timbre.Pad, 0.2)))
        Sound.Removed -> mix(0.6, listOf(Note(440.0, 0.0, 0.09, Timbre.Marimba, 0.6), Note(329.63, 0.06, 0.13, Timbre.Marimba, 0.55)))
    }

    enum class Timbre { Bell, Marimba, Pad }

    /** [decay] is the time constant of the fundamental in seconds. */
    class Note(val freq: Double, val at: Double, val decay: Double, val timbre: Timbre, val gain: Double = 1.0)

    private fun mix(seconds: Double, notes: List<Note>): FloatArray {
        val n = (seconds * RATE).toInt()
        val out = FloatArray(n)
        for (note in notes) voice(out, note)
        val wet = reverb(out)
        // Gentle fade over the last 120 ms so a sound never ends with a click.
        val fade = (0.12 * RATE).toInt()
        var peak = 1e-6f
        for (i in wet.indices) {
            if (i > n - fade) wet[i] *= (n - i).toFloat() / fade
            peak = max(peak, kotlin.math.abs(wet[i]))
        }
        val g = 0.32f / peak
        for (i in wet.indices) wet[i] *= g
        return wet
    }

    private fun voice(out: FloatArray, n: Note) {
        // (ratio, amplitude, decay multiplier): higher partials fade faster, as in a real bar or bell.
        val partials = when (n.timbre) {
            Timbre.Bell -> listOf(Triple(1.0, 1.0, 1.0), Triple(2.0, 0.28, 0.55), Triple(3.01, 0.10, 0.35), Triple(4.2, 0.05, 0.22))
            Timbre.Marimba -> listOf(Triple(1.0, 1.0, 1.0), Triple(3.93, 0.22, 0.25), Triple(9.2, 0.04, 0.08))
            Timbre.Pad -> listOf(Triple(1.0, 1.0, 1.0), Triple(2.0, 0.18, 0.8))
        }
        val attack = if (n.timbre == Timbre.Pad) 0.04 else 0.004
        val start = (n.at * RATE).toInt()
        for (i in start until out.size) {
            val t = (i - start).toDouble() / RATE
            // Raised-cosine attack: soft, no click.
            val a = if (t < attack) 0.5 - 0.5 * kotlin.math.cos(PI * t / attack) else 1.0
            var v = 0.0
            for ((ratio, amp, dk) in partials) {
                val f = n.freq * ratio
                if (f > 12_000) continue
                // Two voices a few cents apart make the tone warmer.
                val ph = 2 * PI * f * t
                val s = 0.5 * (sin(ph) + sin(ph * 1.0012))
                v += amp * s * exp(-t / (n.decay * dk))
            }
            if (t > n.decay * 8) break
            out[i] += (v * a * n.gain).toFloat()
        }
    }

    /** A small room: four damped comb filters and an all-pass, mixed in lightly. */
    private fun reverb(dry: FloatArray): FloatArray {
        val wet = FloatArray(dry.size)
        val combs = doubleArrayOf(0.0297, 0.0371, 0.0411, 0.0437)
        for (d in combs) {
            val len = (d * RATE).toInt()
            val buf = FloatArray(len)
            var idx = 0
            var low = 0f
            for (i in dry.indices) {
                val y = buf[idx]
                low = y * 0.62f + low * 0.38f
                buf[idx] = dry[i] + low * 0.74f
                idx = (idx + 1) % len
                wet[i] += y
            }
        }
        val apLen = (0.005 * RATE).toInt()
        val ap = FloatArray(apLen)
        var j = 0
        val out = FloatArray(dry.size)
        for (i in dry.indices) {
            val b = ap[j]
            val x = wet[i] / combs.size
            ap[j] = x + b * 0.5f
            j = (j + 1) % apLen
            out[i] = dry[i] + 0.22f * (b - x * 0.5f)
        }
        return out
    }

    fun encode(samples: FloatArray): ByteArray {
        val data = samples.size * 2
        val b = ByteArray(44 + data)
        fun str(at: Int, s: String) = s.forEachIndexed { k, ch -> b[at + k] = ch.code.toByte() }
        fun int(at: Int, v: Int, bytes: Int) { for (k in 0 until bytes) b[at + k] = (v shr (8 * k) and 0xFF).toByte() }
        str(0, "RIFF"); int(4, 36 + data, 4); str(8, "WAVE"); str(12, "fmt ")
        int(16, 16, 4); int(20, 1, 2); int(22, 1, 2); int(24, RATE, 4); int(28, RATE * 2, 4); int(32, 2, 2); int(34, 16, 2)
        str(36, "data"); int(40, data, 4)
        for (i in samples.indices) {
            val v = (min(1f, max(-1f, samples[i])) * 32767).toInt()
            int(44 + i * 2, v, 2)
        }
        return b
    }

    /** Decibels below full scale of the loudest sample (for tests). */
    fun peakDb(samples: FloatArray): Double = 20 * kotlin.math.log10(samples.maxOf { kotlin.math.abs(it) }.toDouble().coerceAtLeast(1e-9))
}
