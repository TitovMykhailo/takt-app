@file:OptIn(ExperimentalWasmJsInterop::class)

package app.takt.platform

import app.takt.domain.text.tr
import app.takt.data.createPlatformStorage
import app.takt.domain.contracts.Availability
import app.takt.domain.contracts.OcrEvent
import app.takt.domain.contracts.PickKind
import app.takt.domain.contracts.PickedFile
import app.takt.domain.contracts.PlatformFiles
import app.takt.domain.contracts.SpeechError
import app.takt.domain.contracts.SpeechEvent
import app.takt.domain.contracts.SpeechRecognizer
import app.takt.domain.contracts.TextRecognizer
import kotlinx.coroutines.await
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import org.khronos.webgl.Int8Array
import org.khronos.webgl.get
import org.khronos.webgl.set
import kotlin.js.Promise

/** Services of the web app. */
fun webServices(): PlatformServices = PlatformServices(
    storage = createPlatformStorage(),
    speech = WebSpeech(),
    ocr = WebOcr(),
    files = WebFiles,
    systemLanguage = kotlinx.browser.window.navigator.language,
    secrets = WebSecrets,
    deviceName = "Браузер",
    platformId = "web",
    hasCamera = !finePointer(),
    sound = WebSound,
    keyboardFirst = finePointer(),
)

fun finePointer(): Boolean = js("window.matchMedia('(pointer: fine)').matches")
fun prefersReducedMotion(): Boolean = js("window.matchMedia('(prefers-reduced-motion: reduce)').matches")
fun prefersMoreContrast(): Boolean = js("window.matchMedia('(prefers-contrast: more)').matches")
fun demoRequested(): Boolean = js("new URLSearchParams(window.location.search).has('demo')")

internal fun ByteArray.toInt8Array(): Int8Array {
    val a = Int8Array(size)
    for (i in indices) a[i] = this[i]
    return a
}

internal fun Int8Array.toByteArray(): ByteArray = ByteArray(length) { this[it] }

// ---------- speech: Web Speech API ----------

private fun speechSupported(): Boolean = js("!!(window.SpeechRecognition || window.webkitSpeechRecognition)")

private fun speechStart(locale: String, onPartial: (String) -> Unit, onFinal: (String) -> Unit, onError: (String) -> Unit, onEnd: () -> Unit): JsAny = js("""
  (() => {
    const C = window.SpeechRecognition || window.webkitSpeechRecognition;
    const r = new C();
    r.lang = locale; r.interimResults = true; r.continuous = false; r.maxAlternatives = 1;
    let fin = '';
    r.onresult = (e) => {
      let interim = '';
      for (let i = e.resultIndex; i < e.results.length; i++) {
        const t = e.results[i][0].transcript;
        if (e.results[i].isFinal) fin += t; else interim += t;
      }
      if (interim) onPartial((fin + interim).trim());
    };
    r.onerror = (e) => onError(String(e.error));
    r.onend = () => { if (fin.trim()) onFinal(fin.trim()); onEnd(); };
    r.start();
    return r;
  })()
""")

private fun speechStop(r: JsAny): Unit = js("r.stop()")
private fun speechAbort(r: JsAny): Unit = js("r.abort()")

/**
 * Web Speech API. Chrome and Safari may send the audio to their speech service, so the screen warns about it
 * ([sendsAudioOffDevice]); the phrase can always be typed instead.
 */
class WebSpeech : SpeechRecognizer {
    private var current: JsAny? = null
    override val sendsAudioOffDevice = true

    override fun availability(): Availability =
        if (speechSupported()) Availability.Available
        else Availability.Unavailable(tr("Этот браузер не поддерживает запись речи. Введи фразу в поле или открой Такт в Chrome, Edge или Safari."))

    override fun listen(locale: String): Flow<SpeechEvent> = callbackFlow {
        var gotError = false
        val r = try {
            speechStart(
                locale,
                onPartial = { trySend(SpeechEvent.Partial(it)) },
                onFinal = { trySend(SpeechEvent.Final(it)) },
                onError = { code ->
                    gotError = true
                    trySend(
                        SpeechEvent.Failed(
                            when (code) {
                                "not-allowed", "service-not-allowed" -> SpeechError.Denied
                                "no-speech" -> SpeechError.NoSpeech
                                "network" -> SpeechError.Network
                                "language-not-supported", "audio-capture" -> SpeechError.Unavailable
                                "aborted" -> SpeechError.Other
                                else -> SpeechError.Other
                            },
                        ),
                    )
                },
                onEnd = { close() },
            )
        } catch (e: Throwable) {
            trySend(SpeechEvent.Failed(SpeechError.Unavailable)); close(); return@callbackFlow
        }
        current = r
        trySend(SpeechEvent.Listening)
        awaitClose { runCatching { speechAbort(r) }; if (current === r) current = null }
    }

    override fun stop() { current?.let { runCatching { speechStop(it) } } }
}

// ---------- files ----------

