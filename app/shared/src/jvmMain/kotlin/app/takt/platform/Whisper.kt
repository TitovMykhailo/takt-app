package app.takt.platform

import app.takt.data.appDataDir
import app.takt.domain.contracts.Availability
import app.takt.domain.contracts.MeetingEvent
import app.takt.domain.contracts.MeetingRecorder
import app.takt.domain.contracts.SpeechError
import app.takt.domain.text.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.atomic.AtomicLong
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.TargetDataLine
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * «Запись встречи» on Windows (and Linux with `whisper-cli` installed): the microphone through Java Sound, the text
 * through whisper.cpp — an open speech model that runs on the computer. The program comes with the installer
 * (`resources/windows/whisper`, put there by CI); the model (about 190 MB) downloads once on the first meeting.
 * The sound goes to whisper in parts of 25–30 seconds cut at a pause, while the meeting goes on.
 * The recording is kept as µ-law WAV (16 KB a second), which every player opens.
 */
class WhisperMeeting(private val cli: File) : MeetingRecorder {
    override fun availability(): Availability =
        if (cli.canExecute() || cli.isFile) Availability.Available else Availability.Unavailable(tr("Запись встреч работает на iPhone, iPad, Mac, Android и Windows."))

    override val sendsAudioOffDevice: Boolean = false
    override val transcribesFiles: Boolean get() = true

    private class Source(val file: File) {
        val written = AtomicLong(0)
        @Volatile var done = false
        @Volatile var paused = false
        @Volatile var stopped = false
    }

    @Volatile private var live: Source? = null

    override fun pause() { live?.paused = true }
    override fun resume() { live?.paused = false }
    override fun stop() { live?.stopped = true }

    override fun record(locale: String): Flow<MeetingEvent> = channelFlow {
        val line = openMicrophone() ?: run { send(MeetingEvent.Failed(SpeechError.Denied)); return@channelFlow }
        val s = Source(File.createTempFile("takt-meeting-", ".pcm"))
        live = s
        try {
            val capture = launch(Dispatchers.IO) {
                runCatching { capture(line, s) { trySend(MeetingEvent.Level(it)) } }
                    .onFailure { if (it !is CancellationException) trySend(MeetingEvent.Failed(SpeechError.Other)) }
                s.done = true
            }
            send(MeetingEvent.Started)
            val model = model { send(MeetingEvent.Partial(it)) }
            if (model == null) send(MeetingEvent.Failed(SpeechError.Network))
            else { send(MeetingEvent.Partial("")); parts(s, model, locale) { send(it) } }
            capture.join()
            val seconds = (s.written.get() / BYTES_PER_SECOND).toInt()
            val wav = withContext(Dispatchers.IO) { ulawWav(s.file) }
            if (wav != null) send(MeetingEvent.Audio(wav, "audio/wav", seconds))
        } finally {
            s.stopped = true
            if (live === s) live = null
            runCatching { line.close() }
            s.file.delete()
        }
    }

    /** A sound file straight to whisper (wav, mp3, flac, ogg); the progress comes from whisper itself. */
    override fun transcribe(bytes: ByteArray, name: String, locale: String): Flow<MeetingEvent> = channelFlow {
        val ext = name.substringAfterLast('.', "wav").lowercase().take(5)
        val input = File.createTempFile("takt-file-", ".$ext").apply { writeBytes(bytes) }
        try {
            send(MeetingEvent.Progress(0, 100))
            val model = model { } ?: run { send(MeetingEvent.Failed(SpeechError.Network)); return@channelFlow }
            var any = false
            val ok = run(input, model, locale, onProgress = { trySend(MeetingEvent.Progress(it, 100)) }) { at, text ->
                any = true; trySend(MeetingEvent.Piece(at, text))
            }
            if (!ok && !any) send(MeetingEvent.Failed(SpeechError.BadFile))
        } finally {
            input.delete()
        }
    }

    private fun openMicrophone(): TargetDataLine? {
        for (rate in floatArrayOf(16_000f, 48_000f, 44_100f)) {
            val format = AudioFormat(rate, 16, 1, true, false)
            val line = runCatching { AudioSystem.getLine(DataLine.Info(TargetDataLine::class.java, format)) as TargetDataLine }.getOrNull() ?: continue
            if (runCatching { line.open(format, (rate * 0.4).toInt() * 2) }.isSuccess) return line
        }
        return null
    }

