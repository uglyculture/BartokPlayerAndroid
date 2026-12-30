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
 * The works a description lists, in order. Those in [matched] have a known time and can be tapped; the
 * one playing at [focusMs] is marked.
 */
@Composable
fun ListedWorks(
    works: List<ListedWork>,
    matched: List<Separator?>,
    focusMs: Long?,
    nowMs: Long,
    onTimeTravel: (Long) -> Unit,
    fontSize: TextUnit,
    lineHeight: TextUnit
) {
    val timeFormat = remember { SimpleDateFormat("H:mm", Locale.getDefault()) }
    val known = matched.filterNotNull()
    val playing = if (focusMs == null) null else known.getOrNull(known.indexAt(focusMs))

    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        works.forEachIndexed { index, work ->
            val item = matched[index]
            val aired = item != null && item.startMs <= nowMs
            val current = item != null && item === playing
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = aired) { item?.let { onTimeTravel(it.startMs) } }
                    .padding(vertical = 6.dp)
            ) {
                Text(
                    text = when {
                        item == null -> "${index + 1}."
                        else -> (if (item.isGuess) "~" else "") + timeFormat.format(Date(item.startMs))
                    },
                    fontSize = fontSize,
                    lineHeight = lineHeight,
                    color = if (aired) Cyan else DimText,
                    modifier = Modifier.width(44.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = (if (current) "▶ " else "") + work.fullTitle,
                        fontSize = fontSize,
                        lineHeight = lineHeight,
                        fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (current) Cyan else Color.White
                    )
                    val performers = item?.detail?.takeIf { it.isNotBlank() } ?: work.performers
                    if (performers.isNotBlank()) {
                        Text(performers, fontSize = fontSize, lineHeight = lineHeight, color = DimText)
                    }
                }
            }
        }
    }
}