private fun pickFiles(accept: String, multiple: Boolean, capture: Boolean): Promise<JsArray<JsAny>> = js("""
  new Promise((resolve) => {
    const i = document.createElement('input');
    i.type = 'file'; i.accept = accept; i.multiple = multiple; i.style.display = 'none';
    document.body.appendChild(i);
    i.addEventListener('cancel', () => { i.remove(); resolve([]); });
    i.onchange = async () => {
      const out = [];
      for (const f of i.files) out.push({ name: f.name, type: f.type, data: new Int8Array(await f.arrayBuffer()) });
      i.remove();
      resolve(out);
    };
    i.click();
  })
""")

private fun fileName(o: JsAny): String = js("o.name")
private fun fileType(o: JsAny): String = js("o.type")
private fun fileData(o: JsAny): Int8Array = js("o.data")

private fun download(name: String, mime: String, data: Int8Array): Unit = js("""
  (() => {
    const url = URL.createObjectURL(new Blob([data], { type: mime }));
    const a = document.createElement('a');
    a.href = url; a.download = name; document.body.appendChild(a); a.click(); a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 60000);
  })()
""")

private fun openBlob(mime: String, data: Int8Array): Unit = js("""
  (() => {
    const url = URL.createObjectURL(new Blob([data], { type: mime }));
    window.open(url, '_blank', 'noopener');
    setTimeout(() => URL.revokeObjectURL(url), 600000);
  })()
""")

private fun openLink(url: String): Unit = js("window.open(url, '_blank', 'noopener,noreferrer')")

object WebFiles : PlatformFiles {
    override suspend fun pick(kind: PickKind, multiple: Boolean): List<PickedFile> {
        val accept = when (kind) {
            PickKind.Photo -> "image/*"
            PickKind.PhotosAndVideos -> "image/png,image/jpeg,image/webp,image/gif,video/mp4,video/webm,video/ogg,video/quicktime"
            PickKind.StickerImage -> "image/png,image/jpeg,image/webp"
            PickKind.Calendar -> ".ics,text/calendar"
            PickKind.Audio -> "audio/*"
            PickKind.Backup -> ".json,application/json"
        }
        val arr = pickFiles(accept, multiple, kind == PickKind.Photo).await<JsArray<JsAny>>()
        return (0 until arr.length).mapNotNull { arr[it] }.map { o ->
            val name = fileName(o)
            PickedFile(name, fileType(o).ifBlank { mimeFromName(name) }, fileData(o).toByteArray())
        }
    }

    override suspend fun save(suggestedName: String, mime: String, bytes: ByteArray): Boolean {
        download(suggestedName, mime, bytes.toInt8Array())
        return true
    }

    override suspend fun open(name: String, mime: String, bytes: ByteArray) = openBlob(mime, bytes.toInt8Array())

    override fun openUrl(url: String) {
        if (url.startsWith("https://") || url.startsWith("http://")) openLink(url)
    }
}

// ---------- OCR: Tesseract.js, loaded on demand as in the prototype ----------

private fun ocrRun(data: Int8Array, mime: String, onProgress: (Int) -> Unit): Promise<JsString> = js("""
  (async () => {
    if (!window.Tesseract) await new Promise((ok, bad) => {
      const s = document.createElement('script');
      s.src = 'https://cdn.jsdelivr.net/npm/tesseract.js@5.1.1/dist/tesseract.min.js';
      // The exact file of the npm release: a changed copy on the CDN is refused by the browser.
      s.integrity = 'sha384-GJqSu7vueQ9qN0E9yLPb3Wtpd7OrgK8KmYzC8T1IysG1bcvxvIO4qtYR/D3A991F';
      s.crossOrigin = 'anonymous';
      s.onload = ok; s.onerror = bad; document.head.appendChild(s);
    });
    const r = await Tesseract.recognize(new Blob([data], { type: mime }), 'rus', {
      logger: (x) => { if (x.status === 'recognizing text') onProgress(Math.round(x.progress * 100)); }
    });
    return r.data.text;
  })()
""")

class WebOcr : TextRecognizer {
    override val privacyNote get() = tr("Для распознавания загружается модуль Tesseract.js и русский словарь из сети (jsDelivr). Сам снимок обрабатывается в браузере и никуда не отправляется.")
    override fun availability(): Availability = Availability.Available

    override fun recognize(image: ByteArray, mime: String): Flow<OcrEvent> = callbackFlow {
        trySend(OcrEvent.Progress(0f, tr("Загружаю модуль распознавания…")))
        launch {
            try {
                val text = ocrRun(image.toInt8Array(), mime) { p -> trySend(OcrEvent.Progress(p / 100f, tr("Распознано {0} %", p))) }.await<JsString>().toString()
                trySend(OcrEvent.Done(text))
            } catch (e: Throwable) {
                trySend(OcrEvent.Failed(tr("Не удалось загрузить или запустить распознавание. Можно перепечатать текст вручную.")))
            }
            close()
        }
        awaitClose { }
    }
}

// ---------- browser history ----------

private fun pushHistory(key: String): Unit = js("history.pushState({ takt: key }, '', '#' + key)")
private fun onPopState(handler: () -> Unit): Unit = js("window.addEventListener('popstate', () => handler())")

/** Mirrors child screens in the browser history, so the browser's Back closes them. */
fun bindHistory(nav: app.takt.ui.nav.Navigator, back: () -> Unit) {
    nav.onPush = { pushHistory(it.key) }
    onPopState { if (nav.canPop) back() }
}
