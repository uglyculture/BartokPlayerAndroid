package com.bartokplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// The look was worked out with the user on a page of real programmes. All items look the same whatever
// they are: start, composer, title, and below them who performs, one on a line.

private val Pale = Color(0xFFB9DFE4)
private val Line = Color(0xFF333333)
private val Told = Color(0xFFC4C4C4)
private val TIME_WIDTH = 46.dp
private val LABEL_WIDTH = 30.dp

/** What is common to all rows of one programme. [current] is the block playing. */
private class FormContext(
    val program: ProgramInfo,
    val current: FormBlock?,
    val nowMs: Long,
    val starred: Set<Long>,
    val onTimeTravel: (Long) -> Unit
)

/** A programme without its title: what holds for all of it, its items, and who made it. */
@Composable
fun ProgramFormView(program: ProgramInfo, form: ProgramForm, focusMs: Long?, nowMs: Long, onTimeTravel: (Long) -> Unit) {
    val current = focusMs?.let { at -> form.separators.getOrNull(form.separators.indexAt(at)) }
        ?.let { FormLayout.find(form.blocks, it.startMs) }
    val context = FormContext(program, current, nowMs, starredStarts(program), onTimeTravel)

    Column(modifier = Modifier.fillMaxWidth()) {
        form.subtitles.forEach { Text(it, fontSize = 15.sp, lineHeight = 21.sp, color = Color(0xFFDDDDDD)) }
        Column(modifier = Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            form.facts.forEach { FactRow(it) }
        }
        val cast = form.credits("cast")
        if (cast.isNotEmpty()) {
            HorizontalDivider(color = Line)
            Column(modifier = Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                cast.forEach { TwoColumns(it.does, listOf(it.name, it.voice).filter { t -> t.isNotEmpty() }.joinToString(" – "), DimText, Color.White, 1f, 1.2f) }
            }
        }
        form.about.forEach {
            Text(it, fontSize = 14.sp, lineHeight = 21.sp, color = Color.White, modifier = Modifier.padding(vertical = 5.dp))
        }
        form.blocks.forEach { Block(it, context, TIME_WIDTH) }

        val foot = form.staff.map { f -> f.names.joinToString { it.name } + " – " + f.label } + form.repeat + form.contact
        if (foot.any { it.isNotEmpty() }) {
            HorizontalDivider(color = Line, modifier = Modifier.padding(top = 14.dp, bottom = 10.dp))
            form.staff.forEach { StaffLine(it) }
            (listOf(form.repeat) + form.contact).filter { it.isNotEmpty() }
                .forEach { Text(it, fontSize = 13.sp, lineHeight = 19.sp, color = DimText) }
        }
    }
}

/** The piece playing, for the top of the card. Its movements are named if they have no times of their own. */
@Composable
fun PlayingBlock(program: ProgramInfo, block: FormBlock, piece: Separator) {
    Row {
        Column(modifier = Modifier.weight(1f)) {
            // A recording or a movement says its work only in the list.
            val isNamed = block.title.isNotEmpty() && block.item.kind != "part"
            if (!isNamed) Text(piece.title, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold, color = Cyan)
            BlockText(if (isNamed) block else block.copy(title = "", composers = emptyList()), Cyan, showAbout = false)
            block.children.filter { it.item.startMs == null && it.title.isNotEmpty() }.forEach {
                Text("${it.mark} ${it.title}".trim(), fontSize = 13.sp, lineHeight = 18.sp, color = DimText)
            }
            if (piece.followedBy.isNotEmpty()) {
                val composer = piece.title.substringBefore(": ", "") + ": "
                Text("vagy: " + piece.followedBy.take(MAX_NAMED).joinToString(" · ") { it.removePrefix(composer) } +
                    if (piece.followedBy.size > MAX_NAMED) " · …" else "", fontSize = 13.sp, lineHeight = 18.sp, color = DimText)
            }
        }
        WorkStar(program, piece, piece.startMs in starredStarts(program))
    }
}

private const val MAX_NAMED = 2

@Composable
private fun Block(block: FormBlock, context: FormContext, markWidth: Dp, inGroup: Boolean = false) {
    val isCard = block.isGroup && !inGroup
    if (block.isSection) HorizontalDivider(color = Line, modifier = Modifier.padding(top = 10.dp))
    Column(
        modifier = Modifier.fillMaxWidth().then(
            if (isCard) Modifier.padding(vertical = 8.dp)
                .background(Color(0xFF292929), RoundedCornerShape(12.dp)).padding(start = 10.dp, end = 10.dp, bottom = 8.dp)
            else Modifier
        )
    ) {
        if (!block.isHidden) BlockRow(block, context, markWidth)
        // Movements stand below their work's title. What has times of its own keeps the time column.
        val indented = !block.isGroup && !block.isSection
        Column(modifier = Modifier.padding(start = if (indented) markWidth else 0.dp)) {
            block.children.forEach {
                Block(it, context, if (indented) LABEL_WIDTH else TIME_WIDTH, inGroup || block.isGroup)
            }
        }
    }
}

