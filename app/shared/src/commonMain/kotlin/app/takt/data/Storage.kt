package app.takt.data

/** The calendar document: one JSON text, replaced atomically on every write. */
interface DocumentStore {
    /** Null when nothing was saved yet. Throws when the storage cannot be read. */
    suspend fun read(): String?

    /** Replaces the document; throws when it could not be saved. */
    suspend fun write(text: String)
}

/** Files (attachments, own stickers) live apart from the document; events keep only ids. */
interface BlobStore {
    suspend fun put(id: String, bytes: ByteArray)
    suspend fun get(id: String): ByteArray?
    suspend fun delete(id: String)
    suspend fun ids(): Set<String>
}

/** [where] is a translation key; «{0}» in it is filled with [whereArg] (a folder path). */
class PlatformStorage(val document: DocumentStore, val blobs: BlobStore, val where: String, val whereArg: String = "")

/** Files on devices, IndexedDB in the browser. [where] is the honest line for the profile screen. */
expect fun createPlatformStorage(): PlatformStorage

/** Memory-only storage for tests, previews and the demo mode. */
class MemoryDocumentStore(var text: String? = null, var failWrites: Boolean = false) : DocumentStore {
    var writes = 0
        private set

    override suspend fun read(): String? = text
    override suspend fun write(text: String) {
        if (failWrites) throw IllegalStateException("write failed")
        writes++
        this.text = text
    }
}

class MemoryBlobStore : BlobStore {
    private val map = LinkedHashMap<String, ByteArray>()
    override suspend fun put(id: String, bytes: ByteArray) { map[id] = bytes }
    override suspend fun get(id: String): ByteArray? = map[id]
    override suspend fun delete(id: String) { map.remove(id) }
    override suspend fun ids(): Set<String> = map.keys.toSet()
}
