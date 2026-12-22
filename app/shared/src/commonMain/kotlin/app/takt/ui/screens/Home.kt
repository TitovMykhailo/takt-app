package app.takt.ui.screens

import app.takt.domain.text.tr

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.takt.domain.model.*
import app.takt.domain.text.Ru
import app.takt.domain.time.Days
import app.takt.ui.art.*
import app.takt.ui.components.*
import app.takt.ui.nav.*
import app.takt.ui.theme.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import app.takt.ui.art.Icon
import kotlinx.datetime.LocalDate

/**
 * 01 Первый запуск, step 1 of 3: what Takt does in one line, an example of a spoken phrase turning into a
 * day, and one action — «Рассказать о делах» (or type). No sign-up, no settings, no tour.
 */
@Composable
fun StartScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val pad = screenPad()
    val s = safe()
    BoxWithConstraints(Modifier.fillMaxSize().cobalt(c)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
                .padding(top = s.calculateTopPadding() + 12.dp, bottom = s.calculateBottomPadding() + 16.dp)
                .padding(horizontal = pad),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.widthIn(max = 540.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    StepLabel(1, Modifier.weight(1f))
                    TextAction(tr("Пропустить"), m::skipStart, color = Color.White)
                }
                // The promise in one line: Takt keeps the schedule. Meetings and the rest are extras found later.
                BasicText(tr("Скажи — и день\nрасписан"), style = TaktType.title.copy(color = Color.White), modifier = Modifier.semantics { heading() })
                BasicText(
                    tr("Расскажи, что нужно сделать. Такт сам распределит дела по времени."),
                    style = TaktType.body.copy(color = Color.White.copy(alpha = 0.9f)),
                )
            }
            // A plan from last time that was not saved comes first: nothing typed is lost by closing the app.
            if (!m.planDraft.isEmpty) Box(Modifier.padding(vertical = 24.dp).widthIn(max = 420.dp).fillMaxWidth()) { DraftCard() }
            else StartExample(Modifier.padding(vertical = 24.dp).widthIn(max = 420.dp).fillMaxWidth())
            Column(Modifier.widthIn(max = 540.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                PrimaryButton(tr("Рассказать о делах"), { m.start() }, style = ButtonStyle.OnCobalt, icon = TaktIcon.Mic)
                TextAction(tr("Ввести текстом"), { m.start(typed = true) }, color = Color.White, icon = TaktIcon.Pencil)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(TaktIcon.Lock, Color.White, 18.dp)
                    BasicText(tr("Твои записи хранятся на этом устройстве"), style = TaktType.small.copy(color = Color.White))
                }
                StartLanguages()
            }
        }
    }
}

/**
 * The language on the first screen, without a step of its own: the app starts in the system's language (English
 * when it is none of the three), and one tap here changes it. Each name is in its own language, so it is found.
 */
@Composable
private fun StartLanguages() {
    val m = LocalModel.current
    val now = app.takt.domain.text.Lang.current
    Row(
        Modifier.padding(top = 16.dp).semantics { contentDescription = "Language · Мова · Язык" },
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf("uk" to "Українська", "en" to "English", "ru" to "Русский").forEach { (code, label) ->
            val on = code == now
            Box(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
                    .background(if (on) Color.White.copy(alpha = 0.22f) else Color.Transparent)
                    .semantics { selected = on; role = Role.Tab }
                    .clickable { m.setLanguage(code) }.padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { BasicText(label, style = TaktType.small.copy(color = Color.White, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)) }
        }
    }
    // Large text on the first screen too: someone who reads poorly should not have to find it in the settings first.
    val scale = m.data.collectAsState().value.settings.textScale
    val big = scale >= 1.29f
    Box(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
            .background(if (big) Color.White.copy(alpha = 0.22f) else Color.Transparent)
            .semantics { selected = big; role = Role.Switch; contentDescription = tr("Крупный текст") }
            .clickable { m.setTextScale(if (big) 1f else 1.3f) }.padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) { BasicText(tr("Аа  Крупный текст"), style = TaktType.small.copy(color = Color.White, fontWeight = if (big) FontWeight.SemiBold else FontWeight.Normal)) }
}

/** «1 из 3» over the cobalt steps of the first run. */
@Composable
fun StepLabel(n: Int, modifier: Modifier = Modifier) {
    BasicText(tr("{0} из 3", n), style = TaktType.smallStrong.copy(color = Color.White.copy(alpha = 0.85f)), modifier = modifier)
}

/** A said phrase and the day it becomes: the value shown, not described. Tik peeks over the card. */
@Composable
private fun StartExample(modifier: Modifier) {
    val c = LocalTaktColors.current
    Box(modifier.semantics(mergeDescendants = true) {}) {
        Column(Modifier.padding(top = 28.dp).fillMaxWidth().card().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.clip(RoundedCornerShape(Radius.inner)).background(c.accentSoft).padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(TaktIcon.Mic, c.accentText, 18.dp)
                BasicText(tr("«Завтра стоматолог в 10, купить хлеб и позвонить маме»"), style = TaktType.small.copy(color = c.accentText), modifier = Modifier.weight(1f))
            }
            listOf(
                Triple("10:00", tr("Стоматолог"), EventColor.Sky),
                Triple("12:00", tr("Купить хлеб"), EventColor.Lime),
                Triple("18:00", tr("Позвонить маме"), EventColor.Yellow),
            ).forEach { (time, title, col) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BasicText(time, style = TaktType.time.copy(color = c.ink2), modifier = Modifier.width(52.dp))
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(Radius.inner)).background(c.paint(col)).padding(horizontal = 12.dp, vertical = 10.dp),
                    ) { BasicText(title, style = TaktType.bodyStrong.copy(color = Palette.onPaint)) }
                }
            }
        }
        Tik(Modifier.align(Alignment.TopEnd).padding(end = 8.dp).size(60.dp, 57.dp).bob(4f))
    }
}

