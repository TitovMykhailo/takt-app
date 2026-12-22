package app.takt.logic.server

import app.takt.domain.text.tr
import app.takt.platform.HttpCall
import app.takt.platform.HttpResult
import app.takt.platform.SecretStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * The Takt server (Takt Cloud): an account for the person's devices, their calendar on every device, and the AI of
 * Takt for hard phrases. The address is built in; nobody types an IP or sets up a network.
 */
object TaktCloud {
    const val URL = "https://takt-api.austriaeast.cloudapp.azure.com"
    const val SESSION_KEY = "takt.server.session"
}

/** What the server says it can do (GET /api/v1/config). */
/** [aiReal] is false while the server runs its test provider (load tests, checks): no real model answers then. */
data class ServerConfig(val aiAvailable: Boolean, val aiLabel: String, val pollSeconds: Int, val aiPerDay: Int, val aiReal: Boolean = true)

/** A device of the account. */
@Serializable
data class ServerDevice(val id: String, val name: String, val platform: String, val created: Long, val last_seen: Long, val current: Boolean = false)

/** A failure in words for the person; [offline] when the server could not be reached at all. */
class ServerError(message: String, val status: Int = 0, val offline: Boolean = false, cause: Throwable? = null) : Exception(message, cause)

@Serializable
internal data class Session(
    val url: String,
    val userId: String,
    val deviceId: String,
    val access: String,
    /** Epoch seconds when [access] stops working. */
    val accessUntil: Long,
    val refresh: String,
    val email: String = "",
)

/**
 * The person's session with the server: made on «Включить» (a new account for this device) or by a code from
 * another device, kept in the system's secure store (Keychain, Android Keystore…), never in the calendar file.
 * Access tokens live an hour and are renewed by themselves; a stolen refresh token used twice signs the device out.
 */
