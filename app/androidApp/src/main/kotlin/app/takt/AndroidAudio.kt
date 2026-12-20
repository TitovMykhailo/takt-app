package app.takt

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import app.takt.domain.text.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Any sound file Android reads (m4a, mp3, wav, ogg/opus, aac) to 16 kHz mono PCM. */
internal object Decode {
    fun toPcm(bytes: ByteArray, name: String, dir: File, out: File): Boolean {
        val ext = name.substringAfterLast('.', "m4a").lowercase().take(5)
        val src = File(dir, "in-${System.nanoTime()}.$ext")
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            src.writeBytes(bytes)
            extractor.setDataSource(src.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return false
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(format, null, null, 0)
            c.start()
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var written = 0L
            FileOutputStream(out).buffered(1 shl 16).use { sink ->
                var resampler = Resampler(rate, sink)
                while (true) {
                    if (!inputDone) {
                        val i = c.dequeueInputBuffer(10_000)
                        if (i >= 0) {
                            val buf = c.getInputBuffer(i)!!
                            val n = extractor.readSampleData(buf, 0)
                            if (n < 0) {
                                c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true
                            } else {
                                c.queueInputBuffer(i, 0, n, extractor.sampleTime, 0); extractor.advance()
                            }
                        }
                    }
                    val o = c.dequeueOutputBuffer(info, 10_000)
                    when {
                        o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val f = c.outputFormat
                            rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            resampler = Resampler(rate, sink)
                        }
                        o >= 0 -> {
                            if (info.size > 0) {
                                val buf = c.getOutputBuffer(o)!!
                                buf.position(info.offset); buf.limit(info.offset + info.size)
                                val shorts = buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                val frames = shorts.remaining() / channels.coerceAtLeast(1)
                                val mono = ShortArray(frames)
                                for (f in 0 until frames) {
                                    var sum = 0
                                    for (ch in 0 until channels) sum += shorts.get(f * channels + ch)
                                    mono[f] = (sum / channels).toShort()
                                }
                                written += resampler.feed(mono, frames)
                            }
                            c.releaseOutputBuffer(o, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                        }
                    }
                }
            }
            written > 0
        } catch (e: Exception) {
            false
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
            src.delete()
        }
    }

    /** Linear resampling to 16 kHz, buffer after buffer. */
    private class Resampler(from: Int, private val out: OutputStream) {
        private val step = from.toDouble() / Pcm.RATE
        private var t = 0.0
        private var prev: Short = 0
        private val bytes = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)

        /** Bytes written. */
        fun feed(mono: ShortArray, n: Int): Long {
            if (n == 0) return 0
            var count = 0L
            while (t < n - 1) {
                val i = kotlin.math.floor(t).toInt()
                val frac = t - i
                val a = if (i < 0) prev.toInt() else mono[i].toInt()
                val b = mono[i + 1].toInt()
                bytes.putShort((a + (b - a) * frac).toInt().toShort())
                if (!bytes.hasRemaining()) { out.write(bytes.array(), 0, bytes.position()); count += bytes.position(); bytes.clear() }
                t += step
            }
            if (bytes.position() > 0) { out.write(bytes.array(), 0, bytes.position()); count += bytes.position(); bytes.clear() }
            t -= n
            prev = mono[n - 1]
            return count
        }
    }
}

/** 16 kHz mono PCM to AAC in m4a, about 4 KB a second. */
internal object Aac {
    fun encode(pcm: File, m4a: File): ByteArray? {
        if (pcm.length() == 0L) return null
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, Pcm.RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 32_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        var muxer: MediaMuxer? = null
        return try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val mux = MediaMuxer(m4a.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mux
            var track = -1
            val info = MediaCodec.BufferInfo()
            val chunk = ByteArray(8_192)
            var read = 0L
            var inputDone = false
            FileInputStream(pcm).use { input ->
                while (true) {
                    if (!inputDone) {
                        val i = codec.dequeueInputBuffer(10_000)
                        if (i >= 0) {
                            val buf = codec.getInputBuffer(i)!!
                            val n = input.read(chunk, 0, minOf(chunk.size, buf.capacity()))
                            val time = read * 1_000_000L / Pcm.BYTES_PER_SECOND
                            if (n <= 0) {
                                codec.queueInputBuffer(i, 0, 0, time, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true
                            } else {
                                buf.clear(); buf.put(chunk, 0, n)
                                codec.queueInputBuffer(i, 0, n, time, 0)
                                read += n
                            }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = mux.addTrack(codec.outputFormat); mux.start() }
                        o >= 0 -> {
                            val buf = codec.getOutputBuffer(o)!!
                            if (info.size > 0 && track >= 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                buf.position(info.offset); buf.limit(info.offset + info.size)
                                mux.writeSampleData(track, buf, info)
                            }
                            codec.releaseOutputBuffer(o, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                        }
                    }
                }
            }
            mux.stop()
            m4a.readBytes()
        } catch (e: Exception) {
            null
        } finally {
            runCatching { codec.stop() }
            codec.release()
            runCatching { muxer?.release() }
            m4a.delete()
        }
    }
}

/** The meeting player: MediaPlayer over a file in the cache, speed through PlaybackParams. */
class AndroidPlayer(private val context: Context) : app.takt.domain.contracts.SoundPlayer {
    private var player: MediaPlayer? = null
    private var file: File? = null

    override suspend fun load(bytes: ByteArray, name: String): Double? = withContext(Dispatchers.IO) {
        close()
        val ext = name.substringAfterLast('.', "m4a").lowercase().take(5)
        val f = File(context.cacheDir, "play-${System.nanoTime()}.$ext").apply { writeBytes(bytes) }
        file = f
        runCatching {
            val p = MediaPlayer()
            p.setDataSource(f.absolutePath)
            p.prepare()
            player = p
            p.duration / 1000.0
        }.getOrNull()
    }

    override fun play(fromSecond: Double, rate: Float) {
        val p = player ?: return
        runCatching {
            p.seekTo((fromSecond * 1000).toLong(), MediaPlayer.SEEK_CLOSEST)
            p.playbackParams = PlaybackParams().setSpeed(rate)
            if (!p.isPlaying) p.start()
        }
    }

    override fun pause() { runCatching { player?.pause() } }
    override fun position(): Double = runCatching { (player?.currentPosition ?: 0) / 1000.0 }.getOrDefault(0.0)
    override fun isPlaying(): Boolean = runCatching { player?.isPlaying == true }.getOrDefault(false)

    override fun close() {
        runCatching { player?.release() }
        player = null
        file?.delete()
        file = null
    }
}

/**
 * Keeps the microphone working while the screen is off or another app is open: Android silences it for apps
 * in the background without a foreground service of the «microphone» type.
 */
class RecordingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, tr("Запись встречи"), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_recording)
            .setContentTitle(tr("Идёт запись встречи"))
            .setContentText(tr("Звук и текст остаются на телефоне."))
            .setOngoing(true)
            .setContentIntent(open)
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(1, n)
        }.onFailure { stopSelf() }
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "recording"
        fun start(c: Context) { runCatching { ContextCompat.startForegroundService(c, Intent(c, RecordingService::class.java)) } }
        fun stop(c: Context) { runCatching { c.stopService(Intent(c, RecordingService::class.java)) } }
    }
}
