package app.takt.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.takt.domain.text.tr
import app.takt.ui.art.Icon
import app.takt.ui.art.TaktIcon
import app.takt.ui.components.ButtonStyle
import app.takt.ui.components.Card
import app.takt.ui.components.CardTitle
import app.takt.ui.components.ErrorText
import app.takt.ui.components.FieldSurface
import app.takt.ui.components.Note
import app.takt.ui.components.PrimaryButton
import app.takt.ui.components.ScreenColumn
import app.takt.ui.components.SwitchRow
import app.takt.ui.components.TaktTextField
import app.takt.ui.components.TextAction
import app.takt.ui.components.TopBar
import app.takt.ui.theme.LocalTaktColors
import app.takt.ui.theme.TaktType
import kotlinx.coroutines.launch

/**
 * «Синхронизация»: the calendar on every device of the person through the Takt server. One button to start, a code
 * to add another device, the list of devices, and the way out. Technical details stay out of sight.
 */
@Composable
fun CloudScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(m.serverOn) { if (m.serverOn) { m.loadServerDevices(); m.refreshServerConfig() } }
    ScreenColumn {
        TopBar(tr("Синхронизация"), m::back)
        if (!m.serverOn) {
            Card(padding = 16.dp) {
                CardTitle(tr("Календарь на всех устройствах"))
                Note(tr("iPhone, Android, Mac, Windows и браузер — одни и те же дела. Без интернета всё работает, изменения уйдут, когда связь вернётся."), Modifier.padding(horizontal = 4.dp))
                PrimaryButton(tr("Включить синхронизацию"), m::enableServer, enabled = !m.serverBusy, icon = TaktIcon.Cloud)
                Note(tr("Дела этого устройства станут первыми в твоём аккаунте. Ничего не удалится."), Modifier.padding(horizontal = 4.dp))
            }
            JoinCard()
        } else {
            Card(padding = 16.dp) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(TaktIcon.Cloud, c.accent, 22.dp)
                    Column(Modifier.weight(1f)) {
                        BasicText(tr("Синхронизация включена"), style = TaktType.bodyStrong)
                        Note(m.serverSummary(), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                }
                if (m.serverLocalOnly() > 0) Note(tr("Вложения больше 5 МБ остаются только на этом устройстве."), Modifier.padding(horizontal = 4.dp))
                PrimaryButton(tr("Синхронизировать сейчас"), { scope.launch { m.syncServer() } }, enabled = !m.serverSyncing, style = ButtonStyle.White)
            }
            Card(padding = 16.dp) {
                CardTitle(tr("Добавить устройство"))
                val code = m.pairCode
                if (code == null) {
                    Note(tr("Покажи код и введи его на другом устройстве в «Ещё › Синхронизация › У меня уже есть аккаунт»."), Modifier.padding(horizontal = 4.dp))
                    PrimaryButton(tr("Показать код"), m::showPairCode, enabled = !m.serverBusy, style = ButtonStyle.White)
                } else {
                    BasicText(code.chunked(4).joinToString(" "), style = TaktType.title, modifier = Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite })
                    Note(tr("Код действует 10 минут и подходит один раз."), Modifier.padding(horizontal = 4.dp))
                    TextAction(tr("Новый код"), { m.showPairCode() })
                }
            }
            Card(padding = 16.dp) {
                CardTitle(tr("Устройства"))
                if (m.serverDevices.isEmpty()) Note(tr("Загружаю…"), Modifier.padding(horizontal = 4.dp))
                m.serverDevices.forEach { d ->
                    Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            BasicText(d.name + if (d.current) tr(" — это устройство") else "", style = TaktType.body)
                            Note(platformLabel(d.platform))
                        }
                        if (!d.current) {
                            TextAction(tr("Отключить"), {
                                scope.launch {
                                    if (m.alert.confirm(tr("Отключить «{0}»?", d.name), tr("На нём останутся его дела, но синхронизироваться оно перестанет."), tr("Отключить"), tr("Оставить"))) m.removeServerDevice(d.id)
                                }
                            }, color = c.danger)
                        }
                    }
                }
            }
            if (m.serverConfig?.aiAvailable == true) {
                Card(padding = 16.dp) {
                    SwitchRow(tr("ИИ Такта для сложных фраз"), data.settings.serverAi, m::setServerAi, flat = true,
                        hint = tr("Простые фразы разбираются на устройстве. Сложные — на сервере Такта, без ключей и загрузок. Сервер Такта фразы не хранит."))
                }
            }
            LoginCard()
            Card(padding = 16.dp) {
                TextAction(tr("Выключить на этом устройстве"), {
                    scope.launch {
                        val text = if (m.serverLastWayIn())
                            tr("Это единственное устройство аккаунта, и вход по почте не настроен: вернуться в этот аккаунт потом будет нельзя. Дела останутся здесь. Если копия на сервере не нужна — лучше удали аккаунт; если нужна — сначала настрой вход по почте.")
                        else tr("Календарь останется на этом устройстве и на сервере. Включить снова можно кодом с другого устройства.")
                        if (m.alert.confirm(tr("Выключить синхронизацию?"), text, tr("Выключить"), tr("Оставить"))) m.signOutServer()
                    }
                })
                TextAction(tr("Удалить аккаунт и данные на сервере"), {
                    scope.launch {
                        if (m.alert.confirm(tr("Удалить аккаунт?"), tr("С сервера навсегда удалятся дела, файлы и все устройства аккаунта. На каждом устройстве останется его собственная копия."), tr("Удалить"), tr("Оставить"))) m.deleteServerAccount()
                    }
                }, color = c.danger, icon = TaktIcon.Trash)
            }
        }
        ErrorText(m.serverError)
        Row(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(TaktIcon.Lock, c.mutedBg, 18.dp)
            Note(tr("Связь только по HTTPS. Другие аккаунты твоих дел не видят, а сервер не пишет их в журналы."))
        }
    }
}

