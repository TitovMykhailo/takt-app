package app.takt.ui.screens

import app.takt.domain.text.tr

import app.takt.ui.art.Tik
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.takt.domain.model.EventColor
import app.takt.ui.art.Icon
import app.takt.ui.art.TaktIcon
import app.takt.ui.components.*
import app.takt.ui.theme.*

/** Оформление: the backgrounds as live previews, two (three on wide screens) per row, plus a person's own photo. */
@Composable
fun ThemeScreen() {
    val m = LocalModel.current
    val data by m.data.collectAsState()
    val current = data.settings.background
    val cols = if (LocalScreenWidth.current >= 600.dp) 3 else 2
    ScreenColumn {
        TopBar(tr("Оформление"), m::back)
        val keys: List<String?> = Backdrop.entries.map { it.key } + listOf(null)
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            keys.chunked(cols).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { k ->
                        if (k == null) PhotoChoice(current, Modifier.weight(1f)) else {
                            BackdropChoice(k, Backdrop.fromKey(k)!!.label, current == k, Modifier.weight(1f)) { m.setBackground(k) }
                        }
                    }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        ErrorText(m.themeError)
        Note(tr("Подскажи голосом: «Поставь фон мята»."), align = TextAlign.Center)
    }
}

@Composable
private fun BackdropChoice(key: String, label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalTaktColors.current
    val shape = RoundedCornerShape(Radius.card)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(0.78f)
                .then(if (on) Modifier.border(3.dp, c.accent, shape).padding(5.dp) else Modifier)
                .clip(RoundedCornerShape(if (on) Radius.card - 5.dp else Radius.card))
                .border(1.dp, c.line, RoundedCornerShape(if (on) Radius.card - 5.dp else Radius.card))
                .selectable(on, role = Role.RadioButton, onClick = onClick)
                .semantics { contentDescription = tr("Фон: {0}", label) },
        ) {
            BackdropLayer(key)
            MiniDay(Modifier.fillMaxSize().padding(10.dp))
            if (on) Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(26.dp).clip(CircleShape).background(c.accent), contentAlignment = Alignment.Center) {
                Icon(TaktIcon.Tick, Color.White, 14.dp, strokeWidth = 3f)
            }
        }
        BasicText(label, style = TaktType.smallStrong.copy(color = if (on) c.accentText else c.ink2, textAlign = TextAlign.Center))
    }
}

/** A person's own photo: shows it when chosen, otherwise an upload plate. Tapping always picks a new one. */
@Composable
private fun PhotoChoice(current: String, modifier: Modifier) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val on = current.startsWith("img:")
    val shape = RoundedCornerShape(Radius.card)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(0.78f)
                .then(if (on) Modifier.border(3.dp, c.accent, shape).padding(5.dp) else Modifier)
                .clip(RoundedCornerShape(if (on) Radius.card - 5.dp else Radius.card))
                .background(c.card)
                .border(1.dp, c.dashed, RoundedCornerShape(if (on) Radius.card - 5.dp else Radius.card))
                .selectable(on, role = Role.RadioButton) { m.pickBackgroundPhoto() }
                .semantics { contentDescription = if (on) tr("Своё фото, выбрать другое") else tr("Своё фото") },
            contentAlignment = Alignment.Center,
        ) {
            if (on) {
                val bmp = rememberBlobImage(current.removePrefix("img:"))
                if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(26.dp).clip(CircleShape).background(c.accent), contentAlignment = Alignment.Center) {
                    Icon(TaktIcon.Tick, Color.White, 14.dp, strokeWidth = 3f)
                }
            } else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SymbolSquare(TaktIcon.Camera, c.accentSoft, c.accentText)
                BasicText(tr("Загрузить"), style = TaktType.smallStrong.copy(color = c.accentText))
            }
        }
        BasicText(tr("Своё фото"), style = TaktType.smallStrong.copy(color = if (on) c.accentText else c.ink2, textAlign = TextAlign.Center))
    }
}

/** Two rows of tiny tiles so a preview reads as «my day on this background». */
@Composable
private fun MiniDay(modifier: Modifier) {
    val c = LocalTaktColors.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth(0.55f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(c.ink.copy(alpha = 0.7f)))
        Box(Modifier.fillMaxWidth().height(18.dp).clip(RoundedCornerShape(6.dp)).background(c.card.copy(alpha = 0.95f)))
        listOf(EventColor.Yellow to EventColor.Lime, EventColor.Gray to EventColor.Pink).forEach { (a, b) ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(a, b).forEach { col ->
                    Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(8.dp)).background(c.paint(col)).border(1.dp, c.hair, RoundedCornerShape(8.dp)))
                }
            }
        }
    }
}