/** 02 Мой день: header, week strip, 2 × N tiles, the flexible group, the empty state. */
@Composable
fun DayScreen(modifier: Modifier = Modifier) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    val day = m.day
    val list = m.eventsOn(day, data.events)
    val timed = list.filter { it.startMinute != null }
    val flex = list.filter { it.startMinute == null }
    val drag = remember { TileDrag() }
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val drop: (app.takt.domain.model.TaktEvent, LocalDate) -> Unit = { e, d -> m.moveToDay(e.id, d) }
    Box(modifier.onGloballyPositioned { origin = it.positionInRoot() }) {
    ScreenColumn(Modifier, reserveBottom = DockHeight, backdrop = true) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(Radius.inner))
                    .clickable(role = Role.Button, onClickLabel = tr("Открыть календарь на месяц")) { m.openMonth("month") }
                    .returnFocus("month")
                    .padding(4.dp),
            ) {
                val name = data.settings.name
                BasicText(
                    when {
                        day == m.today && name.isNotBlank() -> tr("Привет, {0}!", name)
                        day == m.today -> tr("Сегодня") + ", " + Ru.weekdayOf(day.dayOfWeek)
                        day == Days.shift(m.today, 1) -> tr("Завтра") + ", " + Ru.weekdayOf(day.dayOfWeek)
                        day == Days.shift(m.today, -1) -> tr("Вчера") + ", " + Ru.weekdayOf(day.dayOfWeek)
                        else -> Ru.capitalize(Ru.weekday(day))
                    },
                    // ink2, not muted: the line sits on a chosen background as well.
                    style = TaktType.smallStrong.copy(color = c.ink2),
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    BasicText(Ru.dayMonth(day), style = TaktType.title, modifier = Modifier.semantics { heading(); if (day == m.today) stateDescription = tr("сегодня") })
                    Icon(TaktIcon.Down, c.muted, 20.dp)
                }
            }
            IconButton(TaktIcon.Search, tr("Поиск"), { m.nav.push(Route.Search, "search") }, Modifier.returnFocus("search"))
        }
        WeekStrip(day, m.today, data.events.map { it.date }.toSet(), onPick = { m.day = it }, load = remember(data.events) { app.takt.logic.Load.minutes(data.events) })
        if (day == m.today) NowStrip(list)
        if (!m.planDraft.isEmpty) DraftCard()
        m.answer?.takeIf { it.date == day }?.let { Answer(it, list) }
        // «Не успел раньше»: what the last days left undone, on today only.
        if (day == m.today) {
            val left = remember(data, m.today) { m.leftovers }
            if (left.isNotEmpty()) Leftovers(left)
        }
        if (list.isEmpty()) {
            DayEmpty(day)
        } else {
            PlanTitle(list.count { it.done }, list.size)
            if (timed.isNotEmpty()) PlanList(timed, day, drag, drop, now = if (day == m.today) m.secondOfDay() / 60 else null)
            if (flex.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BasicText(tr("Без времени"), style = TaktType.h3, modifier = Modifier.semantics { heading() })
                    Tag(flex.size.toString(), bg = c.accentSoft, ink = c.accentText)
                    Spacer(Modifier.weight(1f))
                    if (day >= m.today && flex.any { !it.done }) TextAction(tr("Найти время"), { m.findTime(flex.filter { !it.done }.map { it.id }) }, icon = TaktIcon.Plan)
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    flex.forEachIndexed { i, e -> DayTile(e, i + timed.size, day, drag, drop) }
                }
                // The planner with its own hours and order, for those who want to choose.
                if (day >= m.today && flex.count { !it.done } > 1) TextAction(tr("Свои часы и порядок"), { m.openPlan("plan") }, Modifier.align(Alignment.CenterHorizontally))
            }
            if (list.all { it.done }) AllDone(day)
        }
        // Events of the phone's own calendars (iCloud, Google…), read-only.
        val foreign = remember(day, data, m.foreignTick) { m.foreignOn(day, data.settings, data.events) }
        if (foreign.isNotEmpty()) ForeignList(foreign)
        // An extra, under the plan: the day itself always comes first.
        if (m.showMeetingIntro) MeetingIntro()
        // The journal page of the day: today and earlier days, never the future.
        // (A written page only: the journal itself lives in «Ещё».)
        if (day <= m.today) {
            val page = m.page(day, data)
            if (!page.isEmpty) Box(Modifier.returnFocus("page")) { PageSummary(page, onOpen = { m.openPage(day, "page") }) }
        }
    }
    ConfettiBurst(m.cheers)
    if (drag.id != null) {
        DropBar(drag, day, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 560.dp))
        DragGhost(drag, origin)
    }
    }
}

