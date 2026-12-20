package app.takt.logic

import app.takt.domain.contracts.MeetingEvent
import app.takt.platform.JvmPlayer
import app.takt.platform.WhisperMeeting
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Windows meetings: whisper's output becomes pieces with seconds; the recording plays back in Java Sound. */
class WhisperTest {
    private fun tone(seconds: Double): File {
        val n = (WhisperMeeting.RATE * seconds).toInt()
        val f = File.createTempFile("tone", ".pcm")
        val b = ByteArray(n * 2)
        for (i in 0 until n) {
            val v = (sin(2 * PI * 440 * i / WhisperMeeting.RATE) * 8000).toInt()
            b[2 * i] = v.toByte(); b[2 * i + 1] = (v shr 8).toByte()
        }
        f.writeBytes(b)
        return f
    }

    @Test
    fun whispersLinesBecomePiecesAndProgress(): Unit = runBlocking {
        val home = kotlin.io.path.createTempDirectory("takt-whisper").toFile()
        System.setProperty("takt.dataDir", home.path)
        // The model is there (a sparse stand-in of the right size), so nothing downloads.
        File(home, "models").mkdirs()
        RandomAccessFile(File(home, "models/ggml-small-q5_1.bin"), "rw").use { it.setLength(190_000_000L) }
        val cli = File(home, "whisper-cli").apply {
            writeText(
                """
                #!/bin/sh
                echo "whisper_print_progress_callback: progress =  50%" 1>&2
                echo ""
                echo "[00:00:01.000 --> 00:00:03.500]   Привет, начинаем планёрку."
                echo "[00:01:02.000 --> 00:01:05.000]   [BLANK_AUDIO]"
                echo "[00:01:05.000 --> 00:01:09.000]   Иван отправит отчёт до пятницы."
                """.trimIndent() + "\n",
            )
            setExecutable(true)
        }
        val events = WhisperMeeting(cli).transcribe(ByteArray(100), "voice.wav", "ru-RU").toList()
        val pieces = events.filterIsInstance<MeetingEvent.Piece>()
        assertEquals(listOf(1 to "Привет, начинаем планёрку.", 65 to "Иван отправит отчёт до пятницы."), pieces.map { it.at to it.text })
        assertTrue(events.filterIsInstance<MeetingEvent.Progress>().any { it.done == 50 })
        System.clearProperty("takt.dataDir")
    }

    @Test
    fun theRecordingIsSmallAndPlaysBackWithItsLength(): Unit = runBlocking {
        val pcm = tone(3.0)
        val wav = assertNotNull(WhisperMeeting.ulawWav(pcm))
        // µ-law: one byte a sample, about half of the PCM.
        assertTrue(wav.size in 48_000..48_200, "size ${wav.size}")
        val length = assertNotNull(JvmPlayer().load(wav, "meeting.wav"))
        assertEquals(3.0, length, 0.01)
        assertEquals(null, JvmPlayer().load(ByteArray(64) { 1 }, "meeting.m4a"))
        pcm.delete()
    }

    @Test
    fun loudnessTellsSpeechFromQuiet() {
        val pcm = tone(0.1).readBytes()
        assertTrue(WhisperMeeting.loudness(pcm, pcm.size) > 0.6f)
        assertEquals(0f, WhisperMeeting.loudness(ByteArray(3200), 3200))
    }
}