/** Long press on a tile: colour in one tap, done, tomorrow, stickers, edit, delete. */
@Composable
fun QuickSheet(id: String) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    val e = data.events.firstOrNull { it.id == id } ?: return run { androidx.compose.runtime.LaunchedEffect(Unit) { m.closeQuick() } }
    app.takt.ui.nav.NavigationBack(enabled = true) { m.closeQuick() }
    BottomSheet(e.title.ifBlank { tr("Дело") }, onClose = m::closeQuick, autoFocus = m.services.keyboardFirst) {
        ColorPicker(e.color, { m.recolor(e.id, it) })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickAction(TaktIcon.Tick, if (e.done) tr("Вернуть") else tr("Готово"), Modifier.weight(1f)) { m.toggleDone(e.id); m.closeQuick() }
            QuickAction(TaktIcon.Right, tr("На завтра"), Modifier.weight(1f)) { m.shiftDay(e.id, 1) }
            QuickAction(TaktIcon.Sticker, tr("Стикеры"), Modifier.weight(1f)) { m.quickEdit(e.id, stickers = true) }
            QuickAction(TaktIcon.Pencil, tr("Изменить"), Modifier.weight(1f)) { m.quickEdit(e.id) }
        }
        if (e.startMinute != null) Row(Modifier.fillMaxWidth().semantics { contentDescription = tr("Сдвинуть время") }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(-60 to tr("−1 ч"), -15 to tr("−15 мин"), 15 to tr("+15 мин"), 60 to tr("+1 ч")).forEach { (min, label) ->
                SecondaryChip(label, Modifier.weight(1f)) { m.nudge(e.id, min) }
            }
        }
        Note(tr("Совет: удерживай плитку и перетащи её на другой день."), Modifier.padding(horizontal = 4.dp))
        TextAction(tr("Удалить"), { m.closeQuick(); m.delete(e.id) }, Modifier.align(Alignment.CenterHorizontally), color = c.danger, icon = TaktIcon.Trash)
    }
}

@Composable
internal fun QuickAction(icon: TaktIcon, label: String, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalTaktColors.current
    Column(
        modifier.card().tactile(RoundedCornerShape(Radius.card), onClick = onClick).padding(vertical = 12.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(Radius.inner)).background(c.accentSoft), contentAlignment = Alignment.Center) { Icon(icon, c.accentText, 22.dp) }
        BasicText(label, style = TaktType.caption.copy(color = c.ink2, textAlign = TextAlign.Center), maxLines = 1)
    }
}

