package app.takt.logic.server

import app.takt.platform.HttpCall
import app.takt.platform.HttpPost
import app.takt.platform.HttpReply
import app.takt.platform.HttpResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * The Takt server's API in memory, with the same rules as app/server (versions with If-Match, one-use refresh
 * tokens, revoked devices, isolation by account), for tests of the app's side. The real server is checked by its
 * own tests and by ServerLiveTest against Azure.
 */
class FakeTaktServer(var now: Long = 1_000_000) {
    private class Device(val id: String, val user: String, val name: String, val platform: String, var revoked: Boolean = false)
    private class FileRow(var version: Long, var body: ByteArray)

    private val json = Json { ignoreUnknownKeys = true }
    private var seq = 0
    private val devices = mutableMapOf<String, Device>()
    private val access = mutableMapOf<String, Pair<String, Long>>() // token -> device, until
    private val refresh = mutableMapOf<String, String>() // token -> device
    private val usedRefresh = mutableMapOf<String, Pair<String, Long>>() // token -> device, when used
    private val pairs = mutableMapOf<String, String>() // code -> user
    private val files = mutableMapOf<String, MutableMap<String, FileRow>>() // user -> name -> row
    private val cursors = mutableMapOf<String, Long>()
    var aiAvailable = false
    var aiReply = """{"action":"none","events":[],"question":""}"""
    var aiCalls = 0
    /** When set, every request fails as if the network were gone. */
    var offline = false
    /** Runs once right before the next PUT of a file is handled: another device writing in between. */
    var beforePut: (() -> Unit)? = null
    val requests = mutableListOf<String>()

    fun users(): Set<String> = devices.values.map { it.user }.toSet()
    fun fileOf(user: String, name: String): ByteArray? = files[user]?.get(name)?.body

    /** The server handles the next request to this path, but its answer never reaches the app (network cut, cancelled). */
    var loseAnswerTo: String? = null
    val http = HttpCall { method, url, headers, body, _ ->
        val r = handle(method, url, headers, body)
        if (loseAnswerTo != null && url.endsWith(loseAnswerTo!!)) { loseAnswerTo = null; throw IllegalStateException("connection lost") }
        r
    }

    /** The chat endpoint for [ServerModel], which talks through the plain POST client like any cloud model. */
    val post = HttpPost { url, headers, body, _ ->
        val r = handle("POST", url, headers, body.encodeToByteArray())
        HttpReply(r.status, r.text())
    }

    private fun id(p: String) = "$p${++seq}"

