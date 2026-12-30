package com.bartokplayer

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/** The roles the server can search in (BartokAI, server/describe.py). */
enum class SearchRole(val key: String, val label: String) {
    COMPOSER("composer", "Zeneszerző"),
    CONDUCTOR("conductor", "Karmester"),
    PERFORMER("performer", "Előadó"),
    VENUE("venue", "Helyszín"),
    PRESENTER("presenter", "Műsorvezető");

    companion object {
        fun of(key: String): SearchRole? = entries.firstOrNull { it.key == key }
    }
}

/** Names under one label, such as the soloists. [note] is an instrument, a part or a date. */
data class CreditLine(val label: String, val role: SearchRole, val names: List<Name>) {
    data class Name(val name: String, val note: String = "")

    override fun toString() = "$label: " + names.joinToString { if (it.note.isEmpty()) it.name else "${it.name} (${it.note})" }
}

/** A movement, an aria or a song of a [ListedWork]. */
data class WorkPart(val label: String, val title: String, val performers: String = "") {
    val fullTitle: String get() = if (label.isEmpty()) title else "${label.trimEnd(')', '.')}) $title"
}

/**
 * A work that the description lists, whether or not its time is known, with all that is said about it.
 * [years] are the composer's; [recording] is where and when it was recorded.
 */
data class ListedWork(
    val composer: String,
    val title: String,
    val performers: String,
    val years: String = "",
    val parts: List<WorkPart> = emptyList(),
    val recording: String = "",
    val isEncore: Boolean = false
) {
    val fullTitle: String
        get() {
            val name = composer + if (years.isEmpty()) "" else " ($years)"
            return (if (isEncore) "Ráadás – " else "") + listOf(name, title).filter { it.isNotBlank() }.joinToString(": ")
        }
}

/**
 * A programme's title and description as the server split them into fields with an LLM. Any field can
 * be missing or odd, so whatever doesn't have the expected type is left out.
 */
