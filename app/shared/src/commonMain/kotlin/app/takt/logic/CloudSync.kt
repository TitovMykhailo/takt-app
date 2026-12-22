package app.takt.logic

import app.takt.data.CalendarCodec
import app.takt.data.CalendarRepository
import app.takt.domain.contracts.CloudDrive
import app.takt.domain.model.CalendarData
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One round of sync with the cloud: read the shared calendar, join it with this device's ([CloudMerge]),
 * write back whatever is new on either side, and move the files the calendar refers to both ways.
 */
class CloudSync(
    private val repo: CalendarRepository,
    private val drive: CloudDrive,
    /** What both sides looked like after the last round; one per cloud, so iCloud and the Takt server never mix. */
    private val baseBlob: String = CalendarRepository.BASE_BLOB,
    private val newId: () -> String,
) {
    sealed interface Outcome {
        data class Done(val received: Boolean, val sent: Boolean) : Outcome
        data class Unavailable(val reason: String) : Outcome
        data object Failed : Outcome
    }

    private val lock = Mutex()

    suspend fun run(): Outcome = lock.withLock {
        drive.unavailableReason()?.let { return Outcome.Unavailable(it) }
        runCatching {
            var received = false
            repeat(ATTEMPTS) {
                // Only what the cloud confirms: a file it has but cannot give now must never be written over.
                val there = drive.names() ?: return Outcome.Failed
                val bytes = if (FILE in there) drive.read(FILE) ?: return Outcome.Failed else null
                val remote = bytes?.let { decode(it) ?: return Outcome.Failed }
                val base = repo.blobs.get(baseBlob)?.let { decode(it) }
                val before = repo.data.value
                if (remote != null) repo.update { CloudMerge.merge(base, it, remote) }
                val merged = CloudMerge.shared(repo.data.value)
                received = received || repo.data.value != before
                val sent = remote == null || CloudMerge.shared(remote) != merged
                val text = CalendarCodec.encode(merged).encodeToByteArray()
                if (sent) {
                    // Another device may have written while we merged: writing now would drop its changes, and its
                    // next sync would then read them as deleted here. Read again and merge again instead.
                    val now = if (FILE in (drive.names() ?: return Outcome.Failed)) drive.read(FILE) ?: return Outcome.Failed else null
                    if (!(now contentEqualsOrNull bytes)) return@repeat
                    if (!drive.write(FILE, text)) {
                        // Another device wrote between our read and our write (the server refused, nothing lost): again.
                        if (drive.lastWriteConflicted()) return@repeat
                        return Outcome.Failed
                    }
                }
                repo.blobs.put(baseBlob, text)
                files(merged, there)
                return Outcome.Done(received, sent)
            }
            Outcome.Failed
        }.getOrElse { Outcome.Failed }
    }

    private infix fun ByteArray?.contentEqualsOrNull(other: ByteArray?): Boolean =
        if (this == null || other == null) this == null && other == null else contentEquals(other)

    private fun decode(bytes: ByteArray): CalendarData? = runCatching { CalendarCodec.decode(bytes.decodeToString(), newId).data }.getOrNull()

    private suspend fun files(data: CalendarData, there: Set<String>) {
        val wanted = CloudMerge.blobs(data)
        val here = repo.blobs.ids()
        for (id in wanted) {
            val name = "$PREFIX$id"
            when {
                id in here && name !in there -> repo.blobs.get(id)?.let { drive.write(name, it) }
                id !in here && name in there -> drive.read(name)?.let { repo.blobs.put(id, it) }
            }
        }
    }

    companion object {
        const val FILE = "calendar.json"
        const val PREFIX = "file-"
        private const val ATTEMPTS = 5
    }
}