/** «Встречи — тоже в календарь»: record a conversation or open a ready example. */
@Composable
private fun MeetingIntro() {
    val m = LocalModel.current
    Column(
        Modifier.fillMaxWidth().appear(0, "intro").card(color = LocalTaktColors.current.paint(EventColor.Sky)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.7f)), contentAlignment = Alignment.Center) {
                Icon(TaktIcon.Transcribe, Palette.onPaint, 22.dp)
            }
            BasicText(tr("Встречи — тоже в календарь"), style = TaktType.h3.copy(color = Palette.onPaint), modifier = Modifier.weight(1f).semantics { heading() })
            IconButton(TaktIcon.Close, tr("Скрыть"), m::closeMeetingIntro, style = IconStyle.Plain, tint = Palette.onPaint2)
        }
        BasicText(
            tr("Запиши разговор — Такт сделает текст и задачи и поставит их в день."),
            style = TaktType.body.copy(color = Palette.onPaint2),
        )
        PrimaryButton(tr("Записать встречу"), { m.openMeeting(null, "intro") }, icon = TaktIcon.Mic)
        TextAction(tr("Посмотреть пример"), m::openExampleMeeting, Modifier.align(Alignment.CenterHorizontally), color = Palette.onPaint, icon = TaktIcon.Play)
    }
}

/** The answer to a question by voice: free windows of the day (tap one to plan there) or what is planned. */
@Composable
private fun Answer(q: app.takt.logic.Ask.Question, list: List<app.takt.domain.model.TaktEvent>) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val label = when (q.date) {
        m.today -> tr("Сегодня")
        app.takt.domain.time.Days.shift(m.today, 1) -> tr("Завтра")
        else -> Ru.weekday(q.date)
    } + ", " + Ru.dayMonth(q.date)
    Column(
        Modifier.fillMaxWidth().appear(0, "answer-${q.kind}-${q.date}").smoothSize().card(color = LocalTaktColors.current.paint(EventColor.Lime)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                BasicText(
                    if (q.kind == app.takt.logic.Ask.Kind.Free) tr("Свободное время") else tr("В планах"),
                    style = TaktType.h3.copy(color = Palette.onPaint), modifier = Modifier.semantics { heading() },
                )
                BasicText(label, style = TaktType.small.copy(color = Palette.onPaint2))
            }
            IconButton(TaktIcon.Close, tr("Скрыть"), { m.answer = null }, style = IconStyle.Plain, tint = Palette.onPaint2)
        }
        when (q.kind) {
            app.takt.logic.Ask.Kind.Free -> {
                val windows = remember(m.data.value, q) { m.freeWindows(q.date) }
                if (windows.isEmpty()) BasicText(tr("Свободных окон нет — день плотный."), style = TaktType.body.copy(color = Palette.onPaint))
                windows.forEach { w ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.7f))
                            .clickable(onClickLabel = tr("Запланировать")) { m.planAt(q.date, w.start) }.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText(Ru.time(w.start) + "–" + Ru.time(w.end), style = TaktType.bodyStrong.copy(color = Palette.onPaint), modifier = Modifier.weight(1f))
                        BasicText(Ru.duration(w.minutes), style = TaktType.small.copy(color = Palette.onPaint2))
                        Icon(TaktIcon.Plus, Palette.onPaint, 18.dp, Modifier.padding(start = 8.dp))
                    }
                }
            }
            app.takt.logic.Ask.Kind.Agenda -> {
                if (list.isEmpty()) BasicText(tr("Ничего не запланировано — день свободен."), style = TaktType.body.copy(color = Palette.onPaint))
                else BasicText(
                    tr("{0}, первое — {1}", Ru.plural(list.size, Ru.TASKS), list.firstOrNull { it.startMinute != null }?.let { Ru.time(it.startMinute!!) + " " + it.title } ?: list.first().title),
                    style = TaktType.body.copy(color = Palette.onPaint),
                )
                val free = remember(m.data.value, q) { m.freeWindows(q.date).sumOf { it.minutes } }
                if (list.isNotEmpty()) BasicText(tr("Свободно: {0}", Ru.duration(free)), style = TaktType.small.copy(color = Palette.onPaint2))
            }
        }
    }
}

/** Undone plans of the last days: carry them to today, mark them done, or put the question off till tomorrow. */
@Composable
private fun Leftovers(list: List<app.takt.domain.model.TaktEvent>) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    Column(
        Modifier.fillMaxWidth().appear(0, "leftovers").smoothSize().card().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(LocalTaktColors.current.paint(EventColor.Yellow)), contentAlignment = Alignment.Center) {
                Icon(TaktIcon.Time, Palette.deep(EventColor.Yellow), 22.dp)
            }
            Column(Modifier.weight(1f)) {
                BasicText(tr("Планы изменились?"), style = TaktType.h3.copy(color = c.ink), modifier = Modifier.semantics { heading() })
                BasicText(tr("С прошлых дней осталось: {0}", Ru.plural(list.size, Ru.TASKS)), style = TaktType.small)
            }
        }
        list.take(3).forEach { e ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(Palette.deep(e.color)))
                BasicText(e.title, style = TaktType.body.copy(color = c.ink), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                BasicText(Ru.weekdayOf(e.date.dayOfWeek) + (e.startMinute?.let { " · " + Ru.time(it) } ?: ""), style = TaktType.small)
            }
        }
        if (list.size > 3) BasicText(tr("и ещё {0}", list.size - 3), style = TaktType.small)
        PrimaryButton(tr("Перенести на сегодня"), m::carryLeftovers)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            TextAction(tr("Уже сделано"), m::leftoversDone)
            TextAction(tr("Решу позже"), m::hideLeftovers)
        }
    }
}

