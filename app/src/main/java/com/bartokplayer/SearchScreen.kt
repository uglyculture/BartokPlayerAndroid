package com.bartokplayer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private const val TYPING_PAUSE_MS = 350L

private sealed interface SearchState {
    data object Idle : SearchState
    data object Loading : SearchState
    data object Unreachable : SearchState
    data class Found(val result: SearchResult) : SearchState
}

/**
 * Search in everything the server knows: by any word, or for a composer, conductor, performer, venue
 * or presenter. The names that match are offered first, because "Fischer" can be several people.
 * A switch chooses between single works and full programmes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    query: String,
    onQueryChange: (String) -> Unit,
    role: SearchRole?,
    onRoleChange: (SearchRole?) -> Unit,
    scope: SearchScope,
    onScopeChange: (SearchScope) -> Unit,
    nowMs: Long,
    onPlay: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val close = {
        keyboard?.hide()
        onDismiss()
    }
    BackHandler { close() }

    var state by remember { mutableStateOf<SearchState>(SearchState.Idle) }
    val terms = remember(query) { foldName(query).split(Regex("\\s+")).filter { it.length >= 2 } }
    val listState = rememberLazyListState()
    LaunchedEffect(query.trim(), role) {
        if (query.trim().length < 2) {
            state = SearchState.Idle
            return@LaunchedEffect
        }
        delay(TYPING_PAUSE_MS)
        if (state !is SearchState.Found) state = SearchState.Loading
        state = RecognisedWorks.search(query.trim().take(100), role)?.let { SearchState.Found(it) }
            ?: SearchState.Unreachable
        listState.scrollToItem(0)
    }
    LaunchedEffect(scope) { listState.scrollToItem(0) }
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) keyboard?.hide()
    }

    Surface(modifier = Modifier.fillMaxSize(), color = DarkBackground) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = close) {
                    Icon(Icons.Filled.Close, contentDescription = "Bezárás", tint = Color.White)
                }
                Text("Keresés", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            }
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                singleLine = true,
                placeholder = { Text(role?.let { "${it.label} neve…" } ?: "Mű, név, helyszín, műsor…", fontSize = 14.sp) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = DimText) },
                trailingIcon = if (query.isEmpty()) null else {
                    {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Filled.Close, contentDescription = "Keresés törlése", tint = DimText)
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Cyan,
                    unfocusedBorderColor = Color(0xFF333333),
                    cursorColor = Cyan,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedPlaceholderColor = DimText,
                    unfocusedPlaceholderColor = DimText
                )
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RoleChip("Minden", role == null) { onRoleChange(null) }
                SearchRole.entries.forEach { r ->
                    RoleChip(r.label, role == r) { onRoleChange(if (role == r) null else r) }
                }
            }
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                SearchScope.entries.forEachIndexed { i, s ->
                    SegmentedButton(
                        selected = scope == s,
                        onClick = { onScopeChange(s) },
                        shape = SegmentedButtonDefaults.itemShape(i, SearchScope.entries.size),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = Cyan.copy(alpha = 0.25f),
                            activeContentColor = Cyan,
                            activeBorderColor = Color(0xFF333333),
                            inactiveContainerColor = Color.Transparent,
                            inactiveContentColor = DimText,
                            inactiveBorderColor = Color(0xFF333333)
                        ),
                        label = { Text(s.label, fontSize = 13.sp) }
                    )
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (val now = state) {
                    SearchState.Idle -> item { Hint("Írj be legalább két betűt. Ékezetek nélkül is megy.") }
                    SearchState.Loading -> item { Hint("Keresés…") }
                    SearchState.Unreachable -> item { Hint("A keresés most nem érhető el. Próbáld meg később.") }
                    is SearchState.Found -> {
                        val found = now.result
                        val hits = found.hits(scope)
                        items(found.names) { name ->
                            NameRow(name) {
                                onQueryChange(name.name)
                                onRoleChange(name.role)
                            }
                        }
                        items(hits) { HitCard(it, terms, nowMs, onPlay) }
                        if (hits.isEmpty()) {
                            // A presenter or a venue, for one, often belongs to a whole programme only.
                            val other = SearchScope.entries.first { it != scope }
                            val there = found.hits(other).size
                            item { Hint(if (there == 0) "Nincs találat erre: „${query.trim()}”" else "Itt nincs találat.") }
                            if (there > 0) item {
                                TextButton(onClick = { onScopeChange(other) }) {
                                    Text("${other.label}: $there találat", fontSize = 14.sp, color = Cyan)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) =
    Text(text, color = DimText, fontSize = 14.sp, modifier = Modifier.padding(vertical = 16.dp, horizontal = 4.dp))

@Composable
private fun RoleChip(label: String, selected: Boolean, onClick: () -> Unit) = FilterChip(
    selected = selected,
    onClick = onClick,
    label = { Text(label, fontSize = 12.sp) },
    colors = FilterChipDefaults.filterChipColors(
        containerColor = Color(0xFF2A2A2A),
        labelColor = DimText,
        selectedContainerColor = Cyan.copy(alpha = 0.25f),
        selectedLabelColor = Cyan
    ),
    border = null
)

@Composable
private fun NameRow(found: FoundName, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(found.name, fontSize = 15.sp, color = Color.White, modifier = Modifier.weight(1f))
        Text("${found.role.label} · ${found.programs} műsor", fontSize = 12.sp, color = DimText)
    }
}

@Composable
private fun HitCard(hit: SearchHit, terms: List<String>, nowMs: Long, onPlay: (Long) -> Unit) {
    val budapest = remember { TimeZone.getTimeZone("Europe/Budapest") }
    val format = remember { SimpleDateFormat("yyyy. MMM d., EEEE · HH:mm", Locale("hu")).apply { timeZone = budapest } }
    val isFuture = hit.playMs > nowMs
    var expanded by remember(hit) { mutableStateOf(false) }
    // Collapsed, a long description shows the lines that matched.
    val detail = remember(hit, terms, expanded) {
        val lines = hit.detail.lines().filter { line -> foldName(line).let { folded -> terms.any { it in folded } } }
        if (expanded || lines.isEmpty()) hit.detail else lines.joinToString("\n")
    }

    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = CardBackground)) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            FilledIconButton(
                onClick = { onPlay(hit.playMs) },
                enabled = !isFuture,
                modifier = Modifier.size(40.dp),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = Cyan,
                    contentColor = Color.Black,
                    disabledContainerColor = Color(0xFF2A2A2A),
                    disabledContentColor = DimText
                )
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = "Lejátszás", modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    format.format(Date(hit.playMs)) + if (isFuture) " · még nem hangzott el" else "",
                    fontSize = 11.sp, color = if (isFuture) YellowAccent else DimText
                )
                Text(hit.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White, lineHeight = 20.sp)
                if (hit.matched.isNotEmpty()) Text(hit.matched.joinToString(), fontSize = 12.sp, color = Cyan)
                if (detail.isNotBlank()) {
                    Text(
                        detail, fontSize = 12.sp, lineHeight = 16.sp, color = DimText,
                        maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis
                    )
                }
                if (hit.programTitle.isNotEmpty()) {
                    Text(
                        hit.programTitle + if (hit.exact || isFuture) "" else " · a műsor elejétől indul",
                        fontSize = 12.sp, color = DimText
                    )
                }
            }
        }
    }
}
