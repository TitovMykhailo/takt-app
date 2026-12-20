package app.takt

import app.takt.domain.text.tr
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyShortcut
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.MenuBar
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.takt.platform.desktopServices
import app.takt.ui.nav.Route
import app.takt.ui.screens.AppModel
import java.awt.Dimension

/**
 * Desktop entry point. `--demo` fills an empty calendar with the demo day.
 * `--mcp` starts no window: Takt answers as a Claude Desktop connector (MCP over stdin/stdout).
 */
fun main(args: Array<String>) {
    if ("--mcp" in args) return app.takt.platform.runMcpStdio()
    window(args)
}

private fun window(args: Array<String>) = application {
    val demo = "--demo" in args
    val state = rememberWindowState(size = DpSize(430.dp, 900.dp))
    var model by remember { mutableStateOf<AppModel?>(null) }
    Window(onCloseRequest = ::exitApplication, title = tr("Такт"), state = state) {
        window.minimumSize = Dimension(320, 560)
        val services = remember { desktopServices { window } }
        val mac = System.getProperty("os.name").startsWith("Mac")
        fun shortcut(key: Key, shift: Boolean = false) = if (mac) KeyShortcut(key, meta = true, shift = shift) else KeyShortcut(key, ctrl = true, shift = shift)
        MenuBar {
            Menu(tr("Файл"), mnemonic = if (app.takt.domain.text.Lang.en) 'F' else 'Ф') {
                Item(tr("Новое событие"), shortcut = shortcut(Key.N), enabled = model != null) { model?.let { it.nav.reset(Route.Day); it.newEvent() } }
                Item(tr("Голосом"), shortcut = shortcut(Key.N, shift = true), enabled = model != null) { model?.let { it.nav.reset(Route.Day); it.openVoice() } }
                Item(tr("Фото заметки"), enabled = model != null) { model?.let { it.nav.reset(Route.Day); it.openScan() } }
                Separator()
                Item(tr("Перенос календаря"), shortcut = shortcut(Key.E), enabled = model != null) { model?.let { it.nav.reset(Route.Profile); it.openTransfer("transfer") } }
            }
            Menu(tr("Вид"), mnemonic = if (app.takt.domain.text.Lang.en) 'V' else 'В') {
                Item(tr("Мой день"), shortcut = shortcut(Key.One), enabled = model != null) { model?.nav?.reset(Route.Day) }
                Item(tr("Календарь на месяц"), shortcut = shortcut(Key.Two), enabled = model != null) { model?.let { it.nav.reset(Route.Day); it.openMonth("month") } }
                Item(tr("Статистика"), shortcut = shortcut(Key.Three), enabled = model != null) { model?.let { it.nav.reset(Route.Day); it.nav.push(Route.Stats, "stats") } }
                Item(tr("Профиль"), shortcut = shortcut(Key.Four), enabled = model != null) { model?.nav?.reset(Route.Profile) }
                Separator()
                Item(tr("Сегодня"), shortcut = shortcut(Key.T), enabled = model != null) { model?.let { it.day = it.today; it.nav.reset(Route.Day) } }
            }
        }
        TaktApp(services, demo = demo) { model = it }
    }
}
