package app.takt

import android.Manifest
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import app.takt.data.createPlatformStorage
import app.takt.domain.contracts.AlertPresenter
import app.takt.domain.contracts.Availability
import app.takt.domain.contracts.PickKind
import app.takt.domain.contracts.PickedFile
import app.takt.domain.contracts.PlatformFiles
import app.takt.domain.contracts.SpeechError
import app.takt.domain.contracts.SpeechEvent
import app.takt.domain.contracts.SpeechRecognizer
import app.takt.platform.NoOcr
import app.takt.platform.PlatformServices
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

/**
 * Android adapters. The launchers are registered in the constructor, so create it in `onCreate`
 * before the activity is started.
 */
class AndroidPlatform(private val activity: ComponentActivity) {
    private var pending: CompletableDeferred<Any?>? = null
    private var cameraUri: Uri? = null

    private fun <I, O> register(contract: androidx.activity.result.contract.ActivityResultContract<I, O>): ActivityResultLauncher<I> =
        activity.registerForActivityResult(contract) { pending?.complete(it); pending = null }

    private val permission = register(ActivityResultContracts.RequestPermission())
    private val pickOneMedia = register(ActivityResultContracts.PickVisualMedia())
    private val pickManyMedia = register(ActivityResultContracts.PickMultipleVisualMedia(20))
    private val openDoc = register(ActivityResultContracts.OpenDocument())
    private val createIcs = register(ActivityResultContracts.CreateDocument("text/calendar"))
    private val createJson = register(ActivityResultContracts.CreateDocument("application/json"))
    private val chooser = register(ActivityResultContracts.StartActivityForResult())

    private suspend fun <I> launch(l: ActivityResultLauncher<I>, input: I): Any? {
        pending?.cancel()
        val d = CompletableDeferred<Any?>()
        pending = d
        try {
            l.launch(input)
        } catch (e: ActivityNotFoundException) {
            pending = null
            return null
        }
        return d.await()
    }

    suspend fun requestMicrophone(): Boolean {
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return true
        return launch(permission, Manifest.permission.RECORD_AUDIO) == true
    }

    val hasCamera: Boolean get() = activity.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    val files = object : PlatformFiles {
        override suspend fun pick(kind: PickKind, multiple: Boolean): List<PickedFile> {
            val uris: List<Uri> = when (kind) {
                PickKind.PhotosAndVideos ->
                    @Suppress("UNCHECKED_CAST")
                    (launch(pickManyMedia, PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) as? List<Uri>).orEmpty()
                PickKind.StickerImage ->
                    listOfNotNull(launch(pickOneMedia, PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) as? Uri)
                PickKind.Calendar ->
                    listOfNotNull(launch(openDoc, arrayOf("text/calendar", "text/x-vcalendar", "application/octet-stream", "text/plain")) as? Uri)
                PickKind.Photo -> listOfNotNull(pickPhotoOrCamera())
                PickKind.Audio -> listOfNotNull(launch(openDoc, arrayOf("audio/*")) as? Uri)
                PickKind.Backup -> listOfNotNull(launch(openDoc, arrayOf("application/json", "application/octet-stream", "text/plain")) as? Uri)
            }
            return withContext(Dispatchers.IO) { uris.mapNotNull(::read) }
        }

        override suspend fun save(suggestedName: String, mime: String, bytes: ByteArray): Boolean {
            val uri = launch(if (mime == "application/json") createJson else createIcs, suggestedName) as? Uri ?: return false
            return withContext(Dispatchers.IO) {
                runCatching { activity.contentResolver.openOutputStream(uri)!!.use { it.write(bytes) } }.isSuccess
            }
        }

        override suspend fun open(name: String, mime: String, bytes: ByteArray) {
            val uri = withContext(Dispatchers.IO) {
                val dir = File(activity.cacheDir, "open").apply { mkdirs() }
                val f = File(dir, name.replace(Regex("[\\\\/:*?\"<>|]"), "_")).apply { writeBytes(bytes) }
                FileProvider.getUriForFile(activity, activity.packageName + ".files", f)
            }
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            runCatching { activity.startActivity(Intent.createChooser(intent, name)) }
        }

        override fun openUrl(url: String) {
            if (!url.startsWith("https://") && !url.startsWith("http://")) return
            runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        }
    }

