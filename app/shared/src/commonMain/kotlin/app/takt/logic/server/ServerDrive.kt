package app.takt.logic.server

import app.takt.domain.contracts.CloudDrive
import app.takt.domain.text.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * The calendar on the Takt server, as the same [CloudDrive] iCloud is: [app.takt.logic.CloudSync] and its
 * three-way merge do the joining. Every file has a version; a write goes only over the version this device read
 * (If-Match), so two devices never silently overwrite each other — the loser reads again and merges.
 */
class ServerDrive(private val session: ServerSession, private val scope: CoroutineScope) : CloudDrive {
    private val json = Json { ignoreUnknownKeys = true }
    /** Version of each file as last seen here: what a write must go over. */
    private val versions = mutableMapOf<String, Long>()
    private var conflict = false
    private var listening: Job? = null
    private var onChange: (() -> Unit)? = null

    /** The last write lost to another device's (HTTP 412): read again and merge, not an error. */
    override fun lastWriteConflicted(): Boolean = conflict

    override fun unavailableReason(): String? = if (session.signedIn) null else tr("Синхронизация выключена.")

    override suspend fun names(): Set<String>? = guard {
        val r = session.authed("GET", "/api/v1/files")
        if (r.status != 200) return@guard null
        val o = json.parseToJsonElement(r.text()).jsonObject
        val files = o["files"]!!.jsonArray.map { it.jsonObject }
        val seen = files.associate { it["name"]!!.jsonPrimitive.content to it["version"]!!.jsonPrimitive.longOrNull!! }
        versions.keys.retainAll(seen.keys)
        // A version is learned only from a read: a file changed since our read must be read again before a write.
        seen.keys.toSet()
    }

    override suspend fun read(name: String): ByteArray? = guard {
        val r = session.authed("GET", "/api/v1/files/$name", timeoutMs = 60_000)
        when (r.status) {
            200 -> { r.headers["etag"]?.trim('"')?.toLongOrNull()?.let { versions[name] = it }; r.body }
            else -> null
        }
    }

    override suspend fun write(name: String, bytes: ByteArray): Boolean {
        conflict = false
        return guard {
            val r = session.authed("PUT", "/api/v1/files/$name", bytes, mapOf("If-Match" to (versions[name] ?: 0L).toString(), "Content-Type" to "application/octet-stream"), 60_000)
            when (r.status) {
                200 -> {
                    json.parseToJsonElement(r.text()).jsonObject["version"]?.jsonPrimitive?.longOrNull?.let { versions[name] = it }
                    true
                }
                412 -> {
                    // Attachments never change once written: if it is there, it is ours already.
                    if (name.startsWith(app.takt.logic.CloudSync.PREFIX)) true else { conflict = true; false }
                }
                else -> false
            }
        } ?: false
    }

    override fun listenChanges(onCloudChange: () -> Unit) {
        onChange = onCloudChange
        if (listening?.isActive == true) return
        listening = scope.launch { listen() }
    }

    /** Long poll: the server answers at once when another device wrote, else after ~25 s; offline it waits and tries again. */
    private suspend fun listen() {
        var cursor = -1L
        var pause = 5_000L
        while (scope.isActive) {
            if (!session.signedIn) { delay(10_000); continue }
            try {
                val r = session.authed("GET", "/api/v1/files/wait?cursor=${cursor.coerceAtLeast(0)}", timeoutMs = 40_000)
                if (r.status == 200) {
                    val o = json.parseToJsonElement(r.text()).jsonObject
                    val next = o["cursor"]!!.jsonPrimitive.longOrNull ?: 0
                    val changed = o["changed"]?.jsonPrimitive?.booleanOrNull == true
                    if (cursor >= 0 && changed && next != cursor) onChange?.invoke()
                    if (cursor < 0) onChange?.invoke() // back online: one round right away
                    cursor = next
                    pause = 5_000
                } else {
                    delay(pause); pause = (pause * 2).coerceAtMost(120_000)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                cursor = -1 // after the connection returns, sync once whatever the cursor says
                delay(pause); pause = (pause * 2).coerceAtMost(120_000)
            }
        }
    }

    /** Forgets what it knew (another account, sign-out). */
    fun reset() { versions.clear(); conflict = false }

    private suspend fun <T> guard(block: suspend () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        null
    }
}
