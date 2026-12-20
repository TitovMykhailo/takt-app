package app.takt.platform

import kotlinx.coroutines.await
import kotlinx.coroutines.withTimeout
import kotlin.js.Promise

/** fetch(); resolves to "<status>\n<body>" so no object crosses the boundary. Status 0 for a network or CORS error. */
private fun fetchText(url: String, headersJson: String, body: String): Promise<JsString> = js("""
    fetch(url, { method: 'POST', headers: JSON.parse(headersJson), body: body })
        .then(r => r.text().then(t => r.status + '\n' + t))
        .catch(e => '0\n' + String(e))
""")

actual val platformHttp: HttpPost = HttpPost { url, headers, body, timeoutMs ->
    val json = headers.entries.joinToString(",", "{", "}") { (k, v) -> "\"" + esc(k) + "\":\"" + esc(v) + "\"" }
    val text = withTimeout(timeoutMs) { fetchText(url, json, body).await<JsString>().toString() }
    HttpReply(text.substringBefore('\n').toIntOrNull() ?: 0, text.substringAfter('\n'))
}

private fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