    /** Microphone → 16 kHz mono PCM file; other rates of the device are brought to 16 kHz on the way. */
    private suspend fun capture(line: TargetDataLine, s: Source, level: (Float) -> Unit) {
        val rate = line.format.sampleRate.toInt()
        val step = rate.toDouble() / RATE
        val buf = ByteArray((rate / 10) * 2)
        var t = 0.0
        line.start()
        RandomAccessFile(s.file, "rw").use { out ->
            while (currentCoroutineContext().isActive && !s.stopped) {
                val n = line.read(buf, 0, buf.size)
                if (n <= 0) continue
                if (s.paused) { level(0f); continue }
                val samples = n / 2
                val data = if (rate == RATE) buf.copyOf(n) else {
                    val o = java.io.ByteArrayOutputStream(samples * 2)
                    while (t < samples - 1) {
                        val i = t.toInt(); val f = t - i
                        val a = sample(buf, i); val b = sample(buf, i + 1)
                        val v = (a + (b - a) * f).toInt()
                        o.write(v and 0xFF); o.write((v shr 8) and 0xFF)
                        t += step
                    }
                    t -= samples
                    o.toByteArray()
                }
                out.seek(out.length()); out.write(data)
                s.written.addAndGet(data.size.toLong())
                level(loudness(data, data.size))
            }
        }
        runCatching { line.stop() }
    }

    /** Parts of 25–30 s to whisper one after another, until the sound ends. */
    private suspend fun parts(s: Source, model: File, locale: String, emit: suspend (MeetingEvent) -> Unit) {
        var start = 0L
        var failures = 0
        while (true) {
            val available = s.written.get()
            if (s.done && start >= available) break
            val end = cut(s, start) ?: run { kotlinx.coroutines.delay(300); null } ?: continue
            val wav = File.createTempFile("takt-part-", ".wav")
            try {
                withContext(Dispatchers.IO) { pcmWav(s.file, start, end, wav) }
                val pieces = mutableListOf<Pair<Int, String>>()
                val ok = run(wav, model, locale, onProgress = {}) { at, text -> pieces += at to text }
                val base = (start / BYTES_PER_SECOND).toInt()
                for ((at, text) in pieces) emit(MeetingEvent.Piece(base + at, text))
                if (ok) failures = 0 else if (++failures == 3) emit(MeetingEvent.Failed(SpeechError.Other))
            } finally {
                wav.delete()
            }
            start = end
        }
    }

    /** Where the next part ends: a pause after 25 s, at most 30 s, or the end of the sound; null to wait. */
    private fun cut(s: Source, start: Long): Long? {
        val available = s.written.get()
        if (s.done) return available.takeIf { it > start }
        if (available - start < MIN_PART + CHUNK) return null
        RandomAccessFile(s.file, "r").use { f ->
            val buf = ByteArray(CHUNK)
            var pos = start + MIN_PART
            while (pos + CHUNK <= available && pos - start < MAX_PART) {
                f.seek(pos); f.readFully(buf)
                if (loudness(buf, CHUNK) < QUIET) return pos + CHUNK
                pos += CHUNK
            }
            return if (pos - start >= MAX_PART) pos else null
        }
    }