/** «У меня уже есть аккаунт»: a code from another device, or e-mail and password. */
@Composable
private fun JoinCard() {
    val m = LocalModel.current
    var code by remember { mutableStateOf("") }
    var byMail by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    Card(padding = 16.dp) {
        CardTitle(tr("У меня уже есть аккаунт"))
        if (!byMail) {
            TaktTextField(code, { code = it.filter(Char::isDigit).take(8) }, tr("Код с другого устройства"), surface = FieldSurface.Card, placeholder = "1234 5678", keyboardType = KeyboardType.Number, maxLength = 9)
            PrimaryButton(tr("Подключить"), { m.joinServer(code) }, enabled = code.length == 8 && !m.serverBusy, style = ButtonStyle.White)
            TextAction(tr("Войти по почте"), { byMail = true })
        } else {
            TaktTextField(email, { email = it.trim() }, tr("Почта"), surface = FieldSurface.Card, keyboardType = KeyboardType.Email, maxLength = 254)
            TaktTextField(password, { password = it }, tr("Пароль"), surface = FieldSurface.Card, secret = true, maxLength = 200)
            PrimaryButton(tr("Войти"), { m.loginServer(email, password) }, enabled = email.contains('@') && password.length >= 8 && !m.serverBusy, style = ButtonStyle.White)
            TextAction(tr("Ввести код"), { byMail = false })
        }
    }
}

/** A way back in when every device is lost: e-mail and password, optional. */
@Composable
private fun LoginCard() {
    val m = LocalModel.current
    val server = m.server ?: return
    var open by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    Card(padding = 16.dp) {
        CardTitle(tr("Вход по почте"))
        val mail = server.email
        when {
            mail != null && !open -> Note(tr("Настроен: {0}", mail), Modifier.padding(horizontal = 4.dp))
            !open -> {
                Note(tr("Необязательно. Пригодится, если потеряешь все устройства."), Modifier.padding(horizontal = 4.dp))
                TextAction(tr("Настроить"), { open = true })
            }
            else -> {
                TaktTextField(email, { email = it.trim() }, tr("Почта"), surface = FieldSurface.Card, keyboardType = KeyboardType.Email, maxLength = 254)
                TaktTextField(password, { password = it }, tr("Пароль — от 8 символов"), surface = FieldSurface.Card, secret = true, maxLength = 200)
                PrimaryButton(tr("Сохранить"), { m.setServerLogin(email, password)?.invokeOnCompletion { if (m.serverError == null) { open = false; password = "" } } }, enabled = email.contains('@') && password.length >= 8 && !m.serverBusy, style = ButtonStyle.White)
            }
        }
    }
}

private fun platformLabel(p: String): String = when (p) {
    "ios" -> "iPhone / iPad"
    "android" -> "Android"
    "macos" -> "Mac"
    "windows" -> "Windows"
    "linux" -> "Linux"
    "web" -> tr("Браузер")
    else -> tr("Устройство")
}
