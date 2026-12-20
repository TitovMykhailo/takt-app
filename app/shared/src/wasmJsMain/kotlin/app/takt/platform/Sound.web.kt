package app.takt.platform

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

private fun playAudio(url: String): Unit =
    js("(() => { const a = new Audio(url); a.volume = 0.5; a.play().catch(() => {}); })()")

/** An <audio> element per sound; browsers allow it after the first tap, which a result always follows. */
@OptIn(ExperimentalEncodingApi::class)
internal object WebSound : SoundPlayer {
    private val urls = HashMap<String, String>()
    override fun play(name: String, wav: ByteArray) {
        playAudio(urls.getOrPut(name) { "data:audio/wav;base64," + Base64.encode(wav) })
    }
}