/** «План на день» with «2 из 6 выполнено» and a thin bar: the day at a glance, nothing to tap. */
@Composable
private fun PlanTitle(done: Int, total: Int) {
    val c = LocalTaktColors.current
    val f by androidx.compose.animation.core.animateFloatAsState(
        if (total == 0) 0f else done.toFloat() / total,
        if (LocalTaktSettings.current.reduceMotion) androidx.compose.animation.core.snap() else androidx.compose.animation.core.spring(dampingRatio = 0.7f),
    )
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp).semantics(mergeDescendants = true) { contentDescription = tr("План на день, выполнено {0} из {1}", done, total) },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Large text: the count goes under the title instead of squeezing it word by word.
        if (largeText()) {
            BasicText(tr("План на день"), style = TaktType.h3, modifier = Modifier.semantics { heading() })
            BasicText(tr("{0} из {1} выполнено", done, total), style = TaktType.small.copy(color = c.ink2))
        } else Row(verticalAlignment = Alignment.Bottom) {
            BasicText(tr("План на день"), style = TaktType.h3, modifier = Modifier.weight(1f).semantics { heading() })
            BasicText(tr("{0} из {1} выполнено", done, total), style = TaktType.small.copy(color = c.ink2))
        }
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(c.sunken)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(f).clip(CircleShape).background(if (done == total) Palette.lime else c.accent))
        }
    }
}

/** The day's events one under another by time, with the free time between them said aloud. */
@Composable
private fun PlanList(events: List<app.takt.domain.model.TaktEvent>, day: LocalDate, drag: TileDrag, drop: (app.takt.domain.model.TaktEvent, LocalDate) -> Unit, now: Int?) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        var end: Int? = null
        events.forEachIndexed { i, e ->
            val start = e.startMinute ?: 0
            // A free stretch of 30 minutes or more is shown, so the day does not look packed to the minute.
            end?.let { prev -> if (start - prev >= 30 && (now == null || start > now)) FreeGap(maxOf(prev, now ?: 0), start, fromNow = now != null && now > prev) }
            DayTile(e, i, day, drag, drop)
            end = maxOf(end ?: 0, start + e.durationMin)
        }
    }
}

@Composable
private fun DayTile(e: app.takt.domain.model.TaktEvent, index: Int, day: LocalDate, drag: TileDrag, drop: (app.takt.domain.model.TaktEvent, LocalDate) -> Unit) {
    val m = LocalModel.current
    EventTile(
        e, Modifier.fillMaxWidth().appear(index, day).returnFocus("tile-${e.id}"),
        onOpen = { m.openDetail(e.id, "tile-${e.id}") }, onToggle = { m.toggleDone(e.id) }, onLongPress = { m.openQuick(e.id) },
        people = if (e.people.isEmpty()) emptyList() else m.peopleOf(e),
        drag = drag.handle(e, { d -> drop(e, d) }, { m.openQuick(e.id) }),
        row = true,
    )
}

/** «У тебя остался незавершённый план»: what was not saved, never lost silently. */
@Composable
internal fun DraftCard() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val d = m.planDraft
    Card(Modifier.fillMaxWidth().semantics(mergeDescendants = false) { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite }) {
        BasicText(tr("У тебя остался незавершённый план"), style = TaktType.h3, modifier = Modifier.semantics { heading() })
        BasicText(m.draftSummary(d), style = TaktType.body.copy(color = c.ink2))
        PrimaryButton(tr("Продолжить"), m::continueDraft, radius = Radius.inner)
        PrimaryButton(tr("Начать заново"), m::discardDraft, style = ButtonStyle.White, radius = Radius.inner)
    }
}

/** «Свободно · 1 ч 20 мин» between two events. */
@Composable
private fun FreeGap(from: Int, to: Int, fromNow: Boolean = false) {
    val c = LocalTaktColors.current
    if (to - from < 30) return
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.weight(1f).height(1.dp).background(c.line))
        // Counted from now once the gap has begun: say so, or «1 ч» between 10:00 and 13:00 looks wrong.
        BasicText(if (fromNow) tr("Ещё свободно · {0}", Ru.duration(to - from)) else tr("Свободно · {0}", Ru.duration(to - from)), style = TaktType.small.copy(color = c.muted))
        Box(Modifier.weight(1f).height(1.dp).background(c.line))
    }
}

/** An empty day says what to do next: tell the plans (or type them). */
@Composable
private fun DayEmpty(day: LocalDate) {
    val m = LocalModel.current
    if (day < m.today) { EmptyState(tr("В этот день ничего не было"), tr("Можно открыть сегодня или другой день.")); return }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        EmptyState(
            if (day == m.today) tr("Пока ничего не запланировано") else tr("Свободный день"),
            tr("Расскажи, что нужно сделать. Такт найдёт время для каждого дела."),
        )
        PrimaryButton(tr("Рассказать о делах"), m::quickVoice, icon = TaktIcon.Mic)
        TextAction(tr("Ввести текстом"), { m.openVoice(typed = true) }, Modifier.align(Alignment.CenterHorizontally), icon = TaktIcon.Pencil)
        // An empty today after planning tomorrow must not look like the plan is gone.
        if (day == m.today) {
            val tomorrow = Days.shift(m.today, 1)
            val n = m.data.collectAsState().value.events.count { it.date == tomorrow }
            if (n > 0) TextAction(tr("На завтра уже {0} — открыть", Ru.plural(n, Ru.TASKS)), { m.day = tomorrow }, Modifier.align(Alignment.CenterHorizontally), icon = TaktIcon.Calendar)
        }
    }
}

