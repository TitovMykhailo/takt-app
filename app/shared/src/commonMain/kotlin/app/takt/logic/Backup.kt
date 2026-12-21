package app.takt.logic

import app.takt.data.CalendarCodec
import app.takt.domain.model.CalendarData
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64

/**
 * A whole copy of the calendar in one file: every event, the journal, people, repeats, meetings and the files they
 * refer to (photos, stickers, meeting audio). Unlike the .ics export nothing is lost, so it restores the app as it
 * was, on this device or another one. The file is plain JSON on purpose: it stays readable without «Такт».
 *
 * It is not encrypted: it is written only where the person chooses to save it.
 */
object Backup {
    const val FORMAT = "takt-backup"
    const val VERSION = 1
    /** Beyond this the phone would run out of memory reading it back. */
    const val MAX_BYTES = 300 * 1024 * 1024

    class Restored(val data: CalendarData, val files: Map<String, ByteArray>, val missingFiles: Int)

    fun encode(data: CalendarData, files: Map<String, ByteArray>, createdAt: String): String {
        val shared = CloudMerge.shared(data)
        val calendar = CalendarCodec.json.parseToJsonElement(CalendarCodec.encode(shared))
        return buildJsonObject {
            put("format", FORMAT)
            put("version", VERSION)
            put("created", createdAt)
            put("calendar", calendar)
            put("files", buildJsonObject { files.keys.sorted().forEach { id -> put(id, Base64.encode(files.getValue(id))) } })
        }.toString()
    }

    /** Throws [IllegalArgumentException] with a text for people when the file is not a backup or is damaged. */
    fun decode(text: String, newId: () -> String): Restored {
        val root = runCatching { CalendarCodec.json.parseToJsonElement(text).jsonObject }
            .getOrElse { throw IllegalArgumentException("Файл повреждён") }
        if ((root["format"] as? JsonPrimitive)?.contentOrNull != FORMAT) throw IllegalArgumentException("Это не резервная копия «Такта»")
        val version = (root["version"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
        if (version > VERSION) throw IllegalArgumentException("Копия из более новой версии приложения")
        val calendar = root["calendar"] as? JsonObject ?: throw IllegalArgumentException("Файл повреждён")
        val data = runCatching { CalendarCodec.decode(calendar.toString(), newId).data }
            .getOrElse { throw IllegalArgumentException(it.message ?: "Файл повреждён") }
        val files = (root["files"] as? JsonObject).orEmpty().mapNotNull { (id, v) ->
            val bytes = (v as? JsonPrimitive)?.contentOrNull?.let { runCatching { Base64.decode(it) }.getOrNull() }
            bytes?.let { id to it }
        }.toMap()
        val missing = CloudMerge.blobs(data).count { it !in files }
        return Restored(data, files, missing)
    }

    /**
     * The restored calendar keeps this device's own settings and its link to the phone's calendar: a copy from
     * another phone must not switch off Face ID or point at a calendar that does not exist here.
     */
    fun applyTo(current: CalendarData, restored: CalendarData): CalendarData = restored.copy(
        settings = current.settings.copy(
            name = restored.settings.name.ifBlank { current.settings.name },
            tikCostume = restored.settings.tikCostume,
            tikUnlocked = (current.settings.tikUnlocked + restored.settings.tikUnlocked).distinct().sorted(),
        ),
        syncCalendar = current.syncCalendar,
        // Links to events that are still there stay (no duplicates in the phone's calendar); the rest go.
        syncLinks = restored.events.map { it.id }.toSet().let { ids -> current.syncLinks.filter { it.taktId in ids } },
    )
}
