package app.takt.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

actual val platformHttp: HttpPost = HttpPost { url, headers, body, timeoutMs ->
    withContext(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 10_000
            c.readTimeout = timeoutMs.toInt()
            c.doOutput = true
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(body.encodeToByteArray()) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() } ?: ""
            HttpReply(code, text)
        } finally {
            c.disconnect()
        }
    }
}

actual val platformHttpCall: HttpCall = HttpCall { method, url, headers, body, timeoutMs ->
    withContext(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 10_000
            c.readTimeout = timeoutMs.toInt()
            c.useCaches = false
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (body != null) {
                c.doOutput = true
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
            }
            val code = c.responseCode
            val bytes = (if (code in 200..399) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
            HttpResult(code, bytes, c.headerFields.mapNotNull { (k, v) -> if (k == null) null else v.firstOrNull()?.let { k.lowercase() to it } }.toMap())
        } finally {
            c.disconnect()
        }
    }
}
