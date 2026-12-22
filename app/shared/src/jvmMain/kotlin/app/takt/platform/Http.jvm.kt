package app.takt.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

// The system proxy settings of the JVM are honoured (offices with a proxy); the certificate is always checked.
private val client by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).proxy(java.net.ProxySelector.getDefault()).build() }

actual val platformHttp: HttpPost = HttpPost { url, headers, body, timeoutMs ->
    withContext(Dispatchers.IO) {
        val b = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofMillis(timeoutMs))
            .POST(HttpRequest.BodyPublishers.ofString(body))
        headers.forEach { (k, v) -> b.header(k, v) }
        val r = client.send(b.build(), HttpResponse.BodyHandlers.ofString())
        HttpReply(r.statusCode(), r.body())
    }
}

actual val platformHttpCall: HttpCall = HttpCall { method, url, headers, body, timeoutMs ->
    withContext(Dispatchers.IO) {
        val b = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofMillis(timeoutMs))
            .method(method, if (body == null) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofByteArray(body))
        headers.forEach { (k, v) -> b.header(k, v) }
        val r = client.send(b.build(), HttpResponse.BodyHandlers.ofByteArray())
        HttpResult(r.statusCode(), r.body() ?: ByteArray(0), r.headers().map().mapNotNull { (k, v) -> v.firstOrNull()?.let { k.lowercase() to it } }.toMap())
    }
}
