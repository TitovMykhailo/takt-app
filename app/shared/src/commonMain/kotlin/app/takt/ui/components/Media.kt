package app.takt.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import app.takt.data.BlobStore
import app.takt.data.MemoryBlobStore
import org.jetbrains.compose.resources.decodeToImageBitmap

/** Decoded images of stored blobs, shared by tiles, previews and lists. */
class BlobImages(val store: BlobStore) {
    private val cache = HashMap<String, ImageBitmap>()
    fun cached(id: String): ImageBitmap? = cache[id]
    suspend fun load(id: String): ImageBitmap? = cache[id] ?: runCatching { store.get(id)?.decodeToImageBitmap() }.getOrNull()?.also { cache[id] = it }
    fun put(id: String, bitmap: ImageBitmap) { cache[id] = bitmap }
}

val LocalBlobImages = staticCompositionLocalOf { BlobImages(MemoryBlobStore()) }

@Composable
fun rememberBlobImage(id: String): ImageBitmap? {
    val images = LocalBlobImages.current
    var bmp by remember(id) { mutableStateOf(images.cached(id)) }
    LaunchedEffect(id) { if (bmp == null) bmp = images.load(id) }
    return bmp
}

/** Decodes picked bytes for a preview; null when the file is damaged. */
fun decodeImage(bytes: ByteArray): ImageBitmap? = runCatching { bytes.decodeToImageBitmap() }.getOrNull()