    /**
     * whisper-cli over one file: lines «[00:00:01.000 --> 00:00:04.000]  text» become pieces, «progress = 40%»
     * on its error stream the progress. True when it finished.
     */
    private suspend fun run(input: File, model: File, locale: String, onProgress: (Int) -> Unit, onPiece: (Int, String) -> Unit): Boolean =
        withContext(Dispatchers.IO) {
            val lang = locale.substringBefore('-').lowercase().ifBlank { "ru" }
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
            val pb = ProcessBuilder(
                cli.absolutePath, "-m", model.absolutePath, "-f", input.absolutePath,
                "-l", lang, "-t", threads.toString(), "-pp", "-sns",
            )
            // The MSVC runtime of whisper's DLLs is the one the bundled Java brings.
            val env = pb.environment()
            val sep = File.pathSeparator
            env["PATH"] = listOfNotNull(cli.parentFile?.path, System.getProperty("java.home")?.let { "$it${File.separator}bin" }, env["PATH"] ?: env["Path"]).joinToString(sep)
            val p = runCatching { pb.start() }.getOrNull() ?: return@withContext false
            try {
                val err = Thread {
                    runCatching {
                        p.errorStream.bufferedReader().forEachLine { l ->
                            Regex("""progress\s*=\s*(\d+)%""").find(l)?.let { onProgress(it.groupValues[1].toInt()) }
                        }
                    }
                }.apply { isDaemon = true; start() }
                runInterruptible {
                    p.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { l ->
                        val m = SEGMENT.find(l) ?: return@forEachLine
                        val (h, mi, sec) = m.destructured
                        val text = l.substring(m.range.last + 1).trim()
                        if (text.isNotEmpty() && !text.startsWith("[") && !text.startsWith("(")) onPiece(h.toInt() * 3600 + mi.toInt() * 60 + sec.toInt(), text)
                    }
                }
                val code = runInterruptible { p.waitFor() }
                err.join(1000)
                code == 0
            } finally {
                if (p.isAlive) p.destroyForcibly()
            }
        }

