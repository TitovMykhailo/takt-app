package app.takt.data

import app.takt.domain.text.tr

import app.takt.domain.model.CalendarData
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface LoadState {
    data object Loading : LoadState
    data object Ready : LoadState
    /** Storage could not be read: the app works in memory and says so. */
    data class Failed(val message: String) : LoadState
}

/** What the calendar looked like before a change; passing it to [CalendarRepository.restore] undoes the change. */
class Snapshot internal constructor(internal val data: CalendarData)

/**
 * The single owner of [CalendarData]. Every change is one transaction: the whole document is transformed,
 * published and written at once, so a plan, an import or a batch of drafts is applied or undone as a unit.
 */
class CalendarRepository(
    private val storage: PlatformStorage,
    private val zoneId: () -> String,
    private val newId: () -> String,
) {
    private val mutex = Mutex()
    private val _data = MutableStateFlow(CalendarData())
    val data: StateFlow<CalendarData> = _data.asStateFlow()

    private val _state = MutableStateFlow<LoadState>(LoadState.Loading)
    val state: StateFlow<LoadState> = _state.asStateFlow()

    private val _saveErrors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** One message per failed write; the change stays in memory. */
    val saveErrors: SharedFlow<String> = _saveErrors.asSharedFlow()

    val blobs: BlobStore get() = storage.blobs
    val where: String get() = app.takt.domain.text.tr(storage.where, storage.whereArg)

    suspend fun load() = mutex.withLock {
        _state.value = LoadState.Loading
        try {
            val text = storage.document.read()
            if (text == null) {
                _data.value = CalendarData()
            } else {
                val decoded = CalendarCodec.decode(text, newId)
                decoded.blobs.forEach { storage.blobs.put(it.id, it.bytes) }
                val zone = zoneId()
                val data = decoded.data.copy(events = decoded.data.events.map { if (it.timeZone.isBlank()) it.copy(timeZone = zone) else it })
                _data.value = data
                // Write the migrated document back once, so the old format is read only one time.
                if (decoded.migratedFrom != null) storage.document.write(CalendarCodec.encode(data))
            }
            _state.value = LoadState.Ready
        } catch (e: Throwable) {
            _state.value = LoadState.Failed(
                tr("Файл календаря не читается. Попробуй ещё раз или продолжи без сохранения — сам файл при этом не изменится."),
            )
            return@withLock
        }
        sweepBlobs(_data.value)
    }

    /**
     * Removes files that nothing refers to any more (attachments and stickers of deleted events). Runs once at
     * start, so «Отменить» within a session always finds its files.
     */
    private suspend fun sweepBlobs(data: CalendarData) {
        val used = buildSet {
            data.events.forEach { e ->
                e.attachments.forEach { if (it is app.takt.domain.model.Attachment.File) add(it.blobId) }
                e.decals.forEach { if (it.k.startsWith("img:")) add(it.k.removePrefix("img:")) }
            }
            data.stickers.forEach { add(it.blobId) }
            data.pages.forEach { p -> addAll(p.photos) }
            data.settings.background.takeIf { it.startsWith("img:") }?.let { add(it.removePrefix("img:")) }
        }
        runCatching { storage.blobs.ids().filter { it !in used }.forEach { storage.blobs.delete(it) } }
    }

    /** Applies [transform] as one transaction and returns the snapshot before it. */
    suspend fun update(transform: (CalendarData) -> CalendarData): Snapshot = mutex.withLock {
        val before = _data.value
        val after = transform(before)
        if (after != before) {
            _data.value = after
            persist(after)
        }
        Snapshot(before)
    }

    /** Undo: puts the calendar back as it was at [snapshot]. */
    suspend fun restore(snapshot: Snapshot) = mutex.withLock {
        _data.value = snapshot.data
        persist(snapshot.data)
    }

    private suspend fun persist(data: CalendarData) {
        if (_state.value is LoadState.Failed) return
        try {
            storage.document.write(CalendarCodec.encode(data))
        } catch (e: Throwable) {
            _saveErrors.tryEmit(tr("Изменения не сохранились. Проверь свободное место и разрешение на хранение данных."))
        }
    }
}