    private fun handle(method: String, url: String, headers: Map<String, String>, body: ByteArray?): HttpResult {
        if (offline) throw IllegalStateException("offline")
        val path = url.substringAfter("://").substringAfter('/', "").let { "/$it" }.substringBefore('?')
        val query = url.substringAfter('?', "")
        requests += "$method $path"
        val auth = headers["Authorization"]?.removePrefix("Bearer ")
        val who = auth?.let { access[it] }?.takeIf { it.second > now }?.first?.let { devices[it] }?.takeIf { !it.revoked }
        val o = body?.let { runCatching { json.parseToJsonElement(it.decodeToString()).jsonObject }.getOrNull() }
        fun str(k: String) = o?.get(k)?.jsonPrimitive?.content ?: ""
        fun need(): Device? = who
        return when {
            method == "GET" && path == "/api/v1/config" -> ok(buildJsonObject {
                put("ai", buildJsonObject { put("available", aiAvailable); put("label", "ИИ Такта") })
                put("sync", buildJsonObject { put("poll_seconds", 60) })
            })
            method == "POST" && path == "/api/v1/auth/device" -> tokens(newDevice(id("u"), str("name"), str("platform")))
            method == "POST" && path == "/api/v1/auth/pair/start" -> need()?.let { d ->
                val code = (10_000_000 + seq++ * 7).toString(); pairs[code] = d.user; ok(buildJsonObject { put("code", code) })
            } ?: status(401)
            method == "POST" && path == "/api/v1/auth/pair/finish" -> pairs.remove(str("code"))?.let { u -> tokens(newDevice(u, str("name"), str("platform"))) } ?: status(401)
            method == "POST" && path == "/api/v1/auth/refresh" -> {
                val t = str("refresh_token")
                val d = refresh.remove(t)
                when {
                    d != null && devices[d]?.revoked == false -> { usedRefresh[t] = d to now; tokens(devices[d]!!) }
                    // The same token again soon after: the answer was lost, as on the real server (120 s).
                    usedRefresh[t] != null && now - usedRefresh[t]!!.second <= 120 && devices[usedRefresh[t]!!.first]?.revoked == false ->
                        tokens(devices[usedRefresh[t]!!.first]!!)
                    // A used token again long after: someone has a copy. The device is signed out.
                    usedRefresh[t] != null -> { devices[usedRefresh[t]!!.first]?.revoked = true; status(401) }
                    else -> status(401)
                }
            }
            method == "POST" && path == "/api/v1/auth/logout" -> need()?.let { it.revoked = true; ok(buildJsonObject { put("ok", true) }) } ?: status(401)
            method == "GET" && path == "/api/v1/devices" -> need()?.let { me ->
                ok(buildJsonObject {
                    put("devices", buildJsonArray {
                        devices.values.filter { it.user == me.user && !it.revoked }.forEach { d ->
                            add(buildJsonObject { put("id", d.id); put("name", d.name); put("platform", d.platform); put("created", 1); put("last_seen", 1); put("current", d.id == me.id) })
                        }
                    })
                })
            } ?: status(401)
            method == "DELETE" && path.startsWith("/api/v1/devices/") -> need()?.let { me ->
                val d = devices[path.substringAfterLast('/')]?.takeIf { it.user == me.user } ?: return status(404)
                d.revoked = true; ok(buildJsonObject { put("ok", true) })
            } ?: status(401)
            method == "DELETE" && path == "/api/v1/account" -> need()?.let { me ->
                devices.values.filter { it.user == me.user }.forEach { it.revoked = true }; files.remove(me.user); ok(buildJsonObject { put("ok", true) })
            } ?: status(401)
            method == "GET" && path == "/api/v1/files" -> need()?.let { me ->
                ok(buildJsonObject {
                    put("cursor", cursors[me.user] ?: 0)
                    put("files", buildJsonArray { (files[me.user] ?: emptyMap()).forEach { (n, f) -> add(buildJsonObject { put("name", n); put("version", f.version); put("size", f.body.size) }) } })
                })
            } ?: status(401)
            method == "GET" && path == "/api/v1/files/wait" -> need()?.let { me ->
                val c = query.substringAfter("cursor=").toLongOrNull() ?: 0
                val now = cursors[me.user] ?: 0
                ok(buildJsonObject { put("cursor", now); put("changed", now != c) })
            } ?: status(401)
            path.startsWith("/api/v1/files/") -> need()?.let { me ->
                val name = path.removePrefix("/api/v1/files/")
                val mine = files.getOrPut(me.user) { mutableMapOf() }
                when (method) {
                    "GET" -> mine[name]?.let { HttpResult(200, it.body, mapOf("etag" to "\"${it.version}\"")) } ?: status(404)
                    "PUT" -> {
                        beforePut?.let { beforePut = null; it() }
                        val expected = headers["If-Match"]?.toLongOrNull() ?: return status(428)
                        val have = mine[name]?.version ?: 0
                        if (have != expected) return HttpResult(412, """{"version":$have}""".encodeToByteArray(), mapOf("etag" to "\"$have\""))
                        val v = (cursors[me.user] ?: 0) + 1
                        cursors[me.user] = v
                        mine[name] = FileRow(v, body ?: ByteArray(0))
                        ok(buildJsonObject { put("version", v) })
                    }
                    else -> status(405)
                }
            } ?: status(401)
            method == "POST" && path == "/api/v1/ai/chat" -> when {
                need() == null -> status(401)
                !aiAvailable -> status(503)
                else -> {
                    aiCalls++
                    ok(buildJsonObject {
                        put("choices", buildJsonArray { add(buildJsonObject { put("message", buildJsonObject { put("role", "assistant"); put("content", aiReply) }) }) })
                    })
                }
            }
            else -> status(404)
        }
    }

    /** Another device of the same account writes a file directly (for races). */
    fun writeAs(user: String, name: String, bytes: ByteArray) {
        val v = (cursors[user] ?: 0) + 1
        cursors[user] = v
        files.getOrPut(user) { mutableMapOf() }[name] = FileRow(v, bytes)
    }

    private fun newDevice(user: String, name: String, platform: String) = Device(id("d"), user, name, platform).also { devices[it.id] = it }

    private fun tokens(d: Device): HttpResult {
        val a = id("a"); val r = id("r")
        access[a] = d.id to now + 3600
        refresh[r] = d.id
        return ok(buildJsonObject {
            put("access_token", a); put("refresh_token", r); put("expires_in", 3600); put("user_id", d.user); put("device_id", d.id)
        })
    }

    private fun ok(o: JsonObject) = HttpResult(200, o.toString().encodeToByteArray(), emptyMap())
    private fun status(code: Int) = HttpResult(code, """{"error":"$code"}""".encodeToByteArray(), emptyMap())
}

/** A secure store in memory. */
class MemorySecrets : app.takt.platform.SecretStore {
    val map = mutableMapOf<String, String>()
    override fun read(name: String): String? = map[name]
    override fun write(name: String, value: String?) { if (value == null) map.remove(name) else map[name] = value }
}