    /** One system choice: the gallery, or the camera when the device has one. */
    private suspend fun pickPhotoOrCamera(): Uri? {
        val get = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        val extras = mutableListOf<Intent>()
        if (hasCamera) {
            val dir = File(activity.cacheDir, "camera").apply { mkdirs() }
            val uri = FileProvider.getUriForFile(activity, activity.packageName + ".files", File(dir, "note.jpg"))
            cameraUri = uri
            extras += Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val intent = Intent.createChooser(get, "Фото заметки").putExtra(Intent.EXTRA_INITIAL_INTENTS, extras.toTypedArray())
        val result = launch(chooser, intent) as? androidx.activity.result.ActivityResult ?: return null
        if (result.resultCode != android.app.Activity.RESULT_OK) return null
        return result.data?.data ?: cameraUri?.takeIf { u -> runCatching { activity.contentResolver.openInputStream(u)?.use { it.read() >= 0 } }.getOrNull() == true }
    }

    private fun read(uri: Uri): PickedFile? = runCatching {
        val r = activity.contentResolver
        var name = uri.lastPathSegment ?: "file"
        r.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) name = c.getString(0) ?: name }
        val mime = r.getType(uri) ?: app.takt.platform.mimeFromName(name)
        PickedFile(name, mime, r.openInputStream(uri)!!.use { it.readBytes() })
    }.getOrNull()

    /** Native Android dialog: the main action on the right, the safe one is the default. */
    val alert = object : AlertPresenter {
        override suspend fun confirm(title: String, text: String, confirmLabel: String, safeLabel: String): Boolean =
            suspendCancellableCoroutine { cont ->
                val dlg = AlertDialog.Builder(activity)
                    .setTitle(title).setMessage(text)
                    .setPositiveButton(confirmLabel) { _, _ -> if (cont.isActive) cont.resume(true) }
                    .setNegativeButton(safeLabel) { _, _ -> if (cont.isActive) cont.resume(false) }
                    .setOnCancelListener { if (cont.isActive) cont.resume(false) }
                    .show()
                dlg.getButton(AlertDialog.BUTTON_NEGATIVE)?.requestFocus()
                cont.invokeOnCancellation { dlg.dismiss() }
            }

        override suspend fun choose(title: String, text: String, primary: String, secondary: String, cancel: String): Int? =
            suspendCancellableCoroutine { cont ->
                // A list keeps long labels readable; the safe way out is first.
                val dlg = AlertDialog.Builder(activity)
                    .setTitle(title).setMessage(text)
                    .setPositiveButton(primary) { _, _ -> if (cont.isActive) cont.resume(0) }
                    .setNeutralButton(secondary) { _, _ -> if (cont.isActive) cont.resume(1) }
                    .setNegativeButton(cancel) { _, _ -> if (cont.isActive) cont.resume(null) }
                    .setOnCancelListener { if (cont.isActive) cont.resume(null) }
                    .show()
                dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus()
                cont.invokeOnCancellation { dlg.dismiss() }
            }
    }

    val speech = AndroidSpeech(activity, ::requestMicrophone)
    val meeting = AndroidMeeting(activity, ::requestMicrophone)
    val inbox = AndroidInbox()

    /** A shared or opened file or text (Telegram voice note, Voice Recorder file, invitation .ics). */
    fun receive(intent: Intent?) {
        intent ?: return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            Intent.ACTION_VIEW -> intent.data
            else -> null
        }
        if (uri != null) {
            Thread {
                val f = read(uri) ?: return@Thread
                // A voice note may come without an extension: the type tells what it is.
                val name = if ('.' in f.name) f.name else f.name + "." + when {
                    f.mime.contains("ogg") || f.mime.contains("opus") -> "ogg"
                    f.mime.contains("mpeg") -> "mp3"
                    f.mime.contains("wav") -> "wav"
                    f.mime.contains("calendar") -> "ics"
                    else -> "m4a"
                }
                activity.runOnUiThread { inbox.file(name, f.bytes) }
            }.start()
        } else if (intent.action == Intent.ACTION_SEND) {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }?.let { inbox.text(it) }
        }
        intent.action = null
    }

    fun services(): PlatformServices = PlatformServices(
        storage = createPlatformStorage(),
        systemLanguage = java.util.Locale.getDefault().toLanguageTag(),
        speech = speech,
        ocr = NoOcr(
            "На Android распознавание русского текста недоступно: встроенный модуль распознавания не знает кириллицу. " +
                "Введи текст со снимка вручную — фото останется рядом для сверки.",
        ),
        files = files,
        nativeAlert = alert,
        hasCamera = hasCamera,
        sound = AndroidSound,
        secrets = AndroidSecrets(activity.applicationContext),
        deviceName = (android.os.Build.MANUFACTURER.replaceFirstChar { it.uppercase() } + " " + android.os.Build.MODEL).take(60),
        platformId = "android",
        meeting = meeting,
        player = AndroidPlayer(activity),
        screenAwake = { on ->
            activity.runOnUiThread {
                if (on) activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        },
        inbox = inbox,
    )
}

