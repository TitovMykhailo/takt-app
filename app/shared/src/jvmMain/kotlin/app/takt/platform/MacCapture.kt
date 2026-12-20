package app.takt.platform

import app.takt.domain.contracts.Availability
import app.takt.domain.contracts.MeetingEvent
import app.takt.domain.contracts.MeetingRecorder
import app.takt.domain.contracts.SpeechError
import app.takt.domain.text.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * «Запись встречи» on a Mac, for calls too: the bundled helper `takt-capture` (desktopApp/native) records the sound
 * of the computer (the other side of Zoom, Meet, Telegram) and the microphone, and recognises both with the Mac's
 * own speech recogniser. It talks in JSON lines; pause, resume and stop go to its input.
 */
class MacCapture(private val helper: File) : MeetingRecorder {
    @Volatile private var process: Process? = null

    override fun availability(): Availability = if (helper.canExecute()) Availability.Available else Availability.Unavailable(tr("Запись встреч работает на iPhone, iPad, Mac, Android и Windows."))

    override val sendsAudioOffDevice: Boolean = false

    override fun record(locale: String): Flow<MeetingEvent> = callbackFlow {
        val out = File.createTempFile("takt-meeting-", ".m4a")
        val p = ProcessBuilder(helper.absolutePath, locale, out.absolutePath).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        process = p
        val json = Json { ignoreUnknownKeys = true }
        // Reading blocks: on its own coroutine, so cancelling the flow ends the helper at once (awaitClose).
        launch(Dispatchers.IO) { try {
            p.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    val o = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: continue
                    fun str(k: String) = o[k]?.jsonPrimitive?.content ?: ""
                    when (str("e")) {
                        "started" -> trySend(MeetingEvent.Started)
                        "partial" -> trySend(MeetingEvent.Partial(str("t")))
                        "piece" -> trySend(MeetingEvent.Piece(o["at"]?.jsonPrimitive?.intOrNull ?: 0, str("t")))
                        "level" -> trySend(MeetingEvent.Level(o["v"]?.jsonPrimitive?.floatOrNull ?: 0f))
                        "error" -> trySend(MeetingEvent.Failed(error(o)))
                        "audio" -> {
                            val f = File(str("path"))
                            if (f.isFile && f.length() > 0) trySend(MeetingEvent.Audio(f.readBytes(), "audio/mp4", o["s"]?.jsonPrimitive?.intOrNull ?: 0))
                            f.delete()
                        }
                        "done" -> break
                    }
                }
            }
        } finally {
            process = null
            out.delete()
        }
        close() }
        awaitClose { if (p.isAlive) p.destroy() }
    }.flowOn(Dispatchers.IO)

    override val transcribesFiles: Boolean get() = helper.canExecute()

    /** `takt-capture --file`: the same recogniser reads a sound file, in parts. */
    override fun transcribe(bytes: ByteArray, name: String, locale: String): Flow<MeetingEvent> = callbackFlow {
        val ext = name.substringAfterLast('.', "m4a").take(8).ifBlank { "m4a" }
        val input = File.createTempFile("takt-file-", ".$ext").apply { writeBytes(bytes) }
        val p = ProcessBuilder(helper.absolutePath, "--file", locale, input.absolutePath).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val json = Json { ignoreUnknownKeys = true }
        launch(Dispatchers.IO) { try {
            p.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    val o = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: continue
                    fun int(k: String) = o[k]?.jsonPrimitive?.intOrNull ?: 0
                    when (o["e"]?.jsonPrimitive?.content) {
                        "piece" -> trySend(MeetingEvent.Piece(int("at"), o["t"]?.jsonPrimitive?.content ?: ""))
                        "progress" -> trySend(MeetingEvent.Progress(int("done"), int("total")))
                        "error" -> trySend(MeetingEvent.Failed(error(o)))
                        "done" -> break
                    }
                }
            }
        } finally { input.delete() }
        close() }
        awaitClose { if (p.isAlive) p.destroy() }
    }.flowOn(Dispatchers.IO)

    private fun error(o: JsonObject): SpeechError = when (o["code"]?.jsonPrimitive?.intOrNull) {
        1 -> SpeechError.Denied
        3 -> SpeechError.ScreenDenied
        4 -> SpeechError.Unavailable
        5 -> SpeechError.BadFile
        else -> SpeechError.Other
    }

    private fun send(command: String) {
        val p = process ?: return
        runCatching { p.outputStream.write((command + "\n").toByteArray()); p.outputStream.flush() }
    }

    override fun pause() = send("pause")
    override fun resume() = send("resume")
    override fun stop() = send("stop")

    companion object {
        /** The helper next to the app's resources on a Mac (Compose puts them in compose.application.resources.dir). */
        fun find(): MacCapture? = helper()?.let { MacCapture(it) }

        fun helper(): File? {
            if (!System.getProperty("os.name").startsWith("Mac")) return null
            val dir = System.getProperty("compose.application.resources.dir") ?: return null
            return File(dir, "takt-capture").takeIf { it.canExecute() }
        }
    }
}

/** The meeting player on a Mac: `takt-capture --play` (AVAudioPlayer) reports where it is five times a second. */
class MacPlayer(private val helper: File) : app.takt.domain.contracts.SoundPlayer {
    private var process: Process? = null
    private var file: File? = null
    @Volatile private var at = 0.0
    @Volatile private var on = false
    /** Reports sent before the last command reached the helper are stale: skipped for a moment. */
    @Volatile private var commandAt = 0L

    override suspend fun load(bytes: ByteArray, name: String): Double? = kotlinx.coroutines.withContext(Dispatchers.IO) {
        close()
        val ext = name.substringAfterLast('.', "m4a").take(8).ifBlank { "m4a" }
        val f = File.createTempFile("takt-play-", ".$ext").apply { writeBytes(bytes) }
        file = f
        val p = ProcessBuilder(helper.absolutePath, "--play", f.absolutePath).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        process = p
        val json = Json { ignoreUnknownKeys = true }
        val lines = p.inputStream.bufferedReader()
        val first = kotlinx.coroutines.withTimeoutOrNull(5_000) { kotlinx.coroutines.runInterruptible { lines.readLine() } }
        val o = first?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
        val length = o?.takeIf { it["e"]?.jsonPrimitive?.content == "loaded" }?.get("d")?.jsonPrimitive?.content?.toDoubleOrNull()
        if (length == null) { close(); return@withContext null }
        at = 0.0; on = false
        Thread {
            runCatching {
                for (line in lines.lineSequence()) {
                    val e = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: continue
                    if (e["e"]?.jsonPrimitive?.content == "pos" && System.currentTimeMillis() - commandAt > 500) {
                        at = e["t"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: at
                        on = e["on"]?.jsonPrimitive?.content == "true"
                    }
                }
            }
            on = false
        }.apply { isDaemon = true }.start()
        length
    }

    private fun send(command: String) {
        val p = process ?: return
        runCatching { p.outputStream.write((command + "\n").toByteArray()); p.outputStream.flush() }
    }

    override fun play(fromSecond: Double, rate: Float) { commandAt = System.currentTimeMillis(); at = fromSecond; on = true; send("play $fromSecond $rate") }
    override fun pause() { commandAt = System.currentTimeMillis(); on = false; send("pause") }
    override fun position(): Double = at
    override fun isPlaying(): Boolean = on

    override fun close() {
        send("close")
        process?.let { p -> if (p.isAlive) p.destroy() }
        process = null
        file?.delete(); file = null
        on = false
    }
}

