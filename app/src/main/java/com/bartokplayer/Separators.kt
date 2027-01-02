package com.bartokplayer

import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/**
 * The start of one subprogramme (a work, a news bulletin, a quiz) inside a programme.
 *
 * Deliberately says nothing about where the time came from: the player only needs a list of these,
 * sorted by [startMs], whether it was read from the description ([DescriptionTimes]) or found in
 * the audio ([RecognisedWorks]).
 *
 * [group] is the concert the item belongs to, if any. [isGuess] marks a time that may well be
 * wrong; the UI shows it with a "~". [endMs] is null when the end isn't known. [followedBy] are the
 * works played right after it whose own start isn't known, because they were announced together.
 */
data class Separator(
    val startMs: Long,
    val title: String,
    val detail: String = "",
    val group: String? = null,
    val isGuess: Boolean = false,
    val endMs: Long? = null,
    val followedBy: List<String> = emptyList()
) {
    /** What may be playing: without known starts, any of the works announced together. */
    val playingTitle: String
        get() = (listOf(title) + followedBy).let { if (it.size <= 3) it else it.take(2) + "…" }.joinToString(" · ")
}

/** Index of the subprogramme playing at [atMs]; -1 before the first one and after a known end. */
fun List<Separator>.indexAt(atMs: Long): Int =
    indexOfLast { it.startMs <= atMs }.takeIf { it >= 0 && (this[it].endMs ?: Long.MAX_VALUE) > atMs } ?: -1

/**
 * Where "previous" goes from [atMs]: the start of the current item, or of the one before it when
 * the current one has only just begun — so repeated taps keep stepping back.
 */
fun List<Separator>.previousFrom(atMs: Long, graceMs: Long = 5_000L): Separator? =
    lastOrNull { it.startMs <= atMs - graceMs }

/** Where "next" goes from [atMs]; null when that hasn't been broadcast yet at [nowMs]. */
fun List<Separator>.nextFrom(atMs: Long, nowMs: Long): Separator? =
    firstOrNull { it.startMs > atMs }?.takeIf { it.startMs <= nowMs }

/**
 * Reads the times a programme description already lists, one per line:
 *
 *     0:08 Grażyna Bacewicz (1909-1969): Szerenád (…)     Notturno
 *     2:01-3:14 Andrè Schuen (bariton) … hangversenye     a concert; its first work has no time
 *     7.00, 8.00 Hírek. Időjárás                          Muzsikáló reggel
 *
 * Only times at the start of a line count, so repeat notices — "(Ism. holnap, 11.30)" — don't.
 * They are Budapest wall-clock times rounded to the minute by the broadcaster, not measured ones.
 */
object DescriptionTimes {

    /**
     * [separators] sorted by time, plus the description's text before ([intro]) and after ([outro])
     * the timed lines. With no times found, [intro] is the whole description.
     */
    data class Result(val separators: List<Separator>, val intro: String, val outro: String)

    private val ZONE: ZoneId = ZoneId.of("Europe/Budapest")
    private const val TIME = """\d{1,2}[:.]\d{2}"""
    private val LINE = Regex("""^\s*($TIME(?:\s*,\s*$TIME)*)(?:\s*[-–—]\s*($TIME))?\s+(\S.*)$""")

    /** A line may name a time slightly before the programme's to-the-second start. */
    private val EARLY_TOLERANCE: Duration = Duration.ofMinutes(15)

    private class Entry(val starts: List<Instant>, val end: Instant?, val title: String) {
        val detail = mutableListOf<String>()
    }

    /** With the works found in the audio, if there are any, replacing their published times. */
    fun parse(program: ProgramInfo): Result {
        if (program.form != null) return Result(program.form.separators, "", "")
        val published = parse(program.description, program.start.time, program.end.time)
        return published.copy(separators = RecognisedWorks.merge(program.recognised, published.separators))
    }

    fun parse(description: String, programStartMs: Long, programEndMs: Long): Result {
        val start = Instant.ofEpochMilli(programStartMs)
        val end = Instant.ofEpochMilli(programEndMs)

        val intro = mutableListOf<String>()
        val entries = mutableListOf<Entry>()
        for (line in description.lines()) {
            val entry = parseLine(line, start, end)
            when {
                entry != null -> entries += entry
                entries.isEmpty() -> intro += line
                else -> entries.last().detail += line
            }
        }
        if (entries.isEmpty()) return Result(emptyList(), description, "")

        // Untimed lines after the last item are about the programme (contacts), unless that item is
        // a concert, whose first work is listed on the line below it.
        val outro = entries.last().let { last ->
            if (last.end != null) emptyList() else last.detail.toList().also { last.detail.clear() }
        }

        // Clocks changing during the programme make the listed times ambiguous from the hour around
        // the change onwards.
        val doubtfulFrom = ZONE.rules.nextTransition(start)?.instant
            ?.takeIf { it < end }?.minus(Duration.ofHours(1))

        val separators = mutableListOf<Separator>()
        var concert: Entry? = null
        var latest = Instant.MIN
        for (entry in entries) {
            val first = entry.starts.first()
            if (concert?.end?.let { first >= it } == true) concert = null
            for (at in entry.starts) {
                separators += Separator(
                    startMs = at.toEpochMilli(),
                    title = entry.title,
                    detail = entry.detail.filter { it.isNotBlank() }.joinToString("\n") { it.trim() },
                    group = concert?.title,
                    // Out of order on the page: most likely a typo in one of the two.
                    isGuess = at < latest || (doubtfulFrom != null && at >= doubtfulFrom)
                )
                latest = maxOf(latest, at)
            }
            if (entry.end != null) concert = entry
        }
        return Result(
            separators.sortedBy { it.startMs },
            intro.joinToString("\n").trim(),
            outro.joinToString("\n").trim()
        )
    }

    private fun parseLine(line: String, start: Instant, end: Instant): Entry? {
        val (times, until, title) = LINE.find(line)?.destructured ?: return null
        val starts = times.split(',').mapNotNull { resolve(it.trim(), start, end) }
        if (starts.isEmpty()) return null
        // Any end is kept, even one past the programme's: it only delimits the concert.
        val rangeEnd = if (until.isEmpty()) null else resolve(until, start, Instant.MAX)
        return Entry(starts, rangeEnd, title.trim())
    }

    /** The instant the clock shows [time] during the programme, or null if it never does. */
    private fun resolve(time: String, start: Instant, end: Instant): Instant? {
        val (hour, minute) = time.split(':', '.').map { it.toInt() }
        if (hour > 24 || minute > 59) return null
        val day = start.atZone(ZONE).toLocalDate()
        val at = (0L..1L)
            .map { day.plusDays(it).atTime(hour % 24, minute).atZone(ZONE).toInstant() }
            .firstOrNull { it >= start.minus(EARLY_TOLERANCE) }
            ?: return null
        return maxOf(at, start).takeIf { it < end }
    }
}
