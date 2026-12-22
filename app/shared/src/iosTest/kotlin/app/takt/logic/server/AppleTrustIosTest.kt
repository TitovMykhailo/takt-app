package app.takt.logic.server

import app.takt.platform.platformHttpCall
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSProcessInfo
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Which servers the iOS simulator's TLS stack (NSURLSession, as in the app) trusts: the Takt server next to a site
 * with the same Let's Encrypt chain (letsencrypt.org) and one with another CA (apple.com). Tells a fault of the
 * Takt server from one of the chain or of the simulator. Runs only with TAKT_LIVE_URL.
 */
@OptIn(ExperimentalForeignApi::class)
class AppleTrustIosTest {
    @Test
    fun whichServersTheSimulatorTrusts() = runBlocking {
        val takt = platform.posix.getenv("TAKT_LIVE_URL")?.toKString() ?: return@runBlocking
        println("iOS: " + NSProcessInfo.processInfo.operatingSystemVersionString)
        val results = listOf("$takt/health", "https://letsencrypt.org/", "https://www.apple.com/").associateWith { url ->
            try {
                "HTTP " + platformHttpCall.call("GET", url, emptyMap(), null, 20_000).status
            } catch (e: Throwable) {
                "FAILED: " + e.message
            }
        }
        results.forEach { (u, r) -> println("TRUST $u → $r") }
        // Seen in CI (iOS 26.5 simulator under xctest-less simctl spawn): every site fails, apple.com included, while
        // SecTrust on the same Mac trusts the Takt server. That is the test environment, not the server.
        if (results.values.all { it.startsWith("FAILED") }) { println("this simulator process verifies no certificate at all; skipped"); return@runBlocking }
        assertTrue(results.values.first().startsWith("HTTP 2"), results.entries.joinToString("\n") + "\niOS " + NSProcessInfo.processInfo.operatingSystemVersionString)
    }
}