/** Умный разбор: the three layers, the cloud key and a check button. */
@Composable
fun AiScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    val s = data.settings
    val cloud = m.cloud(s)
    val provider = app.takt.logic.CloudProvider.of(cloud.provider)
    ScreenColumn {
        TopBar(tr("ИИ и распознавание"), m::back)
        m.services.phoneAi?.let { PhoneAiCard(it) }
        Card(padding = 16.dp) {
            SwitchRow(tr("Помогать с трудными фразами"), s.smartParsing, { m.setSmartParsing(it) }, flat = true, hint = tr("Модель на устройстве — для каждой фразы, облако — только для трудных"))
            SwitchRow(tr("Голос сам начинает и заканчивает"), s.voiceAuto, { m.setVoiceAuto(it) }, flat = true)
            SwitchRow(
                tr("Запоминать длительность"), s.learnDurations, { m.setLearnDurations(it) }, flat = true,
                hint = tr("Сколько обычно длятся твои дела — по прошлым делам и твоим правкам. Только на этом устройстве."),
            )
        }
        // Apple's model reads neither Russian nor Ukrainian: shown only where it works.
        m.services.localModel?.let { model ->
            val av = androidx.compose.runtime.remember { model.availability() }
            if (av is app.takt.domain.contracts.Availability.Available) Card(padding = 16.dp) {
                CardTitle(model.name)
                Note(tr("Бесплатно и без интернета"), Modifier.padding(horizontal = 4.dp))
            }
        }
        Card(padding = 16.dp) {
            CardTitle(tr("ИИ в облаке"))
            PickerRow(
                tr("Сервис"), app.takt.logic.CloudProvider.entries.map { it to it.label }, provider,
                { p -> m.updateCloud { it.copy(provider = p.key, model = "") }; m.cloudStatus = null },
            )
            if (provider == app.takt.logic.CloudProvider.Custom) {
                TaktTextField(cloud.url, { v -> m.updateCloud { it.copy(url = v.trim()) }; m.cloudStatus = null }, tr("Адрес"), surface = FieldSurface.Card, placeholder = "https://…/v1/chat/completions", keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri, maxLength = 300)
            }
            TaktTextField(cloud.key, { v -> m.updateCloud { it.copy(key = v.trim()) }; m.cloudStatus = null }, tr("Ключ API"), surface = FieldSurface.Card, placeholder = tr("Вставь ключ"), secret = true, maxLength = 300)
            if (provider.keyPage.isNotEmpty()) Note(tr("Бесплатный ключ: {0}", provider.keyPage), Modifier.padding(horizontal = 4.dp))
            // The model name matters only to those who know it: hidden unless asked (or required for «Свой адрес»).
            if (provider == app.takt.logic.CloudProvider.Custom) TaktTextField(cloud.model, { v -> m.updateCloud { it.copy(model = v.trim()) }; m.cloudStatus = null }, tr("Модель"), surface = FieldSurface.Card, placeholder = provider.defaultModel.ifEmpty { tr("Название модели") }, maxLength = 120)
            else Disclosure(tr("Дополнительно")) { TaktTextField(cloud.model, { v -> m.updateCloud { it.copy(model = v.trim()) }; m.cloudStatus = null }, tr("Модель"), surface = FieldSurface.Card, placeholder = provider.defaultModel.ifEmpty { tr("Название модели") }, maxLength = 120) }
            PrimaryButton(if (m.cloudChecking) tr("Проверяю…") else tr("Проверить"), m::checkCloud, style = ButtonStyle.White, enabled = !m.cloudChecking && cloud.key.isNotBlank())
            m.cloudStatus?.let { Note(it, Modifier.padding(horizontal = 4.dp).semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite }, color = c.ink2) }
            if (cloud.key.isNotBlank()) SwitchRow(tr("Использовать облако"), cloud.enabled, { v -> m.updateCloud { it.copy(enabled = v) } }, flat = true)
            // Privacy: by default only phrases the rules are unsure about leave the device.
            if (cloud.key.isNotBlank() && cloud.enabled) SwitchRow(
                tr("Отправлять каждую фразу"), cloud.everyPhrase, { v -> m.updateCloud { it.copy(everyPhrase = v) } }, flat = true,
                hint = tr("Точнее, но каждая фраза уходит в облако. Выключено — только трудные."),
            )
        }
        Disclosure(tr("Что уходит в облако")) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(TaktIcon.Lock, c.mutedBg, 18.dp)
                Note(tr("Только трудная фраза, названия ближайших дел и текст встречи для пересказа. ") + if (m.services.secrets != null) tr("Ключ лежит в Связке ключей iPhone.") else tr("Ключ хранится на этом устройстве."))
            }
        }
    }
}

/** Covers the app until Face ID / the device code succeeds. */
@Composable
fun LockScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val label = m.lockLabel() ?: tr("коду")
    // Takes every touch so nothing under it can be tapped.
    Box(
        Modifier.fillMaxSize().background(c.bg)
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } },
        contentAlignment = Alignment.Center,
    ) {
        BackdropLayer(LocalBackdrop.current)
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(32.dp)) {
            Tik(Modifier.size(120.dp).bob(), face = true)
            BasicText(tr("Такт закрыт"), style = TaktType.h2, modifier = Modifier.semantics { heading() })
            PrimaryButton(if (m.unlocking) tr("Жду…") else tr("Открыть по {0}", label), m::unlock, enabled = !m.unlocking, icon = TaktIcon.Lock)
        }
    }
}

