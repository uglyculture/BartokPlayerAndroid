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

/** A work that the description lists, whether or not its time is known. */
data class ListedWork(val composer: String, val title: String, val performers: String) {
    val fullTitle: String get() = listOf(composer, title).filter { it.isNotBlank() }.joinToString(": ")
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
                works = json.optJSONArray("listed").objects().map {
                    ListedWork(it.text("composer"), it.text("title"), it.text("performers"))
                }.filter { it.fullTitle.isNotEmpty() },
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

        /** "2026-11-20" as "2026. 11. 20."; also "2026-11" and "2026". */
        private fun readableDate(iso: String): String =
            if (Regex("""\d{4}(-\d{2}){0,2}""").matches(iso)) iso.split("-").joinToString(" ") { "$it." } else iso
    }
}

/** Lower case without accents. */
fun foldName(text: String): String =
    Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

/** Finds where in a programme's list of works we are, as far as that can be told. */
object ProgramPosition {
    private fun words(text: String): Set<String> =
        foldName(text).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.toSet()

    // Endings differ between the station's spelling and the recognised one, such as Csajkovszkij, Csajkovszkijtól.
    private fun sameComposer(work: ListedWork, item: Separator): Boolean {
        val said = words(item.title)
        return words(work.composer).any { name -> name.length >= 4 && said.any { it.startsWith(name) } }
    }

    /**
     * For each of the [listed] works, the item of [separators] that is this work; null where none is or
     * where it could be several. Both are in broadcast order, so a later item is a later work.
     */
    fun match(listed: List<ListedWork>, separators: List<Separator>): List<Separator?> {
        val found = arrayOfNulls<Separator>(listed.size)
        var next = 0
        for (item in separators) {
            val said = words(item.title)
            val scores = (next until listed.size).mapNotNull { i ->
                val work = listed[i]
                val shared = (words(work.title) - words(work.composer)).count { it in said }
                val fits = if (work.composer.isBlank()) shared >= 2 else sameComposer(work, item)
                if (fits) i to shared else null
            }
            val best = scores.maxOfOrNull { it.second } ?: continue
            val index = scores.filter { it.second == best }.singleOrNull()?.first ?: continue
            found[index] = item
            next = index + 1
        }
        return found.toList()
    }

    /**
     * Which work is playing at [atMs], counted from 1, and how many there are. Null when it isn't known:
     * nothing is announced yet, the list isn't complete, or several works share one announcement.
     */
    fun at(program: ProgramInfo, separators: List<Separator>, atMs: Long): Pair<Int, Int>? {
        val listed = program.details?.works.orEmpty()
        if (listed.size > 1) {
            val item = separators.getOrNull(separators.indexAt(atMs))?.takeIf { it.followedBy.isEmpty() } ?: return null
            val index = match(listed, separators).indexOf(item)
            if (index >= 0) return index + 1 to listed.size
        }
        val works = program.recognised
        if (!program.recognisedAll || works.size < 2 || works.any { it.followedBy.isNotEmpty() }) return null
        return works.indexAt(atMs).takeIf { it >= 0 }?.let { it + 1 to works.size }
    }
}