/** Everything done: rest, or look at tomorrow. */
@Composable
private fun AllDone(day: LocalDate) {
    val m = LocalModel.current
    Row(
        Modifier.fillMaxWidth().appear(0, "done-$day").card(color = Palette.lime).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BasicText(if (day == m.today) tr("На сегодня всё") else tr("Всё сделано"), style = TaktType.h3.copy(color = Palette.onPaint), modifier = Modifier.semantics { heading() })
            BasicText(tr("Можно отдохнуть."), style = TaktType.body.copy(color = Palette.onPaint2))
            if (day == m.today) TextAction(tr("Посмотреть завтра"), { m.day = Days.shift(m.today, 1) }, color = Palette.onPaint)
        }
        Tik(Modifier.size(64.dp, 61.dp).bob(5f, 900), face = false)
    }
}

/** White card with seven dates; selected in a cobalt capsule with a bottom edge; a dot marks days with events. */
@Composable
fun WeekStrip(day: LocalDate, today: LocalDate, busy: Set<LocalDate>, onPick: (LocalDate) -> Unit, load: Map<LocalDate, Int> = emptyMap()) {
    val c = LocalTaktColors.current
    val start = Days.weekStart(day)
    var drag by remember { mutableStateOf(0f) }
    val tight = narrow()
    Row(
        Modifier.fillMaxWidth().bleed(if (tight) 12.dp else 0.dp).card().padding(if (tight) 2.dp else 8.dp)
            .pointerInput(day) {
                detectHorizontalDragGestures(
                    onDragEnd = { if (drag < -60) onPick(Days.shift(day, 7)) else if (drag > 60) onPick(Days.shift(day, -7)); drag = 0f },
                ) { _, d -> drag += d }
            }
            .semantics { contentDescription = tr("Неделя") },
        horizontalArrangement = Arrangement.spacedBy(if (tight) 0.dp else 4.dp),
    ) {
        (0 until 7).forEach { i ->
            val d = Days.shift(start, i)
            val on = d == day
            val shape = RoundedCornerShape(Radius.button)
            val reduce = LocalTaktSettings.current.reduceMotion
            val fill by androidx.compose.animation.animateColorAsState(if (on) c.accent else c.accent.copy(alpha = 0f), if (reduce) androidx.compose.animation.core.snap() else androidx.compose.animation.core.tween(220))
            Column(
                Modifier.weight(1f).heightIn(min = 72.dp)
                    .bounceOn(on, peak = 1.08f)
                    .then(if (on) Modifier.liftShadow(shape, c.accentEdge, c.dark) else Modifier)
                    .clip(shape)
                    .background(fill)
                    .selectable(on, role = Role.Tab) { onPick(d) }
                    .semantics { contentDescription = Ru.weekday(d) + ", " + Ru.dayMonth(d) + (if (d == today) tr(", сегодня") else "") + (if (d in busy) tr(", есть дела") else "") }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                BasicText(d.day.toString(), style = TaktType.h3.copy(color = if (on) Color.White else if (d == today) c.accentText else c.ink, textAlign = TextAlign.Center))
                BasicText(Days.weekNames[i], style = TaktType.caption.copy(color = if (on) Color.White.copy(alpha = 0.9f) else c.muted))
                // The dot takes the day's load colour, so a heavy day is visible in the week too.
                val lc = app.takt.logic.Load.color(app.takt.logic.Load.level(load[d] ?: 0))
                Box(Modifier.size(if (lc != null && !on) 8.dp else 6.dp).clip(CircleShape).background(if (d in busy) (if (on) Color.White else lc?.let { Palette.deep(it) } ?: c.accent) else Color.Transparent))
            }
        }
    }
}