class ServerSession(
    private val http: HttpCall,
    private val secrets: SecretStore,
    private val nowSeconds: () -> Long,
    val baseUrl: String = TaktCloud.URL,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Mutex()
    private var session: Session? = runCatching { secrets.read(TaktCloud.SESSION_KEY)?.let { json.decodeFromString(Session.serializer(), it) } }.getOrNull()
        ?.takeIf { it.url == baseUrl }
    private val listeners = mutableListOf<() -> Unit>()

    val signedIn: Boolean get() = session != null
    val userId: String? get() = session?.userId
    val deviceId: String? get() = session?.deviceId
    val email: String? get() = session?.email?.ifEmpty { null }

    /** Called when the session starts or ends (sign-in, sign-out, the device was removed elsewhere). */
    fun onChange(action: () -> Unit) { listeners += action }

    private fun save(s: Session?) {
        session = s
        secrets.write(TaktCloud.SESSION_KEY, s?.let { json.encodeToString(Session.serializer(), it) })
        listeners.forEach { runCatching { it() } }
    }

    // ---------- account ----------

    /** A new account with this device in it. */
    suspend fun createAccount(deviceName: String, platform: String) {
        val r = send("POST", "/api/v1/auth/device", body = obj { put("name", deviceName.take(60)); put("platform", platform) })
        adopt(r, "")
    }

    /** Joins the account of another device by the 8-digit code it shows. */
    suspend fun join(code: String, deviceName: String, platform: String) {
        val digits = code.filter { it.isDigit() }
        if (digits.length != 8) throw ServerError(tr("Код — 8 цифр."))
        val r = send("POST", "/api/v1/auth/pair/finish", body = obj { put("code", digits); put("name", deviceName.take(60)); put("platform", platform) })
        if (r.status == 401 || r.status == 404 || r.status == 422) throw ServerError(tr("Код не подошёл или устарел. Покажи новый на другом устройстве."), r.status)
        adopt(r, "")
    }

    /** Signs in with the e-mail and password set on another device. */
    suspend fun login(email: String, password: String, deviceName: String, platform: String) {
        val r = send("POST", "/api/v1/auth/login", body = obj {
            put("email", email.trim()); put("password", password); put("name", deviceName.take(60)); put("platform", platform)
        })
        if (r.status == 401) throw ServerError(tr("Почта или пароль не подошли."), 401)
        adopt(r, email.trim())
    }

    /** Lets the account be opened later with an e-mail and password (when every device is lost). */
    suspend fun setLogin(email: String, password: String) {
        if (password.length < 8) throw ServerError(tr("Пароль — не короче 8 символов."))
        val r = authed("POST", "/api/v1/auth/register", obj { put("email", email.trim()); put("password", password) })
        when (r.status) {
            in 200..299 -> session?.let { save(it.copy(email = email.trim())) }
            409 -> throw ServerError(tr("Эта почта уже занята."), 409)
            422 -> throw ServerError(tr("Проверь почту и пароль."), 422)
            else -> fail(r)
        }
    }

    /** An 8-digit code another device enters to join, valid 10 minutes. */
    suspend fun pairCode(): String {
        val r = authed("POST", "/api/v1/auth/pair/start")
        if (r.status !in 200..299) fail(r)
        return parse(r)["code"]?.jsonPrimitive?.contentOrNull ?: throw ServerError(tr("Сервер прислал непонятный ответ."))
    }

    suspend fun devices(): List<ServerDevice> {
        val r = authed("GET", "/api/v1/devices")
        if (r.status !in 200..299) fail(r)
        val me = deviceId
        return runCatching {
            json.decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(ServerDevice.serializer()), parse(r)["devices"]!!)
        }.getOrDefault(emptyList()).map { it.copy(current = it.id == me) }
    }

    /** Signs another device out; it keeps its own copy of the calendar but no longer syncs. */
    suspend fun removeDevice(id: String) {
        val r = authed("DELETE", "/api/v1/devices/$id")
        if (r.status !in 200..299) fail(r)
    }

    /** Signs this device out. The calendar stays on the device and on the server. */
    suspend fun signOut() {
        runCatching { authed("POST", "/api/v1/auth/logout") }
        save(null)
    }

    /** Deletes the account and everything of it on the server, for good. The device keeps its own calendar. */
    suspend fun deleteAccount() {
        val r = authed("DELETE", "/api/v1/account")
        if (r.status !in 200..299) fail(r)
        save(null)
    }

    suspend fun config(): ServerConfig {
        val r = send("GET", "/api/v1/config")
        if (r.status !in 200..299) fail(r)
        val o = parse(r)
        val ai = o["ai"]?.jsonObject
        return ServerConfig(
            aiAvailable = ai?.get("available")?.jsonPrimitive?.content == "true",
            aiLabel = ai?.get("label")?.jsonPrimitive?.contentOrNull ?: tr("ИИ Такта"),
            pollSeconds = o["sync"]?.jsonObject?.get("poll_seconds")?.jsonPrimitive?.intOrNull ?: 60,
            aiPerDay = o["limits"]?.jsonObject?.get("ai_per_day")?.jsonPrimitive?.intOrNull ?: 0,
            aiReal = ai?.get("real")?.jsonPrimitive?.content != "false",
        )
    }

    // ---------- requests with the session ----------

    /** A request on behalf of the account; renews the access token first when it is about to end, and once on 401. */
    suspend fun authed(method: String, path: String, body: ByteArray? = null, headers: Map<String, String> = emptyMap(), timeoutMs: Long = 20_000): HttpResult {
        val token = freshAccess() ?: throw ServerError(tr("Синхронизация выключена."), 401)
        val r = send(method, path, body, headers + ("Authorization" to "Bearer $token"), timeoutMs)
        if (r.status != 401) return r
        val again = freshAccess(force = true) ?: throw ServerError(tr("Это устройство отключено от аккаунта."), 401)
        return send(method, path, body, headers + ("Authorization" to "Bearer $again"), timeoutMs)
    }

    /** A valid access token, renewed if needed; null when the session is over (the device was signed out elsewhere). */
    suspend fun freshAccess(force: Boolean = false): String? = lock.withLock {
        // Another copy of the app may have renewed the session meanwhile (a second browser tab): take its tokens.
        val stored = runCatching { secrets.read(TaktCloud.SESSION_KEY)?.let { json.decodeFromString(Session.serializer(), it) } }.getOrNull()
        val adopted = session != null && stored != null && stored.url == baseUrl && stored.deviceId == session!!.deviceId && stored.refresh != session!!.refresh
        if (adopted) session = stored
        val s = session ?: return null
        if (!force && s.accessUntil - nowSeconds() > 60) return s.access
        if (force && adopted && s.accessUntil - nowSeconds() > 60) return s.access
        // Not cancellable: once the server has rotated the token, the new one must be kept, or the device is locked out.
        withContext(NonCancellable) { renew(s) }
    }

    private suspend fun renew(s: Session): String? {
        val r = send("POST", "/api/v1/auth/refresh", body = obj { put("refresh_token", s.refresh) })
        when (r.status) {
            in 200..299 -> {
                val o = parse(r)
                val next = s.copy(
                    access = o["access_token"]!!.jsonPrimitive.content,
                    refresh = o["refresh_token"]!!.jsonPrimitive.content,
                    accessUntil = nowSeconds() + (o["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600),
                )
                save(next)
                return next.access
            }
            // The refresh token is gone: the device was removed, or the token was used twice (a copy was stolen).
            401 -> { save(null); return null }
            else -> throw ServerError(tr("Сервер не ответил. Попробую позже."), r.status)
        }
    }

    private fun adopt(r: HttpResult, email: String) {
        when (r.status) {
            in 200..299 -> {}
            429 -> throw ServerError(tr("Слишком много попыток. Подожди минуту."), 429)
            else -> fail(r)
        }
        val o = parse(r)
        save(Session(
            url = baseUrl,
            userId = o["user_id"]!!.jsonPrimitive.content,
            deviceId = o["device_id"]!!.jsonPrimitive.content,
            access = o["access_token"]!!.jsonPrimitive.content,
            accessUntil = nowSeconds() + (o["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600),
            refresh = o["refresh_token"]!!.jsonPrimitive.content,
            email = email,
        ))
    }

    internal suspend fun send(method: String, path: String, body: ByteArray? = null, headers: Map<String, String> = emptyMap(), timeoutMs: Long = 20_000): HttpResult {
        val h = if (body != null && "Content-Type" !in headers) headers + ("Content-Type" to "application/json") else headers
        return try {
            http.call(method, baseUrl + path, h, body, timeoutMs)
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            // A request that took too long (the web client times out this way): no answer, not a cancelled job.
            throw ServerError(tr("Нет связи с сервером Такта."), 0, offline = true, cause = e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw ServerError(tr("Нет связи с сервером Такта."), 0, offline = true, cause = e)
        }
    }

    private fun parse(r: HttpResult): JsonObject =
        runCatching { json.parseToJsonElement(r.text()).jsonObject }.getOrElse { throw ServerError(tr("Сервер прислал непонятный ответ."), r.status) }

    private fun fail(r: HttpResult): Nothing {
        val msg = runCatching { json.parseToJsonElement(r.text()).jsonObject["message"]?.jsonPrimitive?.contentOrNull }.getOrNull()
        throw when (r.status) {
            429 -> ServerError(tr("Слишком много запросов. Подожди минуту."), 429)
            in 500..599 -> ServerError(tr("Сервер Такта временно недоступен."), r.status)
            else -> ServerError(msg ?: tr("Сервер ответил ошибкой {0}.", r.status), r.status)
        }
    }

    private fun obj(build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): ByteArray = buildJsonObject(build).toString().encodeToByteArray()
}
