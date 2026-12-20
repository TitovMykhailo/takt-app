package app.takt.data

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.Foundation.dataWithBytes
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.posix.memcpy

/** iOS: the app's Documents folder (excluded from nothing; backed up by iCloud backup like any app data). */
actual fun createPlatformStorage(): PlatformStorage {
    val docs = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).first() as String
    return PlatformStorage(
        IosDocumentStore("$docs/calendar.json"),
        IosBlobStore("$docs/blobs"),
        "Данные хранятся только на этом устройстве, в памяти приложения.",
    )
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private class IosDocumentStore(private val path: String) : DocumentStore {
    override suspend fun read(): String? {
        if (!NSFileManager.defaultManager.fileExistsAtPath(path)) return null
        val data = NSData.dataWithContentsOfFile(path) ?: throw IllegalStateException("read failed")
        return data.toByteArray().decodeToString()
    }

    override suspend fun write(text: String) {
        val ok = text.encodeToByteArray().toNSData().writeToFile(path, atomically = true)
        if (!ok) throw IllegalStateException("write failed")
    }
}

@OptIn(ExperimentalForeignApi::class)
private class IosBlobStore(private val dir: String) : BlobStore {
    private fun f(id: String) = "$dir/" + id.filter { it.isLetterOrDigit() || it == '-' }
    private fun ensure() {
        NSFileManager.defaultManager.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = null, error = null)
    }

    override suspend fun put(id: String, bytes: ByteArray) {
        ensure()
        if (!bytes.toNSData().writeToFile(f(id), atomically = true)) throw IllegalStateException("write failed")
    }

    override suspend fun get(id: String): ByteArray? = NSData.dataWithContentsOfFile(f(id))?.toByteArray()
    override suspend fun delete(id: String) {
        NSFileManager.defaultManager.removeItemAtPath(f(id), error = null)
    }

    override suspend fun ids(): Set<String> =
        NSFileManager.defaultManager.contentsOfDirectoryAtPath(dir, error = null)?.map { it as String }?.toSet().orEmpty()
}

@OptIn(ExperimentalForeignApi::class)
internal fun ByteArray.toNSData(): NSData = if (isEmpty()) NSData() else usePinned {
    NSData.dataWithBytes(it.addressOf(0), size.toULong())
}

@OptIn(ExperimentalForeignApi::class)
internal fun NSData.toByteArray(): ByteArray {
    val n = length.toInt()
    val out = ByteArray(n)
    if (n > 0) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}