/** 03 Календарь на месяц: month title with arrows, the 7-column grid, a lime summary card with Tik. */
@Composable
fun MonthScreen(modifier: Modifier = Modifier, embedded: Boolean = false) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    val month = m.month
    val counts = data.events.groupingBy { it.date }.eachCount()
    val load = remember(data.events) { app.takt.logic.Load.minutes(data.events) }
    // Beside the day: the month follows the day picked there.
    if (embedded) LaunchedEffect(m.day) { m.month = Days.monthStart(m.day); m.week = Days.weekStart(m.day) }
    Box(modifier) {
    ScreenColumn(backdrop = !embedded) {
        if (embedded) Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText(tr("Календарь"), style = TaktType.nav, modifier = Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() })
            IconButton(TaktIcon.Search, tr("Поиск"), { m.nav.push(Route.Search, "search") }, Modifier.returnFocus("search"))
        } else TopBar(tr("Календарь"), m::back, trailing = { IconButton(TaktIcon.Search, tr("Поиск"), { m.nav.push(Route.Search, "search") }, Modifier.returnFocus("search")) })
        SegmentedControl(listOf(tr("Месяц"), tr("Неделя")), if (m.weekMode) 1 else 0, { m.weekMode = it == 1 })
        if (m.weekMode) { WeekList(data); return@ScreenColumn }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicText(Ru.monthYear(month), style = TaktType.h2, modifier = Modifier.weight(1f).semantics { heading(); liveRegion = LiveRegionMode.Polite })
            IconButton(TaktIcon.Left, tr("Предыдущий месяц"), { m.month = Days.shiftMonth(month, -1) })
            IconButton(TaktIcon.Right, tr("Следующий месяц"), { m.month = Days.shiftMonth(month, 1) })
        }
        val tight = narrow()
        // Beside the day (embedded) the day itself shows the names: the month stays a compact map.
        val wide = !embedded && LocalScreenWidth.current >= 600.dp
        Card(Modifier.bleed(if (tight) 12.dp else 0.dp), padding = if (tight) 2.dp else 8.dp, gap = 4.dp) {
            Row(Modifier.fillMaxWidth()) {
                Days.weekNames.forEachIndexed { i, n ->
                    BasicText(n, style = TaktType.caption.copy(color = if (i >= 5) c.accentText else c.muted, textAlign = TextAlign.Center), modifier = Modifier.weight(1f).padding(vertical = 4.dp))
                }
            }
            val blanks = Days.leadingBlanks(month)
            val n = Days.daysInMonth(month)
            val cells = List(blanks) { null } + (1..n).map { LocalDate(month.year, month.month, it) }
            val moods = data.pages.mapNotNull { p -> p.mood?.let { p.date to it } }.toMap()
            cells.chunked(7).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (tight) 0.dp else 2.dp)) {
                    row.forEach { d ->
                        if (d == null) Spacer(Modifier.weight(1f)) else {
                            val on = d == m.day
                            val isToday = d == m.today
                            val cnt = counts[d] ?: 0
                            val shape = RoundedCornerShape(Radius.inner)
                            Column(
                                Modifier.weight(1f).heightIn(min = if (wide) 84.dp else 48.dp).padding(1.dp).clip(shape)
                                    .background(
                                        when {
                                            on -> c.accent
                                            else -> app.takt.logic.Load.color(app.takt.logic.Load.level(load[d] ?: 0))?.let { c.paint(it) }
                                                ?: if (isToday) c.todayRing else Color.Transparent
                                        },
                                    )
                                    .then(if (isToday && !on) Modifier.border(2.dp, c.accent, shape) else Modifier)
                                    // On its own screen: the first tap shows the day's tasks under the grid, a second opens it.
                                    .clickable(role = Role.Button) { if (embedded || d == m.day) m.pickDay(d) else m.day = d }
                                    .semantics {
                                        val lv = app.takt.logic.Load.level(load[d] ?: 0)
                                        contentDescription = Ru.dayMonth(d) + ", " + Ru.weekday(d) + (if (isToday) tr(", сегодня") else "") +
                                            (if (cnt > 0) ", " + Ru.plural(cnt) + ", " + app.takt.logic.Load.labels[lv].lowercase() else "")
                                        selected = on
                                    }
                                    .padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                val painted = (load[d] ?: 0) > 0
                                BasicText(d.day.toString(), style = TaktType.bodyStrong.copy(color = if (on) Color.White else if (painted) Palette.onPaint else if (isToday) c.accentText else c.ink, textAlign = TextAlign.Center))
                                // A day with a journal mood shows its little face; otherwise a dot marks events.
                                val mood = moods[d]
                                if (wide) {
                                    // Room for words: the first two tasks by name, then «+N».
                                    val day = m.eventsOn(d, data.events)
                                    day.take(2).forEach { e ->
                                        BasicText(
                                            e.title.ifBlank { tr("Дело") }, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                            style = TaktType.caption.copy(color = if (on) Color.White else if (painted) Palette.onPaint else c.ink2),
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                        )
                                    }
                                    if (day.size > 2) BasicText("+${day.size - 2}", style = TaktType.caption.copy(color = if (on) Color.White else c.muted))
                                } else if (mood != null) MoodFace(mood, Modifier.size(14.dp))
                                else Box(Modifier.size(5.dp).clip(CircleShape).background(if (cnt > 0) (if (on) Color.White else Palette.onPaint2) else Color.Transparent))
                            }
                        }
                    }
                    repeat(7 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        LoadLegend()
        // The picked day in words under the grid: the colour says how full it is, this says with what.
        if (!embedded && m.day.year == month.year && m.day.month == month.month) MonthDayAgenda(m.day, m.eventsOn(m.day, data.events))
        val inMonth = data.events.filter { it.date.year == month.year && it.date.month == month.month }
        val busiest = inMonth.groupingBy { it.date }.eachCount().maxByOrNull { it.value }
        Row(
            Modifier.fillMaxWidth().card(color = Palette.lime).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicText(tr("Итог месяца"), style = TaktType.h3.copy(color = Palette.onPaint))
                if (inMonth.isEmpty()) BasicText(tr("Пока пусто"), style = TaktType.body.copy(color = Palette.onPaint2))
                else {
                    val pages = data.pages.count { it.date.year == month.year && it.date.month == month.month }
                    // Short facts instead of a sentence: easier to read at a glance.
                    listOfNotNull(
                        Ru.capitalize(Ru.plural(inMonth.size)),
                        tr("Занято дней: ") + inMonth.map { it.date }.distinct().size,
                        busiest?.let { tr("Пик: {0}", Ru.dayMonth(it.key)) },
                        if (pages > 0) tr("Страниц дневника: {0}", pages) else null,
                    ).forEach { BasicText(it, style = TaktType.bodyStrong.copy(color = Palette.onPaint2)) }
                }
            }
            Tik(Modifier.bob().size(72.dp, 69.dp))
        }
    }
    }
}

