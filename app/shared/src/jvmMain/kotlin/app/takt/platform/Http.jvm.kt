package app.takt.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

private val client by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build() }

actual val platformHttp: HttpPost = HttpPost { url, headers, body, timeoutMs ->
    withContext(Dispatchers.IO) {
        val b = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofMillis(timeoutMs))
            .POST(HttpRequest.BodyPublishers.ofString(body))
        headers.forEach { (k, v) -> b.header(k, v) }
        val r = client.send(b.build(), HttpResponse.BodyHandlers.ofString())
        HttpReply(r.statusCode(), r.body())
    }
}
