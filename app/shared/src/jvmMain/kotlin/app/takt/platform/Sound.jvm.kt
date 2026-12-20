package app.takt.platform

import java.io.ByteArrayInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.FloatControl

/** javax.sound on a background thread; silently does nothing without an audio device. */
internal object DesktopSound : SoundPlayer {
    override fun play(name: String, wav: ByteArray) {
        Thread {
            runCatching {
                val stream = AudioSystem.getAudioInputStream(ByteArrayInputStream(wav))
                val clip = AudioSystem.getClip()
                clip.open(stream)
                (clip.getControl(FloatControl.Type.MASTER_GAIN) as? FloatControl)?.value = -6f
                clip.addLineListener { if (it.type == javax.sound.sampled.LineEvent.Type.STOP) clip.close() }
                clip.start()
            }
        }.apply { isDaemon = true }.start()
    }
}
