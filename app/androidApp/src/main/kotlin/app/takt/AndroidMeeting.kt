package app.takt

import android.annotation.SuppressLint
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import app.takt.domain.contracts.Availability
import app.takt.domain.contracts.MeetingEvent
import app.takt.domain.contracts.MeetingRecorder
import app.takt.domain.contracts.SpeechError
import app.takt.domain.text.tr
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Meetings on Android 13+: the microphone is read once (16 kHz mono) and kept in a file; the system recognizer
 * gets that sound through a pipe (`EXTRA_AUDIO_SOURCE`) in parts of 40–55 seconds, cut at a pause, as segmented
 * sessions — on the device when Android offers it. The same parts carry sound files (m4a, mp3, wav, ogg).
 * At the end the sound is encoded to AAC (m4a) for the player.
 */
class AndroidMeeting(
    private val activity: ComponentActivity,
    private val askPermission: suspend () -> Boolean,
) : MeetingRecorder {
    private val supported: Boolean get() = Build.VERSION.SDK_INT >= 33
    private val onDevice: Boolean
        get() = Build.VERSION.SDK_INT >= 33 && android.speech.SpeechRecognizer.isOnDeviceRecognitionAvailable(activity)
    private val anyRecognizer: Boolean
        get() = onDevice || android.speech.SpeechRecognizer.isRecognitionAvailable(activity)

    override val sendsAudioOffDevice: Boolean get() = !onDevice
    override val transcribesFiles: Boolean get() = supported && anyRecognizer

    override fun availability(): Availability = when {
        !supported -> Availability.Unavailable(tr("Запись встреч на Android работает с версии 13."))
        anyRecognizer -> Availability.Available
        else -> Availability.Unavailable(tr("На этом устройстве нет службы распознавания речи."))
    }

    /** The sound the recognizer reads: a PCM file that may still grow. */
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
        if (!askPermission()) { send(MeetingEvent.Failed(SpeechError.Denied)); return@channelFlow }
        val s = Source(File(activity.cacheDir, "meeting-${System.nanoTime()}.pcm"))
        live = s
        RecordingService.start(activity)
        try {
            val capture = launch(Dispatchers.IO) {
                runCatching { capture(s) { trySend(MeetingEvent.Level(it)) } }
                    .onFailure { if (it !is kotlinx.coroutines.CancellationException) trySend(MeetingEvent.Failed(SpeechError.Other)) }
                s.done = true
            }
            send(MeetingEvent.Started)
            transcribe(s, locale, live = true) { send(it) }
            capture.join()
            val seconds = (s.written.get() / Pcm.BYTES_PER_SECOND).toInt()
            val m4a = withContext(Dispatchers.IO) { Aac.encode(s.file, File(activity.cacheDir, "meeting-${System.nanoTime()}.m4a")) }
            if (m4a != null) send(MeetingEvent.Audio(m4a, "audio/mp4", seconds))
        } finally {
            s.stopped = true
            RecordingService.stop(activity)
            if (live === s) live = null
            s.file.delete()
        }
    }

    override fun transcribe(bytes: ByteArray, name: String, locale: String): Flow<MeetingEvent> = channelFlow {
        val pcm = File(activity.cacheDir, "file-${System.nanoTime()}.pcm")
        try {
            val ok = withContext(Dispatchers.IO) { Decode.toPcm(bytes, name, activity.cacheDir, pcm) }
            if (!ok || pcm.length() < Pcm.BYTES_PER_SECOND / 2) { send(MeetingEvent.Failed(SpeechError.BadFile)); return@channelFlow }
            val s = Source(pcm).apply { written.set(pcm.length()); done = true }
            val total = ((pcm.length() + PART - 1) / PART).toInt().coerceAtLeast(1)
            send(MeetingEvent.Progress(0, total))
            transcribe(s, locale, live = false) { send(it) }
        } finally {
            pcm.delete()
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun capture(s: Source, level: (Float) -> Unit) {
        val min = AudioRecord.getMinBufferSize(Pcm.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC, Pcm.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            maxOf(min, Pcm.CHUNK * 4),
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); error("microphone") }
        val buf = ByteArray(Pcm.CHUNK)
        FileOutputStream(s.file).use { out ->
            rec.startRecording()
            try {
                while (currentCoroutineContext().isActive && !s.stopped) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    if (s.paused) { level(0f); continue }
                    out.write(buf, 0, n); out.flush()
                    s.written.addAndGet(n.toLong())
                    level(Pcm.level(buf, n))
                }
            } finally {
                runCatching { rec.stop() }
                rec.release()
            }
        }
    }

    /**
     * Parts of [s] to the recognizer one after another until the sound ends. Pieces carry seconds from the start.
     * When the recognizer cannot go on (no language on the device, three failures in a row), the sound is
     * still recorded and the reason is told once.
     */
    private suspend fun transcribe(s: Source, locale: String, live: Boolean, emit: suspend (MeetingEvent) -> Unit) {
        var start = 0L
        var failures = 0
        var told = false
        var lastAt = -1
        while (true) {
            val available = s.written.get()
            if (s.done && start >= available) break
            if (!s.done && available - start < Pcm.BYTES_PER_SECOND) { delay(200); continue }
            if (told) { if (s.done) break; delay(500); continue }
            val part = part(s, start, locale, live, if (live) { p -> emit(MeetingEvent.Partial(p)) } else null)
            for (p in part.pieces) {
                val at = maxOf(p.first, lastAt + 1, (start / Pcm.BYTES_PER_SECOND).toInt())
                lastAt = at
                emit(MeetingEvent.Piece(at, p.second))
            }
            if (part.end > start) start = part.end
            if (!live) emit(MeetingEvent.Progress(((start + PART - 1) / PART).toInt(), ((s.written.get() + PART - 1) / PART).toInt().coerceAtLeast(1)))
            when (val e = part.error) {
                null -> failures = 0
                SpeechError.Denied, SpeechError.Unavailable -> { emit(MeetingEvent.Failed(e)); told = true }
                else -> if (++failures >= 3) { emit(MeetingEvent.Failed(e)); told = true }
            }
            if (told && !live) break
        }
    }

    private class Part(val end: Long, val pieces: List<Pair<Int, String>>, val error: SpeechError?)

    /** One segmented session of the recognizer over the sound from [start]. */
    private suspend fun part(s: Source, start: Long, locale: String, live: Boolean, onPartial: (suspend (String) -> Unit)?): Part {
        val pipe = ParcelFileDescriptor.createPipe()
        val fed = AtomicLong(start)
        val pieces = mutableListOf<Pair<Int, String>>()
        val finished = CompletableDeferred<SpeechError?>()
        val partials = Channel<String>(Channel.CONFLATED)
        val useDevice = onDevice
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, live)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, Pcm.RATE)
            .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
        fun said(b: Bundle?) {
            val text = b?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
            if (text.isNullOrEmpty()) return
            // The recognizer reads about two seconds behind what is in the pipe.
            val at = ((fed.get() - 2 * Pcm.BYTES_PER_SECOND).coerceAtLeast(start) / Pcm.BYTES_PER_SECOND).toInt()
            synchronized(pieces) { pieces += at to text }
        }
        val rec = withContext(Dispatchers.Main) {
            val r = if (useDevice) android.speech.SpeechRecognizer.createOnDeviceSpeechRecognizer(activity)
            else android.speech.SpeechRecognizer.createSpeechRecognizer(activity)
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
                override fun onPartialResults(partialResults: Bundle?) {
                    partialResults?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { partials.trySend(it) }
                }
                override fun onSegmentResults(segmentResults: Bundle) { said(segmentResults) }
                override fun onEndOfSegmentedSession() { finished.complete(null) }
                override fun onResults(results: Bundle?) { said(results); finished.complete(null) }
                override fun onError(error: Int) {
                    finished.complete(
                        when (error) {
                            android.speech.SpeechRecognizer.ERROR_NO_MATCH, android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> null
                            android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechError.Denied
                            android.speech.SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                            android.speech.SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                                // The language pack comes once over the network; the next recording works offline.
                                if (useDevice) runCatching { r.triggerModelDownload(intent) }
                                SpeechError.Unavailable
                            }
                            android.speech.SpeechRecognizer.ERROR_NETWORK, android.speech.SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                            android.speech.SpeechRecognizer.ERROR_SERVER -> SpeechError.Network
                            else -> SpeechError.Other
                        },
                    )
                }
            })
            r.startListening(intent)
            r
        }
        runCatching { pipe[0].close() }
        return kotlinx.coroutines.coroutineScope {
            val feeder = launch(Dispatchers.IO) { feed(s, start, pipe[1], fed, finished) }
            val shown = onPartial?.let { f -> launch { for (p in partials) f(p) } }
            feeder.join()
            val error = withTimeoutOrNull(if (live) 20_000 else 120_000) { finished.await() }
            shown?.cancel()
            withContext(Dispatchers.Main) { runCatching { rec.cancel() }; rec.destroy() }
            Part(fed.get(), synchronized(pieces) { pieces.toList() }, error)
        }
    }

    /** Writes sound to the pipe until the part is long enough (cut at a pause) or the sound ends. */
    private suspend fun feed(s: Source, start: Long, out: ParcelFileDescriptor, fed: AtomicLong, finished: CompletableDeferred<SpeechError?>) {
        val buf = ByteArray(Pcm.CHUNK)
        try {
            ParcelFileDescriptor.AutoCloseOutputStream(out).use { pipe ->
                RandomAccessFile(s.file, "r").use { file ->
                    file.seek(start)
                    var pos = start
                    while (!finished.isCompleted) {
                        val length = pos - start
                        if (length >= MAX_PART) break
                        val available = s.written.get() - pos
                        if (available < Pcm.CHUNK) {
                            if (s.done) {
                                if (available > 0) {
                                    val n = file.read(buf, 0, available.toInt())
                                    if (n > 0) { pipe.write(buf, 0, n); pos += n; fed.set(pos) }
                                }
                                break
                            }
                            delay(50); continue
                        }
                        val n = file.read(buf, 0, Pcm.CHUNK)
                        if (n <= 0) break
                        pipe.write(buf, 0, n)
                        pos += n
                        fed.set(pos)
                        if (length >= MIN_PART && Pcm.level(buf, n) < QUIET) break
                    }
                }
            }
        } catch (e: java.io.IOException) {
            // The recognizer closed its end: the part is over.
        }
    }

    companion object {
        /** Parts the progress counts (50 s). */
        private const val PART = 50L * Pcm.BYTES_PER_SECOND
        private const val MIN_PART = 40L * Pcm.BYTES_PER_SECOND
        private const val MAX_PART = 55L * Pcm.BYTES_PER_SECOND
        private const val QUIET = 0.25f
    }
}

/** 16 kHz mono 16-bit sound, the form the recognizer reads. */
internal object Pcm {
    const val RATE = 16_000
    const val BYTES_PER_SECOND = RATE * 2L
    /** 100 ms. */
    const val CHUNK = 3_200

    /** Loudness 0..1 of little-endian 16-bit samples, on a decibel scale (-50 dB … 0). */
    fun level(buf: ByteArray, n: Int): Float {
        var sum = 0.0
        var count = 0
        var i = 0
        while (i + 1 < n) {
            val v = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort() / 32768.0
            sum += v * v; count++; i += 2
        }
        if (count == 0) return 0f
        val rms = sqrt(sum / count)
        if (rms <= 0.0) return 0f
        return ((20 * log10(rms) + 50) / 50).toFloat().coerceIn(0f, 1f)
    }
}