/** Звуки и напоминания: everything quiet by design, two switches and one choice. */
@Composable
fun AlertsScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    val s = data.settings
    androidx.compose.runtime.LaunchedEffect(Unit) { m.refreshRemindersState() }
    ScreenColumn {
        TopBar(tr("Напоминания и звуки"), m::back)
        FormGroup(rows = listOfNotNull(
            if (m.services.sound != null) ({ SwitchRow(tr("Звуки"), s.sounds, { m.setSounds(it) }, flat = true, hint = tr("Тихие, молчат в беззвучном")) }) else null,
            if (m.services.reminders != null) ({
                PickerRow(
                    tr("Напомнить до начала"),
                    listOf(0 to tr("Не надо"), 5 to tr("За 5 мин"), 10 to tr("За 10 мин"), 30 to tr("За 30 мин"), 60 to tr("За час")),
                    s.remindBefore, { m.setRemindBefore(it) },
                )
            }) else null,
            if (m.services.reminders != null) ({ SwitchRow(tr("Утром план на день"), s.morningDigest, { m.setMorningDigest(it) }, flat = true) }) else null,
            if (m.services.reminders != null) ({ SwitchRow(tr("Вечером «Как прошёл день?»"), s.eveningDigest, { m.setEveningDigest(it) }, flat = true) }) else null,
            if (m.services.reminders != null && m.services.liveActivity != null) ({ SwitchRow(tr("Текущее дело на экране блокировки"), s.liveActivity, { m.setLiveActivity(it) }, flat = true) }) else null,
        ))
        if (m.remindersOn == false) Note(tr("Уведомления выключены: Настройки iPhone › Такт › Уведомления."), Modifier.padding(horizontal = 4.dp), color = c.ink2)
    }
}

/** Подключения: the phone's calendars, Siri/Shortcuts for ChatGPT and Claude, the Claude Desktop connector. */
@Composable
fun ConnectScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    val s = data.settings
    @Suppress("DEPRECATION") val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    ScreenColumn {
        TopBar(tr("Календари и подключения"), m::back)
        m.services.systemCalendar?.let { sys ->
            Card(padding = 16.dp) {
                CardTitle(sys.label)
                SwitchRow(tr("Показывать мои календари"), s.showSystemCalendar && sys.allowed(), { m.setShowSystemCalendar(it) }, flat = true, hint = tr("iCloud, Google, Outlook — рядом с делами"))
                if (sys.sync != null) SwitchRow(tr("Синхронизировать в обе стороны"), s.syncSystemCalendar && sys.allowed(), { m.setSyncSystemCalendar(it) }, flat = true, hint = tr("Календарь «Такт» на iPhone"))
                Disclosure {
                    Note(tr("iCloud, Google и Outlook: аккаунт добавляется в Настройках iPhone › Календарь › Учётные записи. Его события будут видны в дне, а любое дело Такта можно отправить туда с экрана события."))
                    if (sys.sync != null) Note(tr("В Календаре iPhone появится календарь «Такт». Дела Такта будут там, а что добавишь или изменишь в нём — придёт в Такт. Если правка сразу с двух сторон, побеждает Такт."))
                }
            }
        }
        if (m.services.hasShortcuts) Card(padding = 16.dp) {
            CardTitle(tr("ChatGPT, Claude и Siri"))
            Tag(tr("«Привет, Siri, добавь в Такт»"), icon = TaktIcon.Mic, bg = c.accentSoft, ink = c.accentText)
            Disclosure(tr("Как соединить с ChatGPT")) {
                Steps(
                    tr("В Командах есть действия «Добавить в Такт» и «План дня в Такте». Их можно соединить с «Спросить ChatGPT» или с другим ИИ: «распланируй мне завтра» › «Добавить в Такт»."),
                    tr("Ответ ИИ можно отправить в Такт из любого приложения: «Поделиться» › команда с действием «Добавить в Такт»."),
                )
                Note(tr("Ключи API не нужны: работают твои приложения ChatGPT и Claude. Такт показывает проверку перед добавлением."))
            }
        }
        m.services.mcpCommand?.let { cmd ->
            val config = "{\n  \"mcpServers\": {\n    \"takt\": {\n      \"command\": \"" + cmd.replace("\\", "\\\\") + "\",\n      \"args\": [\"--mcp\"]\n    }\n  }\n}"
            Card(padding = 16.dp) {
                CardTitle(tr("Коннектор для Claude Desktop"))
                Steps(
                    tr("В Claude Desktop: Настройки › Разработчик › «Изменить конфиг»."),
                    tr("Вставь этот текст и перезапусти Claude."),
                    tr("Спроси: «Что у меня завтра в Такте?» или «Добавь в Такт встречу в пятницу в 15:00»."),
                )
                BasicText(config, style = TaktType.time.copy(color = c.ink2), modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.inner)).background(c.sunken).padding(12.dp))
                PrimaryButton(tr("Скопировать"), { clip.setText(androidx.compose.ui.text.AnnotatedString(config)); m.toast.show(tr("Скопировано")) }, style = ButtonStyle.White)
                Note(tr("Коннектор работает на этом компьютере и видит только календарь Такта на нём."), Modifier.padding(horizontal = 4.dp))
            }
        }
    }
}

