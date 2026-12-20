package app.takt.ui.theme

import androidx.compose.ui.unit.dp

/** Material touch targets: 48 × 48 dp. */
actual fun platformMetrics(): TaktMetrics = TaktMetrics(minTarget = 48.dp, iconButton = 48.dp)
