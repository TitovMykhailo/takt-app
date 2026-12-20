package app.takt.logic

import androidx.compose.ui.graphics.ImageBitmap
import app.takt.platform.encodePng
import kotlin.test.Test
import kotlin.test.assertEquals

class PngTest {
    @Test
    fun picturesBecomePng() {
        val bytes = encodePng(ImageBitmap(36, 64))
        assertEquals(listOf(0x89, 0x50, 0x4E, 0x47), bytes.take(4).map { it.toInt() and 0xFF })
    }
}