/** The week: seven days one under another, each with its events as short rows; a day opens with a tap. */
@Composable
private fun WeekList(data: app.takt.domain.model.CalendarData) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val start = m.week
    val end = Days.shift(start, 6)
    val load = remember(data.events) { app.takt.logic.Load.minutes(data.events) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val title = if (start.month == end.month) "${start.day}–${Ru.dayMonth(end)}".let { if (app.takt.domain.text.Lang.en) Ru.dayMonth(start) + "–" + end.day else it }
            else Ru.dayMonth(start) + " – " + Ru.dayMonth(end)
        BasicText(title, style = TaktType.h2, modifier = Modifier.weight(1f).semantics { heading(); liveRegion = LiveRegionMode.Polite })
        IconButton(TaktIcon.Left, tr("Предыдущая неделя"), { m.week = Days.shift(start, -7) })
        IconButton(TaktIcon.Right, tr("Следующая неделя"), { m.week = Days.shift(start, 7) })
    }
    val all = data.events.filter { it.date >= start && it.date <= end }
    val grid = m.weekGrid ?: (LocalScreenWidth.current >= 600.dp)
    Row(verticalAlignment = Alignment.CenterVertically) {
        BasicText(
            if (all.isEmpty()) tr("Свободная неделя") else Ru.capitalize(Ru.plural(all.size)) + " · " + Ru.duration(all.filter { it.startMinute != null }.sumOf { it.durationMin }),
            style = TaktType.smallStrong.copy(color = c.ink2), modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
        )
        TextAction(if (grid) tr("Списком") else tr("Сеткой"), { m.weekGrid = !grid })
    }
    if (grid) { WeekGrid(start, data); return }
    (0 until 7).forEach { i ->
        val d = Days.shift(start, i)
        val list = m.eventsOn(d, data.events)
        val isToday = d == m.today
        val lc = app.takt.logic.Load.color(app.takt.logic.Load.level(load[d] ?: 0))
        Column(
            Modifier.fillMaxWidth().card().clickable(role = Role.Button, onClickLabel = tr("Открыть день")) { m.pickDay(d) }
                .then(if (isToday) Modifier.border(2.dp, c.accent, RoundedCornerShape(Radius.card)) else Modifier)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicText(
                    Ru.weekday(d) + ", " + Ru.dayMonth(d),
                    style = TaktType.bodyStrong.copy(color = if (isToday) c.accentText else c.ink),
                    modifier = Modifier.weight(1f).semantics { heading(); if (isToday) stateDescription = tr("сегодня") },
                )
                if (lc != null) Box(Modifier.size(10.dp).clip(CircleShape).background(Palette.deep(lc)))
                if (list.isNotEmpty()) Tag(list.size.toString(), bg = c.accentSoft, ink = c.accentText)
            }
            if (list.isEmpty()) BasicText(tr("Свободно"), style = TaktType.small.copy(color = c.muted))
            list.forEach { e ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(width = 4.dp, height = 20.dp).clip(RoundedCornerShape(2.dp)).background(if (e.color == EventColor.Gray) c.line else Palette.deep(e.color)))
                    BasicText(
                        e.startMinute?.let(Ru::time) ?: tr("Без времени"),
                        style = TaktType.small.copy(color = c.muted), modifier = Modifier.widthIn(min = 52.dp),
                    )
                    BasicText(
                        e.title.ifBlank { tr("Дело") },
                        style = TaktType.body.copy(color = if (e.done) c.doneText else c.ink, textDecoration = if (e.done) androidx.compose.ui.text.style.TextDecoration.LineThrough else null),
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/** The picked day of the month, by name: time, title; a tap opens the day. */
@Composable
private fun MonthDayAgenda(d: LocalDate, list: List<app.takt.domain.model.TaktEvent>) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    Column(
        Modifier.fillMaxWidth().card().clickable(role = Role.Button, onClickLabel = tr("Открыть день")) { m.pickDay(d) }.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BasicText(Ru.capitalize(Ru.weekday(d)) + ", " + Ru.dayMonth(d), style = TaktType.bodyStrong.copy(color = c.ink), modifier = Modifier.semantics { heading() })
        if (list.isEmpty()) BasicText(tr("Свободно"), style = TaktType.small.copy(color = c.muted))
        list.take(6).forEach { e ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(width = 4.dp, height = 20.dp).clip(RoundedCornerShape(2.dp)).background(if (e.color == EventColor.Gray) c.line else Palette.deep(e.color)))
                BasicText(e.startMinute?.let(Ru::time) ?: tr("Без времени"), style = TaktType.small.copy(color = c.muted), modifier = Modifier.widthIn(min = 52.dp))
                BasicText(e.title.ifBlank { tr("Дело") }, style = TaktType.body.copy(color = if (e.done) c.doneText else c.ink), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
        }
        if (list.size > 6) BasicText(tr("Ещё {0}", list.size - 6), style = TaktType.small.copy(color = c.accentText))
    }
}

/**
 * The week as a grid: seven columns, hours down the side, each task a block at its time and length, so free and
 * busy hours are seen at once. Tasks without a time sit on top of their day. A tap on a column opens that day.
 */
@Composable
private fun WeekGrid(start: LocalDate, data: app.takt.domain.model.CalendarData) {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val days = (0 until 7).map { Days.shift(start, it) }
    val timed = data.events.filter { it.date in days && it.startMinute != null }
    val from = ((timed.minOfOrNull { it.startMinute!! } ?: (8 * 60)) / 60).coerceAtMost(8)
    val to = (((timed.maxOfOrNull { it.startMinute!! + it.durationMin } ?: (20 * 60)) + 59) / 60).coerceIn(20, 24)
    val hour = 44.dp
    Card(Modifier.bleed(if (narrow()) 12.dp else 0.dp), padding = 4.dp, gap = 0.dp) {
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.width(32.dp))
            days.forEach { d ->
                val isToday = d == m.today
                Column(Modifier.weight(1f).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    BasicText(Days.weekNames[d.dayOfWeek.ordinal], style = TaktType.caption.copy(color = if (isToday) c.accentText else c.muted))
                    BasicText(d.day.toString(), style = TaktType.bodyStrong.copy(color = if (isToday) c.accentText else c.ink))
                }
            }
        }
        // Tasks without a time: a short line on top of the day.
        val loose = days.map { d -> data.events.filter { it.date == d && it.startMinute == null } }
        if (loose.any { it.isNotEmpty() }) Row(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
            Spacer(Modifier.width(32.dp))
            loose.forEach { l ->
                Column(Modifier.weight(1f).padding(horizontal = 1.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    l.take(2).forEach { e -> WeekBlock(e, Modifier.fillMaxWidth().heightIn(min = 22.dp)) }
                    if (l.size > 2) BasicText("+${l.size - 2}", style = TaktType.caption.copy(color = c.muted))
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(hour * (to - from))) {
            Column(Modifier.width(32.dp)) {
                (from until to).forEach { h -> BasicText(h.toString().padStart(2, '0'), style = TaktType.caption.copy(color = c.muted), modifier = Modifier.height(hour)) }
            }
            days.forEach { d ->
                val list = timed.filter { it.date == d }
                Box(
                    Modifier.weight(1f).fillMaxHeight().padding(horizontal = 1.dp)
                        .background(if (d == m.today) c.accentSoft.copy(alpha = 0.35f) else Color.Transparent)
                        .clickable(role = Role.Button, onClickLabel = tr("Открыть день")) { m.pickDay(d) }
                        .semantics(mergeDescendants = true) {
                            contentDescription = Ru.weekday(d) + ", " + Ru.dayMonth(d) + ": " +
                                (if (list.isEmpty()) tr("Свободно") else list.joinToString("; ") { Ru.range(it) + " " + it.title })
                        },
                ) {
                    (from until to).forEach { h -> Box(Modifier.offset(y = hour * (h - from)).fillMaxWidth().height(1.dp).background(c.hair)) }
                    list.forEach { e ->
                        val top = hour * ((e.startMinute!! - from * 60) / 60f)
                        val h = hour * (e.durationMin.coerceAtLeast(30) / 60f)
                        WeekBlock(e, Modifier.offset(y = top).fillMaxWidth().height(h))
                    }
                }
            }
        }
    }
}

@Composable
private fun WeekBlock(e: app.takt.domain.model.TaktEvent, modifier: Modifier) {
    val c = LocalTaktColors.current
    val gray = e.color == EventColor.Gray
    Box(modifier.clip(RoundedCornerShape(4.dp)).background(if (gray) c.accentSoft else c.paint(e.color)).padding(horizontal = 3.dp, vertical = 2.dp)) {
        BasicText(
            e.title.ifBlank { tr("Дело") }, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            style = TaktType.caption.copy(color = if (gray) c.accentText else Palette.onPaint, textDecoration = if (e.done) androidx.compose.ui.text.style.TextDecoration.LineThrough else null),
        )
    }
}

/** «Из календаря»: other calendars' events as calm rows with their calendar's colour. */
@Composable
private fun ForeignList(list: List<app.takt.platform.ForeignEvent>) {
    val c = LocalTaktColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicText(tr("Из календаря"), style = TaktType.h3, modifier = Modifier.semantics { heading() })
            Tag(list.size.toString(), bg = c.sunken, ink = c.ink2)
        }
        ListGroup(inset = 16.dp, rows = list.map { f ->
            {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp)
                        .semantics(mergeDescendants = true) {},
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.width(4.dp).height(36.dp).clip(CircleShape).background(Color(0xFF000000 or f.color)))
                    Column(Modifier.weight(1f)) {
                        BasicText(f.title.ifBlank { tr("Без названия") }, style = TaktType.bodyStrong, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        BasicText(f.calendar, style = TaktType.small.copy(color = c.muted), maxLines = 1)
                    }
                    BasicText(f.startMinute?.let { Ru.range(it, f.durationMin) } ?: tr("весь день"), style = TaktType.time.copy(color = c.ink2))
                }
            }
        })
    }
}

/** The colour key of the month: calm to busy. */
@Composable
private fun LoadLegend() {
    val c = LocalTaktColors.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp).semantics(mergeDescendants = true) { contentDescription = tr("Цвет дня показывает загруженность: от зелёного — немного дел, до розового — очень плотно") },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BasicText(tr("Свободнее"), style = TaktType.small.copy(color = c.muted))
        app.takt.logic.Load.colors.forEach { col ->
            Box(Modifier.weight(1f).height(10.dp).clip(CircleShape).background(c.paint(col)))
        }
        BasicText(tr("Плотнее"), style = TaktType.small.copy(color = c.muted))
    }
}
