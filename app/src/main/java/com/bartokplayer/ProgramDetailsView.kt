package com.bartokplayer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Opens the search for a name in one role. */
val LocalNameSearch = staticCompositionLocalOf<(SearchRole, String) -> Unit> { { _, _ -> } }

/** "Vezényel: Fischer Iván"; a tap on a name searches for it. */
@Composable
fun CreditText(line: CreditLine, fontSize: TextUnit, lineHeight: TextUnit) {
    val search = LocalNameSearch.current
    val text = remember(line, search) {
        buildAnnotatedString {
            append(line.label + ": ")
            line.names.forEachIndexed { i, (name, note) ->
                if (i > 0) append(", ")
                withLink(LinkAnnotation.Clickable(name, TextLinkStyles(SpanStyle(color = Color.White))) {
                    search(line.role, name)
                }) { append(name) }
                if (note.isNotEmpty()) withStyle(SpanStyle(color = DimText)) { append(" ($note)") }
            }
        }
    }
    Text(text, fontSize = fontSize, lineHeight = lineHeight, color = DimText, modifier = Modifier.padding(vertical = 1.dp))
}

/**
 * What the description says about a work besides its title: its parts, or only the [part] that is played,
 * and the recording.
 */
@Composable
fun WorkDetails(work: ListedWork, part: Int?, fontSize: TextUnit, lineHeight: TextUnit) {
    val parts = if (part == null) work.parts else emptyList()       // the title already names a single part
    parts.forEach { DetailText(it.fullTitle + if (it.performers.isEmpty()) "" else " (${it.performers})", fontSize, lineHeight) }
    if (work.recording.isNotEmpty()) DetailText("Felvétel: ${work.recording}", fontSize, lineHeight)
}

@Composable
private fun DetailText(text: String, fontSize: TextUnit, lineHeight: TextUnit) =
    Text(text, fontSize = fontSize, lineHeight = lineHeight, color = DimText)

/**
 * The works a description lists, in order, each with its parts indented below it. Those with an item in [separators] have a
 * known time and can be tapped; the one playing at [focusMs] is marked. [places] tells which is which.
 */
@Composable
fun ListedWorks(
    program: ProgramInfo,
    works: List<ListedWork>,
    separators: List<Separator>,
    places: List<ProgramPosition.Place?>,
    focusMs: Long?,
    nowMs: Long,
    onTimeTravel: (Long) -> Unit,
    fontSize: TextUnit,
    lineHeight: TextUnit
) {
    val starred = starredStarts(program)
    val playing = if (focusMs == null) null else places.getOrNull(separators.indexAt(focusMs))

    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        works.forEachIndexed { index, work ->
            // The heading of works announced one by one has no time of its own; its parts have.
            val item = separators.filterIndexed { i, _ -> places[i] == ProgramPosition.Place(index, null) }.firstOrNull()
            val number = if (work.parts.isEmpty()) "${index + 1}." else ""
            WorkRow(program, item, starred, number, playing?.work == index && playing.part == null, nowMs, onTimeTravel, fontSize, lineHeight) { color ->
                Text(
                    work.fullTitle, fontSize = fontSize, lineHeight = lineHeight, color = color,
                    fontWeight = if (playing?.work == index || work.parts.isNotEmpty()) FontWeight.SemiBold else FontWeight.Normal
                )
                val performers = work.performers.ifBlank { if (work.parts.isEmpty()) item?.detail.orEmpty() else "" }
                if (performers.isNotBlank()) DetailText(performers, fontSize, lineHeight)
                if (work.recording.isNotEmpty()) DetailText("Felvétel: ${work.recording}", fontSize, lineHeight)
            }
            work.parts.forEachIndexed { p, part ->
                val partItem = separators.filterIndexed { i, _ -> places[i] == ProgramPosition.Place(index, p) }.firstOrNull()
                val current = playing?.work == index && playing.part == p
                WorkRow(program, partItem, starred, "", current, nowMs, onTimeTravel, fontSize, lineHeight, indent = 14.dp) { color ->
                    Text(
                        part.fullTitle, fontSize = fontSize, lineHeight = lineHeight, color = color,
                        fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal
                    )
                    if (part.performers.isNotBlank()) DetailText(part.performers, fontSize, lineHeight)
                }
            }
        }
    }
}

/**
 * A line of the list: the time of [item] and a star, or [number], which may be empty, where the time
 * isn't known.
 */
@Composable
private fun WorkRow(
    program: ProgramInfo,
    item: Separator?,
    starred: Set<Long>,
    number: String,
    current: Boolean,
    nowMs: Long,
    onTimeTravel: (Long) -> Unit,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    indent: Dp = 0.dp,
    content: @Composable (Color) -> Unit
) {
    val timeFormat = remember { SimpleDateFormat("H:mm", Locale.getDefault()) }
    val aired = item != null && item.startMs <= nowMs
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = aired) { item?.let { onTimeTravel(it.startMs) } }
            .padding(vertical = 4.dp)
    ) {
        Text(
            text = (if (current) "▶" else "") +
                (item?.let { (if (it.isGuess) "~" else "") + timeFormat.format(Date(it.startMs)) } ?: number),
            fontSize = fontSize,
            lineHeight = lineHeight,
            color = if (aired) Cyan else DimText,
            modifier = Modifier.width(56.dp)
        )
        Column(modifier = Modifier.weight(1f).padding(start = indent)) { content(if (current) Cyan else Color.White) }
        if (item != null) WorkStar(program, item, item.startMs in starred)
    }
}