@Composable
private fun Steps(vararg steps: String) {
    val c = LocalTaktColors.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        steps.forEachIndexed { i, t ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(24.dp).clip(CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) {
                    BasicText((i + 1).toString(), style = TaktType.caption.copy(color = c.accentText))
                }
                BasicText(t, style = TaktType.body, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun SecondaryChip(label: String, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalTaktColors.current
    Box(
        modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(Radius.capsule)).background(c.sunken)
            .then(Modifier.tactile(RoundedCornerShape(Radius.capsule), onClick = onClick)).padding(horizontal = 4.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) { BasicText(label, style = TaktType.label.copy(color = c.ink2, textAlign = TextAlign.Center), maxLines = 1) }
}

/** The open model on the phone: download once, then it works offline in Russian, Ukrainian and English. */
@Composable
private fun PhoneAiCard(ai: app.takt.domain.contracts.PhoneAi) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    androidx.compose.runtime.LaunchedEffect(Unit) { m.refreshPhoneAi() }
    Card(padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CardTitle(tr("ИИ на телефоне"), Modifier.weight(1f))
            if (m.phoneAiState is app.takt.domain.contracts.PhoneAiState.Ready) Tag(tr("Готово"), icon = TaktIcon.Tick, bg = c.accentSoft, ink = c.accentText)
        }
        when (val st = m.phoneAiState) {
            is app.takt.domain.contracts.PhoneAiState.Unsupported -> Note(st.reason, Modifier.padding(horizontal = 4.dp))
            app.takt.domain.contracts.PhoneAiState.Missing, null -> {
                Note(tr("Русский, украинский, английский. Без интернета и бесплатно."), Modifier.padding(horizontal = 4.dp))
                PrimaryButton(tr("Скачать · {0}", sizeText(ai.megabytes)), m::downloadPhoneAi)
                Note(tr("Один раз, только по Wi-Fi. Потом работает без интернета"), Modifier.padding(horizontal = 4.dp))
            }
            is app.takt.domain.contracts.PhoneAiState.Downloading -> {
                val f = st.fraction.coerceIn(0f, 1f)
                Box(
                    Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(Radius.capsule)).background(c.sunken)
                        .semantics { progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(f, 0f..1f) },
                ) { Box(Modifier.fillMaxHeight().fillMaxWidth(f).background(c.accent)) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Wi-Fi only: at 0 % it may be waiting for Wi-Fi; the line is true either way.
                    Note(if (f <= 0f) tr("Скачается по Wi-Fi, приложение можно закрыть") else tr("Скачиваю… {0} %", (f * 100).toInt().toString()), Modifier.weight(1f).padding(horizontal = 4.dp))
                    BasicText(tr("Отменить"), style = TaktType.smallStrong.copy(color = c.accentText),
                        modifier = Modifier.clip(RoundedCornerShape(Radius.capsule)).tactile(RoundedCornerShape(Radius.capsule), label = tr("Отменить"), scale = 1f) { m.cancelPhoneAi() }.padding(8.dp))
                }
            }
            app.takt.domain.contracts.PhoneAiState.Ready -> {
                Note(tr("{0} разбирает трудные фразы и пишет итоги встреч прямо на телефоне.", ai.name), Modifier.padding(horizontal = 4.dp))
                BasicText(tr("Удалить модель"), style = TaktType.smallStrong.copy(color = c.danger),
                    modifier = Modifier.clip(RoundedCornerShape(Radius.capsule)).tactile(RoundedCornerShape(Radius.capsule), label = tr("Удалить модель"), scale = 1f) { m.removePhoneAi() }.padding(horizontal = 4.dp, vertical = 8.dp))
            }
        }
    }
}

private fun sizeText(mb: Int): String = if (mb >= 1000) {
    val g = mb / 100 / 10.0
    tr("{0} ГБ", g.toString().replace('.', if (app.takt.domain.text.Lang.en) '.' else ','))
} else tr("{0} МБ", mb.toString())
