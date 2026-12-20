package app.takt.platform

import androidx.compose.ui.graphics.ImageBitmap

/** PNG bytes of a rendered picture (the «Мой день» card). */
expect fun encodePng(image: ImageBitmap): ByteArray
