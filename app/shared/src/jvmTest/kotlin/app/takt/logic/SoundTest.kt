package app.takt.logic

import app.takt.platform.Sound
import app.takt.platform.SoundSynth
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** The sounds stay soft (no clipping, no clicks, short) and are written to build/sounds to listen to. */
class SoundTest {
    @Test
    fun soundsAreSoftAndClean() {
        val dir = File("build/sounds").apply { mkdirs() }
        for (s in Sound.entries) {
            val pcm = SoundSynth.render(s)
            val peak = SoundSynth.peakDb(pcm)
            assertTrue(peak < -8 && peak > -12, "$s peak $peak dB")
            assertTrue(pcm.size <= SoundSynth.RATE * 2, "$s is short")
            // A click is a jump between neighbouring samples; the soft attack keeps every step small.
            val jump = (1 until pcm.size).maxOf { abs(pcm[it] - pcm[it - 1]) }
            assertTrue(jump < 0.08f, "$s jump $jump")
            assertTrue(abs(pcm.last()) < 0.001f, "$s ends in silence")
            File(dir, "${s.name}.wav").writeBytes(SoundSynth.wav(s))
        }
    }
}
