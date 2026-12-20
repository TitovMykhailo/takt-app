package app.takt.platform

import app.takt.data.toNSData
import platform.AVFAudio.AVAudioPlayer
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryAmbient

/**
 * AVAudioPlayer in the «ambient» category: mixes with music, stays silent with the ring/silent switch,
 * never interrupts anything. Speech recognition switches the category to recording, so it is set back before each sound.
 */
@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
internal object IosSound : SoundPlayer {
    private val players = HashMap<String, AVAudioPlayer>()

    override fun play(name: String, wav: ByteArray) {
        val session = AVAudioSession.sharedInstance()
        if (session.category != AVAudioSessionCategoryAmbient) session.setCategory(AVAudioSessionCategoryAmbient, null)
        val p = players.getOrPut(name) {
            AVAudioPlayer(data = wav.toNSData(), error = null).also { it.volume = 0.55f; it.prepareToPlay() }
        }
        p.setCurrentTime(0.0)
        p.play()
    }
}
