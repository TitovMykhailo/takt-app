package app.takt.data

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Set once from the Activity before the first composition. */
object AndroidContext {
    lateinit var app: Context
}

actual fun createPlatformStorage(): PlatformStorage {
    val dir = AndroidContext.app.filesDir
    return PlatformStorage(
        AtomicDocumentStore(File(dir, "calendar.json")),
        AndroidBlobStore(File(dir, "blobs")),
        "Данные хранятся только на этом устройстве, в памяти приложения.",
    )
}

private class AtomicDocumentStore(file: File) : DocumentStore {
    private val atomic = AtomicFile(file)
    override suspend fun read(): String? = withContext(Dispatchers.IO) {
        if (!atomic.baseFile.exists()) null else atomic.readFully().decodeToString()
    }

    override suspend fun write(text: String) = withContext(Dispatchers.IO) {
        val out = atomic.startWrite()
        try {
            out.write(text.encodeToByteArray())
            atomic.finishWrite(out)
        } catch (e: Throwable) {
            atomic.failWrite(out)
            throw e
        }
    }
}

private class AndroidBlobStore(private val dir: File) : BlobStore {
    private fun f(id: String) = File(dir, id.filter { it.isLetterOrDigit() || it == '-' })
    override suspend fun put(id: String, bytes: ByteArray) = withContext(Dispatchers.IO) { dir.mkdirs(); f(id).writeBytes(bytes) }
    override suspend fun get(id: String): ByteArray? = withContext(Dispatchers.IO) { f(id).takeIf { it.exists() }?.readBytes() }
    override suspend fun delete(id: String) = withContext(Dispatchers.IO) { f(id).delete(); Unit }
    override suspend fun ids(): Set<String> = withContext(Dispatchers.IO) { dir.list()?.toSet().orEmpty() }
}