    /** The model, downloaded once; [say] tells how far the download is. Null without the internet. */
    private suspend fun model(say: suspend (String) -> Unit): File? {
        val file = File(File(appDataDir(), "models"), MODEL)
        if (file.isFile && file.length() > MODEL_BYTES / 2) return file
        say(tr("Скачиваю модель распознавания (один раз)…"))
        return withContext(Dispatchers.IO) {
            runCatching {
                file.parentFile.mkdirs()
                val tmp = File(file.parentFile, "$MODEL.part")
                val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(15)).build()
                val r = client.send(HttpRequest.newBuilder(URI(MODEL_URL)).GET().build(), HttpResponse.BodyHandlers.ofInputStream())
                if (r.statusCode() != 200) error("http ${r.statusCode()}")
                val total = r.headers().firstValueAsLong("content-length").orElse(MODEL_BYTES)
                var shown = -1
                r.body().use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(1 shl 16)
                        var got = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            got += n
                            val pct = (got * 100 / total).toInt()
                            if (pct != shown && pct % 5 == 0) { shown = pct; say(tr("Скачиваю модель распознавания (один раз): {0}%", pct)) }
                        }
                    }
                }
                if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
                file
            }.getOrNull()
        }
    }

    /**
     * Voice phrases with the same model: listens until `stop`, a second and a half of quiet
     * after speech, or 15 seconds; then whisper reads the phrase (a second or two).
     */
    val speech: app.takt.domain.contracts.SpeechRecognizer = object : app.takt.domain.contracts.SpeechRecognizer {
        @Volatile private var stopped = false
        override val sendsAudioOffDevice: Boolean = false
        override fun availability(): Availability = this@WhisperMeeting.availability()
        override fun stop() { stopped = true }

        override fun listen(locale: String): Flow<app.takt.domain.contracts.SpeechEvent> = channelFlow {
            stopped = false
            val model = model { send(app.takt.domain.contracts.SpeechEvent.Partial(it)) }
                ?: run { send(app.takt.domain.contracts.SpeechEvent.Failed(SpeechError.Network)); return@channelFlow }
            val line = openMicrophone() ?: run { send(app.takt.domain.contracts.SpeechEvent.Failed(SpeechError.Denied)); return@channelFlow }
            val s = Source(File.createTempFile("takt-phrase-", ".pcm"))
            val wav = File.createTempFile("takt-phrase-", ".wav")
            try {
                send(app.takt.domain.contracts.SpeechEvent.Listening)
                var heard = false
                var quiet = 0
                withContext(Dispatchers.IO) {
                    val watch = launch {
                        while (!stopped && s.written.get() < 15 * BYTES_PER_SECOND && !(heard && quiet >= 15)) kotlinx.coroutines.delay(50)
                        s.stopped = true
                    }
                    capture(line, s) { v ->
                        if (v > SPEAKING) { heard = true; quiet = 0 } else if (heard) quiet++
                    }
                    watch.cancel()
                }
                if (!heard || s.written.get() < BYTES_PER_SECOND / 2) { send(app.takt.domain.contracts.SpeechEvent.Failed(SpeechError.NoSpeech)); return@channelFlow }
                send(app.takt.domain.contracts.SpeechEvent.Partial("…"))
                withContext(Dispatchers.IO) { pcmWav(s.file, 0, s.written.get(), wav) }
                val text = StringBuilder()
                run(wav, model, locale, onProgress = {}) { _, t -> if (text.isNotEmpty()) text.append(' '); text.append(t) }
                if (text.isBlank()) send(app.takt.domain.contracts.SpeechEvent.Failed(SpeechError.NoSpeech))
                else send(app.takt.domain.contracts.SpeechEvent.Final(text.toString().trim()))
            } finally {
                runCatching { line.close() }
                s.file.delete(); wav.delete()
            }
        }
    }

    companion object {
        const val RATE = 16_000
        private const val BYTES_PER_SECOND = RATE * 2L
        private const val CHUNK = 3_200
        private const val MIN_PART = 25L * BYTES_PER_SECOND
        private const val MAX_PART = 30L * BYTES_PER_SECOND
        private const val QUIET = 0.25f
        private const val SPEAKING = 0.45f
        private const val MODEL = "ggml-small-q5_1.bin"
        private const val MODEL_BYTES = 190_000_000L
        private const val MODEL_URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/$MODEL"
        private val SEGMENT = Regex("""^\[(\d+):(\d+):(\d+)\.\d+\s*-->\s*[\d:.]+]""")

        /** whisper-cli next to the app's resources (Windows installer), or on the PATH (Linux); never on a Mac. */
        fun find(): WhisperMeeting? {
            val os = System.getProperty("os.name")
            if (os.startsWith("Mac")) return null
            val exe = if (os.startsWith("Windows")) "whisper-cli.exe" else "whisper-cli"
            val bundled = System.getProperty("compose.application.resources.dir")?.let { File(File(it, "whisper"), exe) }
            val onPath = System.getenv("PATH").orEmpty().split(File.pathSeparator).map { File(it, exe) }
            return (listOfNotNull(bundled) + onPath).firstOrNull { it.isFile }?.let { WhisperMeeting(it) }
        }

        private fun sample(buf: ByteArray, i: Int): Int = ((buf[2 * i + 1].toInt() shl 8) or (buf[2 * i].toInt() and 0xFF)).toShort().toInt()

        /** Loudness 0..1 of 16-bit little-endian samples on a decibel scale (-50 dB … 0). */
        internal fun loudness(buf: ByteArray, n: Int): Float {
            var sum = 0.0
            val count = n / 2
            if (count == 0) return 0f
            for (i in 0 until count) { val v = sample(buf, i) / 32768.0; sum += v * v }
            val rms = sqrt(sum / count)
            if (rms <= 0.0) return 0f
            return ((20 * log10(rms) + 50) / 50).toFloat().coerceIn(0f, 1f)
        }

        private val PCM = AudioFormat(RATE.toFloat(), 16, 1, true, false)

        /** Bytes [from, to) of the PCM file as a 16-bit WAV for whisper. */
        internal fun pcmWav(pcm: File, from: Long, to: Long, out: File) {
            val bytes = ByteArray((to - from).toInt())
            RandomAccessFile(pcm, "r").use { it.seek(from); it.readFully(bytes) }
            AudioSystem.write(AudioInputStream(ByteArrayInputStream(bytes), PCM, bytes.size / 2L), AudioFileFormat.Type.WAVE, out)
        }

        /** The whole recording as µ-law WAV: half the size of PCM, opens everywhere. */
        internal fun ulawWav(pcm: File): ByteArray? = runCatching {
            if (pcm.length() == 0L) return null
            val out = File.createTempFile("takt-meeting-", ".wav")
            try {
                pcm.inputStream().buffered().use { input ->
                    val src = AudioInputStream(input, PCM, pcm.length() / 2)
                    val ulaw = AudioSystem.getAudioInputStream(AudioFormat(AudioFormat.Encoding.ULAW, RATE.toFloat(), 8, 1, 1, RATE.toFloat(), false), src)
                    AudioSystem.write(ulaw, AudioFileFormat.Type.WAVE, out)
                }
                out.readBytes()
            } finally {
                out.delete()
            }
        }.getOrNull()
    }
}
