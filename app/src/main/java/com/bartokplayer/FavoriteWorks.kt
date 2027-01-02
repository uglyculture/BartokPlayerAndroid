package com.bartokplayer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * Starring one subprogramme (a work, a news bulletin) instead of a whole programme.
 *
 * Its start can still change after it was starred: a time from the description gives way to the one
 * heard in the audio, and the list of a programme on air is made anew when it ends. So a favorite is
 * looked up in its programme by [find], and brought up to date once by [settle].
 */
object FavoriteWorks {
    private const val MOVED_MS = 10 * 60_000L
    private const val PROGRAM_MOVED_MS = 60 * 60_000L

    /** The subprogramme of [program] that starts at [startMs], as a favorite; null if there is none. */
    fun create(program: ProgramInfo, startMs: Long): Favorite? {
        // Not the list on screen: that leaves out whoever performs throughout the programme.
        val separators = DescriptionTimes.parse(program).separators
        val index = separators.indexOfFirst { it.startMs == startMs }.takeIf { it >= 0 } ?: return null
        val item = separators[index]
        val onAir = program.recognised.isNotEmpty() && !program.recognisedAll
        val endMs = item.endMs
            ?: separators.firstOrNull { it.startMs > startMs }?.startMs
            ?: if (onAir) 0L else program.end.time
        return Favorite(
            title = item.title,
            startMs = startMs,
            endMs = endMs,
            description = describe(program, separators, index),
            program = Favorite.Program(program.title, program.start.time, program.end.time),
            settled = program.recognisedAll
        )
    }

    /** Everything known about the item, one thing per line. */
    private fun describe(program: ProgramInfo, separators: List<Separator>, index: Int): String {
        val item = separators[index]
        val listed = program.details?.works.orEmpty()
        val place = ProgramPosition.places(listed, separators)[index]
        val work = place?.let { listed[it.work] }
        val part = place?.part?.let { work?.parts?.getOrNull(it) }
        val performers = item.detail
            .ifBlank { listOfNotNull(part?.performers, work?.performers).filter { it.isNotBlank() }.joinToString() }
        return buildList {
            item.group?.let { add(it) }
            if (performers.isNotBlank()) add(performers)
            // Nobody is named at the item itself, so it is whoever performs in the programme.
            else (program.form?.facts ?: program.details?.performance)?.forEach { add(it.toString()) }
            if (work != null && part == null) work.parts.forEach {
                add(it.fullTitle + if (it.performers.isBlank()) "" else " (${it.performers})")
            }
            if (!work?.recording.isNullOrEmpty()) add("Felvétel: ${work?.recording}")
            item.followedBy.forEach { add("utána: $it") }
        }.joinToString("\n")
    }

    /** Whether [favorite] is a subprogramme of [program], whose own start may have been revised, too. */
    fun isIn(favorite: Favorite, program: ProgramInfo): Boolean =
        favorite.program != null && favorite.program.title == program.title &&
            abs(favorite.program.startMs - program.start.time) < PROGRAM_MOVED_MS

    /** The item of [separators] that [favorite] is: the same start, else the same title or names nearby. */
    fun find(favorite: Favorite, separators: List<Separator>): Separator? {
        separators.firstOrNull { it.startMs == favorite.startMs }?.let { return it }
        val near = separators.filter { abs(it.startMs - favorite.startMs) <= MOVED_MS }
            .sortedBy { abs(it.startMs - favorite.startMs) }
        val saved = Separator(favorite.startMs, favorite.title)
        return near.firstOrNull { foldName(it.title) == foldName(favorite.title) }
            ?: near.firstOrNull { RecognisedWorks.isSameItem(it, saved) }
    }

    /** The starred subprogrammes of [program], each with the favorite it is. */
    fun starred(program: ProgramInfo, favorites: List<Favorite>): Map<Long, Favorite> {
        val here = favorites.filter { isIn(it, program) }
        if (here.isEmpty()) return emptyMap()
        val separators = DescriptionTimes.parse(program).separators
        return here.mapNotNull { fav -> find(fav, separators)?.let { it.startMs to fav } }.toMap()
    }

    /** Where [favorite] ends by what is known of [program] now; null if it isn't known. */
    fun endOf(favorite: Favorite, program: ProgramInfo): Long? =
        find(favorite, DescriptionTimes.parse(program).separators)
            ?.let { create(program, it.startMs) }?.endMs?.takeIf { it > favorite.startMs }

    /** [favorites] with the final times and names of those whose programme in [programs] is complete by now. */
    fun settle(favorites: List<Favorite>, programs: List<ProgramInfo>): List<Favorite> {
        val finished = programs.filter { it.recognisedAll }
        return favorites.map { fav ->
            if (fav.program == null || fav.settled) return@map fav
            val program = finished.firstOrNull { isIn(fav, it) } ?: return@map fav
            find(fav, DescriptionTimes.parse(program).separators)?.let { create(program, it.startMs) }
                ?: fav.copy(settled = true)
        }.distinctBy { it.key }
    }
}

/** The starred subprogrammes, for the lists deep inside the cards. */
interface StarredWorks {
    val all: List<Favorite>
    fun toggle(program: ProgramInfo, startMs: Long)
}

val LocalStarredWorks = staticCompositionLocalOf<StarredWorks?> { null }

/** Start times of the starred subprogrammes of [program]. */
@Composable
fun starredStarts(program: ProgramInfo): Set<Long> {
    val favorites = LocalStarredWorks.current?.all.orEmpty()
    return remember(program, favorites) { FavoriteWorks.starred(program, favorites).keys }
}

/** The star at the end of a subprogramme's row. Wide, because a tap beside it starts playing the row. */
@Composable
fun WorkStar(program: ProgramInfo, item: Separator, starred: Boolean) {
    val works = LocalStarredWorks.current ?: return
    Box(
        modifier = Modifier.size(width = 40.dp, height = 28.dp).clickable { works.toggle(program, item.startMs) },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (starred) Icons.Filled.Star else Icons.Filled.StarBorder,
            contentDescription = (if (starred) "Eltávolítás a kedvencekből: " else "Hozzáadás a kedvencekhez: ") + item.title,
            tint = if (starred) YellowAccent else DimText,
            modifier = Modifier.size(18.dp)
        )
    }
}