/** Speech through the system recognizer, ru-RU; on-device where Android offers it (API 31+). */
class AndroidSpeech(private val activity: ComponentActivity, private val askPermission: suspend () -> Boolean) : SpeechRecognizer {
    private var current: android.speech.SpeechRecognizer? = null
    private val onDevice: Boolean
        get() = Build.VERSION.SDK_INT >= 31 && android.speech.SpeechRecognizer.isOnDeviceRecognitionAvailable(activity)

    override val sendsAudioOffDevice: Boolean get() = !onDevice

    override fun availability(): Availability =
        if (onDevice || android.speech.SpeechRecognizer.isRecognitionAvailable(activity)) Availability.Available
        else Availability.Unavailable("На этом устройстве нет службы распознавания речи. Введи фразу в поле.")

    override fun listen(locale: String): Flow<SpeechEvent> = callbackFlow {
        if (!askPermission()) {
            trySend(SpeechEvent.Failed(SpeechError.Denied)); close(); return@callbackFlow
        }
        val rec = if (onDevice && Build.VERSION.SDK_INT >= 31) android.speech.SpeechRecognizer.createOnDeviceSpeechRecognizer(activity)
        else android.speech.SpeechRecognizer.createSpeechRecognizer(activity)
        current = rec
        rec.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { trySend(SpeechEvent.Listening) }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { trySend(SpeechEvent.Partial(it)) }
            }
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (text.isNullOrBlank()) trySend(SpeechEvent.Failed(SpeechError.NoSpeech)) else trySend(SpeechEvent.Final(text))
                close()
            }
            override fun onError(error: Int) {
                val e = when (error) {
                    android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechError.Denied
                    android.speech.SpeechRecognizer.ERROR_NO_MATCH, android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> SpeechError.NoSpeech
                    android.speech.SpeechRecognizer.ERROR_NETWORK, android.speech.SpeechRecognizer.ERROR_NETWORK_TIMEOUT, android.speech.SpeechRecognizer.ERROR_SERVER -> SpeechError.Network
                    android.speech.SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, android.speech.SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> SpeechError.Unavailable
                    else -> SpeechError.Other
                }
                trySend(SpeechEvent.Failed(e)); close()
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        rec.startListening(intent)
        awaitClose { rec.cancel(); rec.destroy(); if (current === rec) current = null }
    }.flowOn(Dispatchers.Main)

    override fun stop() { current?.stopListening() }
}

/** A static AudioTrack per sound with the «sonification» usage: quiet UI sounds that follow the system volume. */
object AndroidSound : app.takt.platform.SoundPlayer {
    private val tracks = HashMap<String, android.media.AudioTrack>()
    override fun play(name: String, wav: ByteArray) {
        runCatching {
            val track = tracks.getOrPut(name) {
                val pcm = wav.copyOfRange(44, wav.size)
                android.media.AudioTrack.Builder()
                    .setAudioAttributes(
                        android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                    )
                    .setAudioFormat(
                        android.media.AudioFormat.Builder().setSampleRate(app.takt.platform.SoundSynth.RATE)
                            .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).build(),
                    )
                    .setTransferMode(android.media.AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(pcm.size).build()
                    .also { it.write(pcm, 0, pcm.size); it.setVolume(0.6f) }
            }
            track.stop()
            track.reloadStaticData()
            track.play()
        }
    }
}

/** Files and text from other apps; what comes before the app listens waits for it. */
class AndroidInbox : app.takt.platform.Inbox {
    private var onText: ((String) -> Unit)? = null
    private var onFile: ((String, ByteArray) -> Unit)? = null
    private val texts = mutableListOf<String>()
    private val files = mutableListOf<Pair<String, ByteArray>>()

    override fun listen(onText: (String) -> Unit) {
        this.onText = onText
        texts.toList().also { texts.clear() }.forEach(onText)
    }

    override fun listenFiles(onFile: (String, ByteArray) -> Unit) {
        this.onFile = onFile
        files.toList().also { files.clear() }.forEach { onFile(it.first, it.second) }
    }

    fun text(t: String) { onText?.invoke(t) ?: texts.add(t) }
    fun file(name: String, bytes: ByteArray) { onFile?.invoke(name, bytes) ?: files.add(name to bytes) }
}
