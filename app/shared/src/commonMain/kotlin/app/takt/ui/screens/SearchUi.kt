package app.takt.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.takt.domain.model.EventColor
import app.takt.domain.text.Ru
import app.takt.domain.text.tr
import app.takt.logic.Meetings
import app.takt.logic.Search
import app.takt.ui.art.*
import app.takt.ui.components.*
import app.takt.ui.nav.*
import app.takt.ui.theme.*

/** Поиск: events by title and note, journal pages by text; a row opens the event or the page. */
@Composable
fun SearchScreen() {
    val m = LocalModel.current
    val c = LocalTaktColors.current
    val data by m.data.collectAsState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val q = m.searchQuery
    // Built in the background when the calendar changes; each letter then searches ready text.
    val index by produceState<Search.Index?>(null, data) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { Search.Index(data) } }
    val r = remember(index, q) { index?.let { Search.run(it, q, m.today) } ?: Search.Result(emptyList(), emptyList()) }
    ScreenColumn {
        TopBar(tr("Поиск"), m::back)
        TaktTextField(q, { m.searchQuery = it }, tr("Что найти"), Modifier.focusRequester(focus), placeholder = tr("Название, заметка, слово со встречи"), trailing = TaktIcon.Search, maxLength = 80)
        val status = when {
            Search.words(q).isEmpty() -> tr("Ищет по названиям, заметкам, дневнику и встречам.")
            index == null -> tr("Ищу…")
            r.isEmpty -> tr("Не нашли подходящих дел. Попробуй другое слово.")
            else -> tr("Найдено: {0}", r.size)
        }
        Note(status, Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite })
        if (r.events.isNotEmpty()) Card {
            CardTitle(tr("События"))
            r.events.forEachIndexed { i, e ->
                Row(
                    Modifier.fillMaxWidth().appear(i, e.id).clip(RoundedCornerShape(Radius.inner))
                        .then(Modifier.tactile(RoundedCornerShape(Radius.inner)) { m.openDetail(e.id, "search") })
                        .semantics(mergeDescendants = true) {}
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(Modifier.size(width = 4.dp, height = 36.dp).clip(RoundedCornerShape(2.dp)).background(if (e.color == EventColor.Gray) c.line else Palette.deep(e.color)))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        BasicText(
                            e.title.ifBlank { tr("Событие") },
                            style = TaktType.bodyStrong.copy(color = if (e.done) c.doneText else c.ink, textDecoration = if (e.done) TextDecoration.LineThrough else null),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        BasicText(
                            Ru.dayMonth(e.date) + ", " + Ru.weekday(e.date).lowercase() + " · " + (e.startMinute?.let(Ru::time) ?: tr("Без времени")) +
                                (if (e.date.year != m.today.year) " · " + e.date.year else ""),
                            style = TaktType.small.copy(color = c.muted),
                        )
                        if (e.note.isNotBlank() && Search.words(q).any { it !in e.title.lowercase().replace('ё', 'е') })
                            BasicText(Search.snippet(e.note, q), style = TaktType.small.copy(color = c.ink2), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(TaktIcon.Right, c.muted, 18.dp)
                }
            }
        }
        if (r.meetings.isNotEmpty()) Card {
            CardTitle(tr("Встречи"))
            r.meetings.forEachIndexed { i, h ->
                Column(
                    Modifier.fillMaxWidth().appear(i, h.meeting.id).clip(RoundedCornerShape(Radius.inner))
                        .then(Modifier.tactile(RoundedCornerShape(Radius.inner)) { m.openMeeting(h.meeting.eventId, "search", h.at) })
                        .semantics(mergeDescendants = true) {}
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    BasicText(h.event?.title?.ifBlank { null } ?: tr("Встреча"), style = TaktType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicText(
                        listOfNotNull(h.event?.let { Ru.dayMonth(it.date) }, h.at?.let { tr("на {0}", Meetings.clock(it)) }).joinToString(" · "),
                        style = TaktType.small.copy(color = c.muted),
                    )
                    BasicText(Search.snippet(h.text, q), style = TaktType.small.copy(color = c.ink2), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (r.pages.isNotEmpty()) Card {
            CardTitle(tr("Дневник"))
            r.pages.forEachIndexed { i, p ->
                Column(
                    Modifier.fillMaxWidth().appear(i, p.date).clip(RoundedCornerShape(Radius.inner))
                        .then(Modifier.tactile(RoundedCornerShape(Radius.inner)) { m.openPage(p.date, "search") })
                        .semantics(mergeDescendants = true) {}
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    BasicText(Ru.dayMonth(p.date) + ", " + Ru.weekday(p.date).lowercase(), style = TaktType.bodyStrong)
                    BasicText(Search.snippet(p.text, q), style = TaktType.small.copy(color = c.ink2), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
