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
class CloudSync(private val repo: CalendarRepository, private val drive: CloudDrive, private val newId: () -> String) {
    sealed interface Outcome {
        data class Done(val received: Boolean, val sent: Boolean) : Outcome
        data class Unavailable(val reason: String) : Outcome
        data object Failed : Outcome
    }

    private val lock = Mutex()

    suspend fun run(): Outcome = lock.withLock {
        drive.unavailableReason()?.let { return Outcome.Unavailable(it) }
        runCatching {
            // Only what the cloud confirms: a file it has but cannot give now must never be written over.
            val there = drive.names() ?: return Outcome.Failed
            val remote = if (FILE in there) drive.read(FILE)?.let { decode(it) } ?: return Outcome.Failed else null
            val base = repo.blobs.get(CalendarRepository.BASE_BLOB)?.let { decode(it) }
            val before = repo.data.value
            if (remote != null) repo.update { CloudMerge.merge(base, it, remote) }
            val merged = CloudMerge.shared(repo.data.value)
            val received = repo.data.value != before
            val sent = remote == null || CloudMerge.shared(remote) != merged
            val text = CalendarCodec.encode(merged).encodeToByteArray()
            if (sent && !drive.write(FILE, text)) return Outcome.Failed
            repo.blobs.put(CalendarRepository.BASE_BLOB, text)
            files(merged, there)
            Outcome.Done(received, sent)
        }.getOrElse { Outcome.Failed }
    }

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
    }
}
