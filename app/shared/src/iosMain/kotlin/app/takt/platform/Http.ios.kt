package app.takt.platform

import app.takt.data.toByteArray
import app.takt.data.toNSData
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.setHTTPBody
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

actual val platformHttp: HttpPost = HttpPost { url, headers, body, timeoutMs ->
    suspendCancellableCoroutine { c ->
        val request = NSMutableURLRequest.requestWithURL(NSURL.URLWithString(url)!!)
        request.setHTTPMethod("POST")
        request.setTimeoutInterval(timeoutMs / 1000.0)
        headers.forEach { (k, v) -> request.setValue(v, forHTTPHeaderField = k) }
        request.setHTTPBody(body.encodeToByteArray().toNSData())
        val task = NSURLSession.sharedSession.dataTaskWithRequest(request) { data, response, error ->
            if (!c.isActive) return@dataTaskWithRequest
            if (error != null) c.resumeWithException(IllegalStateException(error.localizedDescription))
            else c.resume(HttpReply((response as? NSHTTPURLResponse)?.statusCode?.toInt() ?: 0, data?.toByteArray()?.decodeToString() ?: ""))
        }
        c.invokeOnCancellation { task.cancel() }
        task.resume()
    }
}

actual val platformHttpCall: HttpCall = HttpCall { method, url, headers, body, timeoutMs ->
    suspendCancellableCoroutine { c ->
        val request = NSMutableURLRequest.requestWithURL(NSURL.URLWithString(url)!!)
        request.setHTTPMethod(method)
        request.setTimeoutInterval(timeoutMs / 1000.0)
        request.setCachePolicy(platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData)
        headers.forEach { (k, v) -> request.setValue(v, forHTTPHeaderField = k) }
        if (body != null) request.setHTTPBody(body.toNSData())
        val task = NSURLSession.sharedSession.dataTaskWithRequest(request) { data, response, error ->
            if (!c.isActive) return@dataTaskWithRequest
            if (error != null) {
                c.resumeWithException(IllegalStateException(error.localizedDescription))
            } else {
                val r = response as? NSHTTPURLResponse
                val h = r?.allHeaderFields?.entries?.associate { (k, v) -> k.toString().lowercase() to v.toString() } ?: emptyMap()
                c.resume(HttpResult(r?.statusCode?.toInt() ?: 0, data?.toByteArray() ?: ByteArray(0), h))
            }
        }
        c.invokeOnCancellation { task.cancel() }
        task.resume()
    }
}