@Composable
private fun BlockRow(block: FormBlock, context: FormContext, markWidth: Dp) {
    val timeFormat = remember { SimpleDateFormat("H:mm", Locale.getDefault()) }
    val start = block.item.startMs
    val piece = start?.let { at -> context.program.form?.separators?.firstOrNull { it.startMs == at } }
    val aired = start != null && start <= context.nowMs
    val isFuture = start != null && !aired
    val tight = block.isBare || markWidth == LABEL_WIDTH
    val mark = (start?.let { timeFormat.format(Date(it)) } ?: block.mark) + if (block === context.current) "\n▶" else ""
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = aired) { start?.let(context.onTimeTravel) }
            .padding(top = if (tight) 5.dp else 12.dp, bottom = if (tight) 3.dp else 4.dp)
    ) {
        Text(mark, fontSize = 14.sp, lineHeight = 20.sp, color = if (isFuture) DimText else Cyan, modifier = Modifier.width(markWidth + 4.dp))
        Column(modifier = Modifier.weight(1f)) {
            BlockText(block, when { block === context.current -> Cyan; isFuture -> DimText; else -> Color.White }, showAbout = true)
        }
        if (piece != null && !block.isGroup) WorkStar(context.program, piece, piece.startMs in context.starred)
    }
}

@Composable
private fun BlockText(block: FormBlock, titleColor: Color, showAbout: Boolean) {
    val item = block.item
    if (item.encore) Text("Ráadás", fontSize = 12.sp, color = YellowAccent)
    if (block.composers.isNotEmpty()) {
        Text(buildAnnotatedString {
            block.composers.forEachIndexed { i, c ->
                if (i > 0) append(" – ")
                append(c.name)
                if (c.years.isNotEmpty()) withStyle(SpanStyle(color = DimText)) { append(" (${c.years})") }
            }
        }, fontSize = 13.sp, lineHeight = 19.sp, color = Pale)
    }
    if (block.title.isNotEmpty()) {
        val small = block.isBare || item.kind == "part"
        Text(buildAnnotatedString {
            append(block.title)
            withStyle(SpanStyle(color = DimText, fontWeight = FontWeight.Normal, fontSize = 14.sp)) {
                if (item.catalogue.isNotEmpty()) append(" ${item.catalogue}")
                if (item.excerpt.isNotEmpty()) append(" – ${item.excerpt}")
                if (item.composed.isNotEmpty()) append(" (${item.composed})")
            }
            if (item.unsure) withStyle(SpanStyle(color = YellowAccent, fontWeight = FontWeight.Normal, fontSize = 12.sp)) { append(" név bizonytalan") }
        },
            fontSize = if (small) 15.sp else 18.sp,
            lineHeight = if (small) 21.sp else 23.sp,
            fontWeight = when { item.kind == "part" -> FontWeight.Normal; small -> FontWeight.Medium; else -> FontWeight.Bold },
            color = titleColor)
    }
    listOf(item.note, item.album).filter { it.isNotEmpty() }.forEach { Small(it, DimText) }
    if (block.people.isNotEmpty()) {
        Column(modifier = Modifier.padding(top = 7.dp, bottom = 5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            block.people.forEach { TwoColumns(it.name, it.does, Color(0xFFEEEEEE), DimText, 1.45f, 1f) }
        }
    }
    if (item.event.isNotEmpty()) Small(item.event, DimText)
    if (showAbout) block.about.forEach { Small(it, Told) }
}

@Composable
private fun Small(text: String, color: Color) =
    Text(text, fontSize = 13.sp, lineHeight = 19.sp, color = color, modifier = Modifier.padding(top = 1.dp))

/** A name and what they do. Without [second], the name takes the whole width. */
@Composable
private fun TwoColumns(first: String, second: String, firstColor: Color, secondColor: Color, firstWeight: Float, secondWeight: Float) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(first, fontSize = 14.sp, lineHeight = 19.sp, color = firstColor, modifier = Modifier.weight(firstWeight))
        if (second.isNotEmpty()) Text(second, fontSize = 13.sp, lineHeight = 19.sp, color = secondColor, modifier = Modifier.weight(secondWeight))
    }
}

/** "Vezényel:" and the names, one on a line; a tap on a name searches for it. */
@Composable
private fun FactRow(fact: ProgramForm.Fact) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(fact.label + ":", fontSize = 14.sp, lineHeight = 19.sp, color = DimText)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            fact.names.forEach { NameText(it, fact.role, Color.White, 14) }
        }
    }
}

@Composable
private fun StaffLine(fact: ProgramForm.Fact) =
    fact.names.forEach { NameText(it, fact.role, DimText, 13, " – ${fact.label}") }

@Composable
private fun NameText(name: CreditLine.Name, role: SearchRole?, color: Color, size: Int, after: String = "") {
    val search = LocalNameSearch.current
    val text = remember(name, role, search) {
        buildAnnotatedString {
            if (role == null) append(name.name)
            else withLink(LinkAnnotation.Clickable(name.name, TextLinkStyles(SpanStyle(color = color))) { search(role, name.name) }) { append(name.name) }
            if (name.note.isNotEmpty()) withStyle(SpanStyle(color = DimText)) { append(" (${name.note})") }
            append(after)
        }
    }
    Text(text, fontSize = size.sp, lineHeight = 19.sp, color = color)
}