data class ProgramDetails(
    val showTitle: String = "",
    val episodeTitle: String = "",
    val subtitle: String = "",
    /** Who performs, and where. */
    val performance: List<CreditLine> = emptyList(),
    val works: List<ListedWork> = emptyList(),
    /** Who made the programme. */
    val staff: List<CreditLine> = emptyList(),
    /** Repeats and anything else worth reading. */
    val notes: List<String> = emptyList()
) {
    /** A few lines for the day list. */
    val summary: String
        get() = buildList {
            if (subtitle.isNotEmpty()) add(subtitle)
            performance.forEach { add(it.toString()) }
            val composers = works.map { it.composer }.filter { it.isNotBlank() }.distinct()
            if (composers.isNotEmpty()) add("Művek: " + composers.joinToString())
            staff.forEach { add(it.toString()) }
        }.joinToString("\n")

    companion object {
        fun parse(json: JSONObject): ProgramDetails? {
            val d = json.optJSONObject("details") ?: JSONObject()
            val people = d.optJSONObject("performance_personnel") ?: JSONObject()
            val staff = d.optJSONObject("staff") ?: JSONObject()

            fun line(label: String, role: SearchRole, vararg names: List<CreditLine.Name>) =
                names.asList().flatten().distinct().takeIf { it.isNotEmpty() }?.let { CreditLine(label, role, it) }

            val venue = d.text("venue")
            val place = listOf(venue, d.text("city").takeUnless { it.isEmpty() || foldName(it) in foldName(venue) }.orEmpty())
                .filter { it.isNotEmpty() }.joinToString()
            val details = ProgramDetails(
                showTitle = json.text("show_title"),
                episodeTitle = json.text("episode_title"),
                subtitle = listOf(d.text("subtitle"), d.text("genre")).filter { it.isNotEmpty() }.joinToString("\n"),
                performance = listOfNotNull(
                    line("Vezényel", SearchRole.CONDUCTOR, people.names("conductor")),
                    line("Közreműködik", SearchRole.PERFORMER,
                        people.names("soloists", "instrument"), people.names("ensemble"), people.names("ensembles"),
                        people.names("choirs"), people.names("members", "instrument")),
                    line("Szereposztás", SearchRole.PERFORMER, d.names("cast", "role", nameKey = "performer")),
                    line("Karigazgató", SearchRole.PERFORMER, people.names("chorus_master")),
                    line("Hangversenymester", SearchRole.PERFORMER, people.names("concertmaster")),
                    line("Művészeti vezető", SearchRole.PERFORMER, people.names("artistic_director")),
                    line("Helyszín", SearchRole.VENUE,
                        if (place.isEmpty()) emptyList()
                        else listOf(CreditLine.Name(place, readableDate(d.text("performance_date")))))
                ),
                works = works(json, d),
                staff = listOfNotNull(
                    line("Műsorvezető", SearchRole.PRESENTER, staff.names("presenter")),
                    line("Vendég", SearchRole.PRESENTER, staff.names("guest")),
                    line("Szerkesztő", SearchRole.PRESENTER, staff.names("editor"), staff.names("co_editor")),
                    line("Felelős szerkesztő", SearchRole.PRESENTER, staff.names("responsible_editor")),
                    line("Zenei szerkesztő", SearchRole.PRESENTER, staff.names("music_editor"))
                ),
                notes = listOf(d.text("librettist").let { if (it.isEmpty()) it else "Szöveg: $it" },
                    d.text("notes"), d.text("repeat_broadcast")).filter { it.isNotEmpty() }
            )
            return details.takeIf { it != ProgramDetails() }
        }

        /**
         * The server's list has each work in one line. Its parts and recording are in the fields it was
         * made from, unless the server had to make the list in another way.
         */
        private fun works(json: JSONObject, details: JSONObject): List<ListedWork> {
            val listed = json.optJSONArray("listed").objects().map {
                ListedWork(it.text("composer"), it.text("title"), it.text("performers"))
            }.filter { it.fullTitle.isNotEmpty() }
            val fields = details.optJSONArray("works").objects()
            return listed.mapIndexed { i, work ->
                val field = fields.getOrNull(i) ?: return@mapIndexed work
                val composer = field.optJSONObject("composer")
                if ((composer?.text("name") ?: field.text("composer")) != work.composer) return@mapIndexed work
                val parts = field.optJSONArray("sub_works").objects().map {
                    WorkPart(it.text("label"), it.titled(), it.performers())
                }.filter { it.title.isNotEmpty() }
                val title = field.titled()
                if (title.isEmpty() && parts.isEmpty()) return@mapIndexed work
                val recording = field.optJSONObject("recording") ?: JSONObject()
                val years = listOf(composer?.text("birth_year").orEmpty(), composer?.text("death_year").orEmpty())
                work.copy(
                    title = title,
                    performers = if (parts.isEmpty()) work.performers else field.performers(),
                    years = if (years.all { it.isEmpty() }) "" else years.joinToString("–"),
                    parts = parts,
                    recording = listOf(recording.text("venue"), recording.text("city"), readableDate(recording.text("date")))
                        .filter { it.isNotEmpty() }.joinToString(),
                    isEncore = field.optBoolean("is_encore")
                )
            }.map(::withParts)
        }

        private val PART = Regex("""(?:^|,\s+|\s+[–-]\s+|:\s+)([a-z])\)\s+""")

        /** "Három motetta – a) Ave Maria, b) Locus iste" with its parts apart, if that wasn't done yet. */
        private fun withParts(work: ListedWork): ListedWork {
            val marks = PART.findAll(work.title).toList()
            val inOrder = marks.withIndex().all { (i, mark) -> mark.groupValues[1] == ('a' + i).toString() }
            if (work.parts.isNotEmpty() || marks.size < 2 || !inOrder) return work
            return work.copy(
                title = work.title.substring(0, marks[0].range.first).trim(),
                parts = marks.mapIndexed { i, mark ->
                    val end = marks.getOrNull(i + 1)?.range?.first ?: work.title.length
                    WorkPart(mark.groupValues[1], work.title.substring(mark.range.last + 1, end).trim())
                }
            )
        }

        private fun JSONObject.titled(): String {
            val title = text("title")
            val number = text("catalog_number")
            return if (foldName(number) in foldName(title)) title else "$title $number".trim()
        }

        private fun JSONObject.performers(): String =
            names("performers", "role").joinToString { if (it.note.isEmpty()) it.name else "${it.name} – ${it.note}" }

        private fun JSONObject.text(key: String): String =
            when (val value = opt(key)) {
                is String -> value.trim()
                is Number -> value.toString()
                else -> ""
            }

        /** One name, a list of names, or a list of objects with the name in [nameKey]. */
        private fun JSONObject.names(key: String, note: String = "", nameKey: String = "name"): List<CreditLine.Name> {
            val values = when (val value = opt(key)) {
                is JSONArray -> (0 until value.length()).map { value.opt(it) }
                else -> listOf(value)
            }
            return values.mapNotNull { v ->
                when (v) {
                    is String -> CreditLine.Name(v.trim())
                    is JSONObject -> CreditLine.Name(v.text(nameKey), v.text(note))
                    else -> null
                }
            }.filter { it.name.isNotEmpty() }
        }

        private fun JSONArray?.objects(): List<JSONObject> =
            if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

        /** "2026-11-20" as "2026. 11. 20."; also "2026-11"; a year alone stays. */
        private fun readableDate(iso: String): String =
            if (Regex("""\d{4}(-\d{2}){1,2}""").matches(iso)) iso.split("-").joinToString(" ") { "$it." } else iso
    }
}

