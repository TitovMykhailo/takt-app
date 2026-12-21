package app.takt.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.takt.domain.model.Person
import app.takt.ui.theme.LocalTaktColors
import app.takt.ui.theme.Palette
import app.takt.ui.theme.TaktType

/** A round avatar with the initials on the person's colour, as in Contacts. */
@Composable
fun Avatar(p: Person, size: Dp = 40.dp, ring: Color? = null, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(CircleShape).background(LocalTaktColors.current.paint(p.color))
            .then(if (ring != null) Modifier.border(2.dp, ring, CircleShape) else Modifier)
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            p.initials,
            style = TaktType.bodyStrong.copy(color = Palette.deep(p.color), fontSize = (size.value * 0.38f).sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
        )
    }
}

/** Up to three overlapping avatars and «+N». */
@Composable
fun AvatarStack(people: List<Person>, size: Dp = 24.dp, ring: Color? = null, modifier: Modifier = Modifier) {
    if (people.isEmpty()) return
    val c = LocalTaktColors.current
    val shown = people.take(3)
    Row(modifier.clearAndSetSemantics { }) {
        shown.forEachIndexed { i, p -> Avatar(p, size, ring ?: c.card, Modifier.offset(x = (-size.value * 0.3f * i).dp)) }
        if (people.size > 3) Box(
            Modifier.offset(x = (-size.value * 0.3f * shown.size).dp).size(size).clip(CircleShape).background(c.sunken).border(2.dp, ring ?: c.card, CircleShape),
            contentAlignment = Alignment.Center,
        ) { BasicText("+" + (people.size - 3), style = TaktType.caption.copy(color = c.ink2, fontSize = (size.value * 0.36f).sp)) }
    }
}
