package app.takt.platform

/** Status and body of an HTTP reply; [code] 0 means the request did not reach the server. */
class HttpReply(val code: Int, val body: String)

/** Sends a JSON POST and returns the reply. Used only by the cloud model layer; throws on network errors. */
fun interface HttpPost {
    suspend fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Long): HttpReply
}

/** The platform's HTTP client (java.net on JVM and Android, NSURLSession on iOS, fetch in the browser). */
expect val platformHttp: HttpPost

/** A full HTTP reply: status, body bytes and headers (names in lower case). */
class HttpResult(val status: Int, val body: ByteArray, val headers: Map<String, String>) {
    fun text(): String = body.decodeToString()
}

/**
 * Any method with any body, for the Takt server (sync of files, accounts). Throws when the request did not reach
 * the server (no network, DNS, TLS, timeout); the certificate is always checked by the system.
 */
fun interface HttpCall {
    suspend fun call(method: String, url: String, headers: Map<String, String>, body: ByteArray?, timeoutMs: Long): HttpResult
}

expect val platformHttpCall: HttpCall