/** Lower case without accents. */
fun foldName(text: String): String =
    Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

/** Finds where in a programme's list of works we are, as far as that can be told. */
object ProgramPosition {
    /** One of the listed works, and one of its parts if only that is played. */
    data class Place(val work: Int, val part: Int?)

    private fun words(text: String): Set<String> =
        foldName(text).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.toSet()

    /** How many of the [listed] words were [said], with any ending: "Traviata" is in "Traviatából". */
    private fun shared(listed: Set<String>, said: Set<String>): Int =
        listed.count { word -> word in said || (word.length >= 4 && said.any { it.startsWith(word) }) }

    /**
     * For each of the [separators], the place in [listed] that it is; null where none is or where it could
     * be several. Both are in broadcast order. The arias of one entry may be announced one by one.
     */
    fun places(listed: List<ListedWork>, separators: List<Separator>): List<Place?> {
        var last = -1
        return separators.map { item ->
            val said = words(item.title)
            val scores = (maxOf(last, 0) until listed.size).mapNotNull { i ->
                val work = listed[i]
                val composer = words(work.composer)
                val score = shared(words(work.title + " " + work.parts.joinToString(" ") { it.title }) - composer, said)
                val fits = if (work.composer.isBlank()) score >= 2 else shared(composer.filter { it.length >= 4 }.toSet(), said) > 0
                // The same work again only if its title says so; the composer may have a later one, too.
                if (fits && (i > last || score > 0)) i to score else null
            }
            val best = scores.filter { (_, score) -> score == scores.maxOf { it.second } }.map { it.first }
            val index = best.singleOrNull() ?: best.filter { it > last }.singleOrNull() ?: return@map null
            last = index
            Place(index, part(listed[index], said))
        }
    }

    private fun part(work: ListedWork, said: Set<String>): Int? {
        val common = words(work.composer + " " + work.title)
        val scores = work.parts.map { shared(words(it.title) - common, said) }
        val best = scores.maxOrNull()?.takeIf { it > 0 } ?: return null
        return scores.indices.filter { scores[it] == best }.singleOrNull()
    }

    /**
     * Which work is playing at [atMs], counted from 1, and how many there are. Null when it isn't known:
     * nothing is announced yet, the list isn't complete, or several works share one announcement.
     */
    fun at(program: ProgramInfo, separators: List<Separator>, atMs: Long): Pair<Int, Int>? {
        val listed = program.details?.works.orEmpty()
        if (listed.size > 1) {
            val index = separators.indexAt(atMs)
            if (index < 0 || separators[index].followedBy.isNotEmpty()) return null
            places(listed, separators)[index]?.let { return it.work + 1 to listed.size }
        }
        val works = program.recognised
        if (!program.recognisedAll || works.size < 2 || works.any { it.followedBy.isNotEmpty() }) return null
        return works.indexAt(atMs).takeIf { it >= 0 }?.let { it + 1 to works.size }
    }
}
