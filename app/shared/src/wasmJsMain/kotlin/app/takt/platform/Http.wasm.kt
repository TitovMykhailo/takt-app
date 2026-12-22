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

/**
 * fetch() with any method; bodies cross the boundary as base64 text. Resolves to "<status>\n<headers json>\n<base64>",
 * status 0 when the request did not reach the server.
 */
private fun fetchBytes(method: String, url: String, headersJson: String, body64: String?): Promise<JsString> = js("""
    (function () {
        var init = { method: method, headers: JSON.parse(headersJson), cache: 'no-store' };
        if (body64 !== null) {
            var bin = atob(body64), arr = new Uint8Array(bin.length);
            for (var i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i);
            init.body = arr;
        }
        return fetch(url, init).then(function (r) {
            var h = {};
            r.headers.forEach(function (v, k) { h[k.toLowerCase()] = v; });
            return r.arrayBuffer().then(function (b) {
                var u = new Uint8Array(b), s = '';
                for (var i = 0; i < u.length; i += 0x8000) s += String.fromCharCode.apply(null, u.subarray(i, i + 0x8000));
                return r.status + '\n' + JSON.stringify(h) + '\n' + btoa(s);
            });
        }).catch(function (e) { return '0\n{}\n'; });
    })()
""")

@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
actual val platformHttpCall: HttpCall = HttpCall { method, url, headers, body, timeoutMs ->
    val json = headers.entries.joinToString(",", "{", "}") { (k, v) -> "\"" + esc(k) + "\":\"" + esc(v) + "\"" }
    val b64 = body?.let { kotlin.io.encoding.Base64.encode(it) }
    val text = withTimeout(timeoutMs) { fetchBytes(method, url, json, b64).await<JsString>().toString() }
    val status = text.substringBefore('\n').toIntOrNull() ?: 0
    if (status == 0) throw IllegalStateException("network")
    val rest = text.substringAfter('\n')
    val headersOut = runCatching {
        kotlinx.serialization.json.Json.parseToJsonElement(rest.substringBefore('\n')).let { e ->
            (e as kotlinx.serialization.json.JsonObject).mapValues { (_, v) -> (v as kotlinx.serialization.json.JsonPrimitive).content }
        }
    }.getOrDefault(emptyMap())
    HttpResult(status, kotlin.io.encoding.Base64.decode(rest.substringAfter('\n')), headersOut)
}
