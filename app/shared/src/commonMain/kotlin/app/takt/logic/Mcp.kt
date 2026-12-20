package app.takt.logic

import app.takt.data.CalendarRepository
import app.takt.data.LoadState
import app.takt.domain.model.EventColor
import app.takt.domain.model.TaktEvent
import app.takt.domain.text.Ru
import app.takt.domain.time.AppClock
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Takt as an MCP server (JSON-RPC 2.0, one message per line on stdin/stdout): Claude Desktop and other MCP
 * clients connect to it as a «connector», with no API key. Three tools: read the plan, add an event, mark done.
 * Every call re-reads the calendar file and writes through the repository, so the data format stays one.
 */
class TaktMcp(private val repo: CalendarRepository, private val clock: AppClock, private val newId: () -> String) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Handles one line; returns the reply line, or null for notifications. */
    suspend fun handle(line: String): String? {
        val msg = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull()
            ?: return error(JsonNull, -32700, "Parse error")
        val id = msg["id"] ?: return null // a notification
        val method = msg["method"]?.jsonPrimitive?.contentOrNull ?: return error(id, -32600, "Invalid request")
        val params = msg["params"] as? JsonObject ?: JsonObject(emptyMap())
        return when (method) {
            "initialize" -> result(id, buildJsonObject {
                put("protocolVersion", params["protocolVersion"]?.jsonPrimitive?.contentOrNull ?: "2025-06-18")
                putJsonObject("capabilities") { putJsonObject("tools") {} }
                putJsonObject("serverInfo") { put("name", "takt"); put("version", "1.0") }
                put("instructions", "Календарь «Такт» пользователя. Даты в формате ГГГГ-ММ-ДД, время ЧЧ:ММ, местное время пользователя. Перед добавлением уточняй неясное.")
            })
            "ping" -> result(id, JsonObject(emptyMap()))
            "tools/list" -> result(id, buildJsonObject { put("tools", TOOLS) })
            "tools/call" -> {
                val name = params["name"]?.jsonPrimitive?.contentOrNull
                val args = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())
                val (text, isError) = try {
                    call(name, args) to false
                } catch (e: IllegalArgumentException) {
                    (e.message ?: "Неверные данные") to true
                }
                result(id, buildJsonObject {
                    putJsonArray("content") { add(buildJsonObject { put("type", "text"); put("text", text) }) }
                    put("isError", isError)
                })
            }
            else -> error(id, -32601, "Method not found")
        }
    }

    private suspend fun call(name: String?, a: JsonObject): String {
        repo.load()
        require(repo.state.value == LoadState.Ready) { "Не получилось прочитать календарь Такта." }
        val today = clock.today()
        return when (name) {
            "takt_plan" -> {
                val from = a.str("date")?.let(::date) ?: today
                val days = (a["days"]?.jsonPrimitive?.intOrNull ?: 1).coerceIn(1, 14)
                PlanText.days(repo.data.value.events, from, days, today)
            }
            "takt_add" -> {
                val title = a.str("title")?.trim().orEmpty()
                require(title.isNotEmpty() && title.length <= 120) { "Нужно название до 120 символов." }
                val d = date(a.str("date") ?: throw IllegalArgumentException("Нужна дата ГГГГ-ММ-ДД."))
                val start = a.str("start")?.takeIf { it.isNotBlank() }?.let { Ru.parseTime(it) ?: throw IllegalArgumentException("Время в формате ЧЧ:ММ.") }
                val dur = a["duration_min"]?.jsonPrimitive?.intOrNull ?: repo.data.value.settings.defaultDurationMin
                require(dur in 1..1440) { "Длительность от 1 до 1440 минут." }
                val e = TaktEvent(
                    id = newId(), title = title, date = d, startMinute = start, durationMin = dur, timeZone = clock.timeZone().id,
                    color = EventColor.entries.firstOrNull { it.key == a.str("color") } ?: EventColor.Gray,
                    symbol = CommandParser.guessSymbol(title), note = a.str("note")?.take(2000).orEmpty(),
                )
                Conflicts.invalid(e)?.let { throw IllegalArgumentException(it) }
                val clash = Conflicts.overlap(e, repo.data.value.events)
                repo.update { it.copy(events = it.events + e) }
                "Добавлено: ${e.title}, ${Ru.dayMonth(d)}" + (start?.let { ", " + Ru.range(e) } ?: ", без времени") +
                    (clash?.let { ". Пересекается с «${it.title}» (${Ru.range(it)})." } ?: ".")
            }
            "takt_done" -> {
                val title = a.str("title")?.trim()?.lowercase().orEmpty()
                val d = a.str("date")?.let(::date) ?: today
                val e = repo.data.value.events.firstOrNull { it.date == d && it.title.lowercase() == title }
                    ?: repo.data.value.events.firstOrNull { it.date == d && it.title.lowercase().contains(title) && title.isNotEmpty() }
                    ?: throw IllegalArgumentException("На ${Ru.dayMonth(d)} нет события «$title».")
                repo.update { data -> data.copy(events = data.events.map { if (it.id == e.id) it.copy(done = true) else it }) }
                "Готово: ${e.title}."
            }
            else -> throw IllegalArgumentException("Нет такого инструмента: $name")
        }
    }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull

    private fun date(s: String): LocalDate = runCatching { LocalDate.parse(s.trim()) }.getOrElse { throw IllegalArgumentException("Дата в формате ГГГГ-ММ-ДД.") }

    private fun result(id: JsonElement, r: JsonElement) = buildJsonObject { put("jsonrpc", "2.0"); put("id", id); put("result", r) }.toString()
    private fun error(id: JsonElement, code: Int, message: String) =
        buildJsonObject { put("jsonrpc", "2.0"); put("id", id); putJsonObject("error") { put("code", code); put("message", message) } }.toString()

    private companion object {
        fun tool(name: String, description: String, required: List<String>, props: Map<String, Pair<String, String>>) = buildJsonObject {
            put("name", name)
            put("description", description)
            putJsonObject("inputSchema") {
                put("type", "object")
                putJsonObject("properties") {
                    props.forEach { (k, v) -> putJsonObject(k) { put("type", v.first); put("description", v.second) } }
                }
                put("required", JsonArray(required.map { JsonPrimitive(it) }))
            }
        }

        val TOOLS = buildJsonArray {
            add(tool("takt_plan", "План из календаря «Такт» на день или несколько дней.", emptyList(), mapOf(
                "date" to ("string" to "Первый день, ГГГГ-ММ-ДД; по умолчанию сегодня"),
                "days" to ("integer" to "Сколько дней показать, 1–14"),
            )))
            add(tool("takt_add", "Добавить событие в календарь «Такт».", listOf("title", "date"), mapOf(
                "title" to ("string" to "Название"),
                "date" to ("string" to "Дата ГГГГ-ММ-ДД"),
                "start" to ("string" to "Начало ЧЧ:ММ; без него — дело без времени"),
                "duration_min" to ("integer" to "Длительность в минутах"),
                "color" to ("string" to "gray, yellow, lime, sky, pink, orange или aqua"),
                "note" to ("string" to "Заметка"),
            )))
            add(tool("takt_done", "Отметить событие выполненным.", listOf("title"), mapOf(
                "title" to ("string" to "Название события"),
                "date" to ("string" to "Дата ГГГГ-ММ-ДД; по умолчанию сегодня"),
            )))
        }
    }
}
