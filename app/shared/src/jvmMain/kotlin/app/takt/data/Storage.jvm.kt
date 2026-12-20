package app.takt.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Desktop: one JSON file plus a blobs folder in the per-user application data directory. */
actual fun createPlatformStorage(): PlatformStorage {
    val dir = appDataDir()
    return PlatformStorage(FileDocumentStore(File(dir, "calendar.json")), FileBlobStore(File(dir, "blobs")), "Данные хранятся только на этом компьютере, в папке {0}.", dir.path)
}

internal fun appDataDir(): File {
    val os = System.getProperty("os.name").lowercase()
    val home = System.getProperty("user.home")
    val base = when {
        System.getProperty("takt.dataDir") != null -> File(System.getProperty("takt.dataDir"))
        os.contains("win") -> File(System.getenv("APPDATA") ?: "$home\\AppData\\Roaming", "Takt")
        os.contains("mac") -> File(home, "Library/Application Support/Takt")
        else -> File(System.getenv("XDG_DATA_HOME") ?: "$home/.local/share", "Takt")
    }
    base.mkdirs()
    return base
}

class FileDocumentStore(private val file: File) : DocumentStore {
    override suspend fun read(): String? = withContext(Dispatchers.IO) { if (file.exists()) file.readText() else null }

    override suspend fun write(text: String) = withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        // Replace in one step so a crash never leaves half a document.
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        Unit
    }
}

class FileBlobStore(private val dir: File) : BlobStore {
    private fun f(id: String) = File(dir, id.filter { it.isLetterOrDigit() || it == '-' })
    override suspend fun put(id: String, bytes: ByteArray) = withContext(Dispatchers.IO) { dir.mkdirs(); f(id).writeBytes(bytes) }
    override suspend fun get(id: String): ByteArray? = withContext(Dispatchers.IO) { f(id).takeIf { it.exists() }?.readBytes() }
    override suspend fun delete(id: String) = withContext(Dispatchers.IO) { f(id).delete(); Unit }
    override suspend fun ids(): Set<String> = withContext(Dispatchers.IO) { dir.list()?.toSet().orEmpty() }
}
