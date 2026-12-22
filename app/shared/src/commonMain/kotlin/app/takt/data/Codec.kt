package app.takt.data

import app.takt.domain.model.Attachment
import app.takt.domain.model.CalendarData
import app.takt.domain.model.CustomSticker
import app.takt.domain.model.Decal
import app.takt.domain.model.EventColor
import app.takt.domain.model.EventSymbol
import app.takt.domain.model.TaktEvent
import app.takt.domain.model.UserSettings
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlin.io.encoding.Base64

/**
 * The stored document: `{"version": N, "data": {...}}`. Older documents are migrated step by step on read;
 * the document written back is always [CURRENT_VERSION].
 */
object CalendarCodec {
    const val CURRENT_VERSION = 1

    val json = Json {
        ignoreUnknownKeys = true
        // A value from a newer version (a new pictogram, a new colour) falls back to the default instead of failing the whole file.
        coerceInputValues = true
        encodeDefaults = true
        explicitNulls = false
        classDiscriminator = "type"
    }

    @Serializable
    private data class Envelope(val version: Int, val data: CalendarData)

    /** A blob that a migration found inline (e.g. a data: URL sticker) and that must be moved to the blob store. */
    class PendingBlob(val id: String, val bytes: ByteArray)

    class Decoded(val data: CalendarData, val migratedFrom: Int?, val blobs: List<PendingBlob>)

    fun encode(data: CalendarData): String = json.encodeToString(Envelope.serializer(), Envelope(CURRENT_VERSION, data))

    /** Throws [IllegalArgumentException] for a document that is neither the app format nor the prototype format. */
    fun decode(text: String, newId: () -> String): Decoded {
        // The usual case, the app's own document: one pass straight into the data (several times faster at start).
        if (text.trimStart().startsWith("{\"version\":")) {
            val env = runCatching { json.decodeFromString(Envelope.serializer(), text) }.getOrNull()
            if (env != null && env.version in 1..CURRENT_VERSION) return Decoded(env.data, null, emptyList())
        }
        val root = runCatching { json.parseToJsonElement(text).jsonObject }
            .getOrElse { throw IllegalArgumentException("Документ повреждён", it) }
        val version = (root["version"] as? JsonPrimitive)?.intOrNull
        return when {
            version == null && root.containsKey("items") -> migratePrototype(root, newId)
            version == null -> throw IllegalArgumentException("Неизвестный формат")
            version > CURRENT_VERSION -> throw IllegalArgumentException("Данные из более новой версии приложения")
            else -> Decoded(json.decodeFromJsonElement(Envelope.serializer(), root).data, null, emptyList())
        }
    }

    /**
     * Version 0 is the prototype's IndexedDB record: `{name, duration, started, items:[{id,title,day,start,dur,color,sym,
     * done,note,files,decals | badge,pos,posY}], stickers:[dataURL]}`. One old badge becomes one decal.
     */
    private fun migratePrototype(root: JsonObject, newId: () -> String): Decoded {
        val blobs = mutableListOf<PendingBlob>()
        val stickerIds = HashMap<String, String>()
        fun stickerKey(k: String): String? {
            if (!k.startsWith("data:image/")) return k.takeIf { it in BUILT_IN_DECALS }
            val id = stickerIds.getOrPut(k) {
                val bytes = decodeDataUrl(k) ?: return null
                newId().also { blobs += PendingBlob(it, bytes) }
            }
            return "img:$id"
        }

        val settings = UserSettings(
            name = root.str("name") ?: "",
            defaultDurationMin = root.int("duration")?.takeIf { it in 1..720 } ?: 30,
            started = root.bool("started") ?: false,
        )
        val stickers = (root["stickers"] as? JsonArray).orEmpty().mapNotNull { el ->
            val url = (el as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val key = stickerKey(url) ?: return@mapNotNull null
            CustomSticker(key.removePrefix("img:"), 0, 0)
        }
        val events = (root["items"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val date = o.str("day")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@mapNotNull null
            val decals = when (val arr = o["decals"]) {
                is JsonArray -> arr.mapNotNull { d ->
                    val dob = d as? JsonObject ?: return@mapNotNull null
                    val k = dob.str("k")?.let(::stickerKey) ?: return@mapNotNull null
                    Decal(
                        id = dob.str("id") ?: newId(),
                        k = k,
                        x = (dob.double("x") ?: 38.0).coerceIn(0.0, 100.0),
                        y = (dob.double("y") ?: 12.0).coerceIn(0.0, 100.0),
                        s = (dob.double("s") ?: 1.0).coerceIn(0.6, 2.0),
                        r = dob.int("r") ?: 0,
                    )
                }
                else -> o.str("badge")?.let(::stickerKey)?.let { k ->
                    listOf(Decal("d0", k, x = o.double("pos") ?: 38.0, y = o.double("posY") ?: 12.0, s = 1.0, r = -9))
                } ?: emptyList()
            }
            val attachments = (o["files"] as? JsonArray).orEmpty().mapNotNull { f ->
                // Files of the prototype were browser File objects that JSON cannot carry; links survive.
                (f as? JsonObject)?.str("url")?.takeIf(::isWebUrl)?.let { Attachment.Link(it) }
            }
            TaktEvent(
                id = o.str("id") ?: newId(),
                title = o.str("title")?.trim().orEmpty().ifEmpty { "Событие" },
                date = date,
                startMinute = o.int("start")?.takeIf { it in 0..1439 },
                durationMin = (o.int("dur") ?: settings.defaultDurationMin).coerceIn(1, 1440),
                timeZone = "",
                done = o.bool("done") ?: false,
                color = EventColor.fromKey(o.str("color")),
                symbol = EventSymbol.fromKey(o.str("sym")),
                note = o.str("note").orEmpty(),
                attachments = attachments,
                decals = decals.take(MAX_DECALS),
            )
        }
        return Decoded(CalendarData(events, settings, stickers), migratedFrom = 0, blobs = blobs)
    }

    val BUILT_IN_DECALS = setOf("tik", "star", "heart", "flower", "bolt", "sun", "moon", "cloud", "fire", "cup")
    const val MAX_DECALS = 8

    fun isWebUrl(url: String): Boolean {
        val u = url.trim()
        val scheme = u.substringBefore("://", "").lowercase()
        if (scheme != "http" && scheme != "https") return false
        val host = u.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        return host.isNotEmpty() && !host.contains(' ')
    }

    private fun decodeDataUrl(url: String): ByteArray? {
        val comma = url.indexOf(',')
        if (comma < 0 || !url.substring(0, comma).endsWith(";base64")) return null
        return runCatching { Base64.decode(url.substring(comma + 1)) }.getOrNull()
    }

    private fun JsonObject.prim(key: String): JsonPrimitive? = (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }
    private fun JsonObject.str(key: String) = prim(key)?.contentOrNull
    private fun JsonObject.int(key: String) = prim(key)?.let { it.intOrNull ?: it.doubleOrNull?.toInt() ?: it.contentOrNull?.toIntOrNull() }
    private fun JsonObject.double(key: String) = prim(key)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }
    private fun JsonObject.bool(key: String) = prim(key)?.booleanOrNull
}
