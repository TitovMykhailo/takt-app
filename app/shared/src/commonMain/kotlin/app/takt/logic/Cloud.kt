package app.takt.logic

import app.takt.domain.text.tr

import app.takt.domain.contracts.Availability
import app.takt.domain.contracts.LanguageModel
import app.takt.domain.model.CloudAi
import app.takt.platform.HttpPost
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Services with a free tier and an OpenAI-compatible chat API. Model ids change: the person can type another one. */
enum class CloudProvider(val key: String, private val ru: String, val url: String, val defaultModel: String, val keyPage: String) {
    Groq("groq", "Groq", "https://api.groq.com/openai/v1/chat/completions", "openai/gpt-oss-120b", "console.groq.com/keys"),
    OpenRouter("openrouter", "OpenRouter", "https://openrouter.ai/api/v1/chat/completions", "openai/gpt-oss-20b:free", "openrouter.ai/keys"),
    Custom("custom", "Свой адрес", "", "", "");

    val label: String get() = tr(ru)

    companion object {
        fun of(key: String): CloudProvider = entries.firstOrNull { it.key == key } ?: Groq
    }
}

/** A readable failure of the cloud layer. */
class CloudError(message: String) : Exception(message)

/**
 * Layer 3: an open model in the cloud (Groq, OpenRouter or any OpenAI-compatible address) with the person's own key.
 * Only the phrase, today's dates and the titles of nearby events are sent, and only when the earlier layers are unsure.
 */
class CloudModel(private val s: CloudAi, private val http: HttpPost, private val timeoutMs: Long = 20_000) : LanguageModel, app.takt.domain.contracts.JsonModel {
    private val provider = CloudProvider.of(s.provider)
    override val name: String = if (provider == CloudProvider.Custom) host(s.url).ifEmpty { tr("облачная модель") } else provider.label
    override val onDevice: Boolean = false
    val url: String get() = if (provider == CloudProvider.Custom) s.url.trim() else provider.url
    val model: String get() = s.model.trim().ifEmpty { provider.defaultModel }

    override fun availability(): Availability = when {
        !s.enabled -> Availability.Unavailable(tr("Облачный разбор выключен."))
        s.key.isBlank() -> Availability.Unavailable(tr("Вставь ключ API, чтобы включить облачный разбор."))
        !url.startsWith("https://") -> Availability.Unavailable(tr("Адрес сервиса должен начинаться с https://."))
        model.isEmpty() -> Availability.Unavailable(tr("Укажи модель."))
        else -> Availability.Available
    }

    override suspend fun answer(instructions: String, prompt: String): String = json(instructions + "\n\n" + SCHEMA, prompt, 1200)

    /** One JSON object from the model for any task with its own [system] instructions. */
    override suspend fun json(system: String, prompt: String, maxTokens: Int): String {
        var reply = send(system, prompt, jsonMode = true, maxTokens)
        // Some models refuse response_format; ask again without it.
        if (reply.code == 400 && reply.body.contains("response_format")) reply = send(system, prompt, jsonMode = false, maxTokens)
        // The Takt server explains its own refusals (limits, budget) in words for the person: show those as they are.
        if (reply.code >= 400) serverMessage(reply.body)?.let { throw CloudError(it) }
        when (reply.code) {
            in 200..299 -> {}
            401, 403 -> throw CloudError(tr("Ключ API не подошёл. Проверь его в Профиле."))
            404 -> throw CloudError(tr("Сервис не знает модель «{0}». Укажи другую в Профиле.", model))
            429 -> throw CloudError(tr("Бесплатный лимит запросов закончился. Попробуй позже."))
            0 -> throw CloudError(tr("Нет связи с сервисом."))
            else -> throw CloudError(tr("Сервис ответил ошибкой {0}.", reply.code))
        }
        val content = runCatching {
            json.parseToJsonElement(reply.body).jsonObject["choices"]!!.jsonArray[0].jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content
        }.getOrNull() ?: throw CloudError(tr("Сервис прислал непонятный ответ."))
        return extractJson(content) ?: throw CloudError(tr("Модель ответила не в нужном формате."))
    }

    private fun serverMessage(body: String): String? = runCatching {
        json.parseToJsonElement(body).jsonObject["message"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it.length < 200 }
    }.getOrNull()

    private suspend fun send(system: String, prompt: String, jsonMode: Boolean, maxTokens: Int): app.takt.platform.HttpReply {
        // No connection a moment ago: answer at once instead of waiting for the timeout again (the rules take over).
        if (offline()) throw CloudError(tr("Нет связи с сервисом."))
        val reply = try {
            http.post(
            url,
            mapOf("Authorization" to "Bearer " + s.key.trim(), "Content-Type" to "application/json", "X-Title" to "Takt"),
            body(system, prompt, jsonMode, maxTokens).toString(),
            timeoutMs,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            lostAt = kotlin.time.TimeSource.Monotonic.markNow()
            throw CloudError(tr("Нет связи с сервисом."))
        }
        lostAt = if (reply.code == 0) kotlin.time.TimeSource.Monotonic.markNow() else null
        return reply
    }

    private fun body(system: String, prompt: String, jsonMode: Boolean, maxTokens: Int): JsonObject = buildJsonObject {
        put("model", model)
        put("temperature", 0)
        put("max_tokens", maxTokens)
        put("messages", buildJsonArray {
            add(buildJsonObject { put("role", "system"); put("content", system) })
            add(buildJsonObject { put("role", "user"); put("content", prompt) })
        })
        if (jsonMode) put("response_format", buildJsonObject { put("type", "json_object") })
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** When the network last failed; for a minute after it the cloud is not asked. */
        private var lostAt: kotlin.time.TimeMark? = null

        fun offline(): Boolean = lostAt?.let { it.elapsedNow() < kotlin.time.Duration.parse("60s") } == true

        /** Tests: forget the last failure. */
        fun resetNetwork() { lostAt = null }

        const val SCHEMA = """Reply with one JSON object only, no other text:
{"action":"create|replan|recolor|none","events":[{"title":"...","date":"YYYY-MM-DD","start":"HH:MM or empty","minutes":0,"color":"gray","part":"morning|afternoon|evening|night or empty","choices":["HH:MM","HH:MM"] or [],"deadline":"YYYY-MM-DD or empty","deadlineTime":"HH:MM or empty","important":false,"optional":false,"after":false}],"replanKind":"late|break|postpone_optional|give_up_today|ended_early|free or empty","replanMinutes":0,"replanPart":"","recolorId":"","recolorColor":"gray","question":""}"""

        /** The JSON object in a reply, also when a model wraps it in ``` fences or adds a sentence. */
        fun extractJson(text: String): String? {
            val a = text.indexOf('{')
            val b = text.lastIndexOf('}')
            return if (a >= 0 && b > a) text.substring(a, b + 1) else null
        }

        private fun host(url: String) = url.substringAfter("://").substringBefore('/')
    }
}
