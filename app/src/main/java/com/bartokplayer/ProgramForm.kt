package com.bartokplayer

import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * A programme in the one form that the server (BartokAI, programme_form.schema.json) has for all of them: a
 * tree of items. Who performs, and where, is said at the highest item that it holds for. Everything is
 * optional, and unknown fields and kinds are allowed, so that the server can add some.
 */
data class ProgramForm(
    val series: String = "",
    val title: String = "",
    /** What stands below the title: the instalment, the subtitle, the genre, who wrote the libretto. */
    val subtitles: List<String> = emptyList(),
    val composers: List<Composer> = emptyList(),
    val album: String = "",
    val credits: List<Credit> = emptyList(),
    val event: String = "",
    val about: List<String> = emptyList(),
    val items: List<Item> = emptyList(),
    val repeat: String = "",
    val contact: List<String> = emptyList()
) {
    data class Composer(val name: String, val years: String = "")

    /** [does] is an instrument, a part in an opera, or whatever else is said; [with] are the members of an ensemble. */
    data class Credit(val role: String, val name: String, val does: String = "", val voice: String = "", val with: List<Credit> = emptyList()) {
        val withAll: List<Credit> get() = listOf(this) + with.flatMap { it.withAll }
        val said: String get() = listOf(does, voice).filter { it.isNotEmpty() }.joinToString()
    }

    data class Item(
        val kind: String,
        val title: String = "",
        val number: String = "",
        val label: String = "",
        val composers: List<Composer> = emptyList(),
        val catalogue: String = "",
        val excerpt: String = "",
        val composed: String = "",
        val note: String = "",
        val album: String = "",
        val event: String = "",
        val about: List<String> = emptyList(),
        val credits: List<Credit> = emptyList(),
        val encore: Boolean = false,
        val unsure: Boolean = false,
        /** Found in the speech and not listed by the radio. */
        val onlyHeard: Boolean = false,
        val startMs: Long? = null,
        val endMs: Long? = null,
        /** Whether the start was measured, and not only published. */
        val measured: Boolean = false,
        val items: List<Item> = emptyList()
    ) {
        val all: List<Item> get() = listOf(this) + items.flatMap { it.all }
        val isPiece: Boolean get() = kind == "work" || kind == "performance"
    }

    /** Whether anything in it comes from listening, and not only from the description. */
    val isHeard: Boolean by lazy { items.flatMap { it.all }.any { it.measured } }

    val blocks: List<FormBlock> by lazy { FormLayout.blocks(this) }

    val separators: List<Separator> by lazy { FormLayout.separators(this) }

    fun credits(vararg roles: String): List<Credit> = credits.filter { it.role in roles }

    /**
     * What holds for the whole programme, one line for each role. The composer, the album and the performers
     * are left out if the title says them.
     */
    val facts: List<Fact> by lazy {
        val head = words(listOf(title) + subtitles)
        val said = words(listOf(title) + subtitles + about)
        fun isSaid(text: String, where: Set<String>) = words(listOf(text)).all { it in where }
        fun people(label: String, role: SearchRole, vararg roles: String) =
            Fact(label, role, credits(*roles).flatMap { it.withAll }.map { CreditLine.Name(it.name, it.said) })
        val makers = credits.filter { "kompoz" in foldName(it.does) || "szerzo" in foldName(it.does) }.map { it.name }
        val performers = people("Közreműködik", SearchRole.PERFORMER, "performer")
        listOf(
            Fact("Zeneszerző", SearchRole.COMPOSER, composers.filter { !isSaid(it.name, said) && it.name !in makers }
                .map { CreditLine.Name(it.name, it.years) }),
            Fact("Lemez", null, listOf(CreditLine.Name(album)).filter { album.isNotEmpty() && !isSaid(album, said) }),
            people("Vezényel", SearchRole.CONDUCTOR, "conductor"),
            performers.takeUnless { p -> p.names.all { isSaid(it.name + " " + it.note, head) } } ?: performers.copy(names = emptyList()),
            people("Tagok", SearchRole.PERFORMER, "member"),
            people("Vezető", SearchRole.PERFORMER, "leader"),
            people("Szerzők", SearchRole.PRESENTER, "author"),
            people("Vendég", SearchRole.PRESENTER, "guest"),
            Fact("Felvétel", null, listOf(CreditLine.Name(event)).filter { event.isNotEmpty() })
        ).filter { it.names.isNotEmpty() }
    }

    /** Who made the programme. */
    val staff: List<Fact> by lazy {
        listOf("presenter" to "műsorvezető", "editor" to "szerkesztő", "engineer" to "hangmérnök").flatMap { (role, label) ->
            credits(role).map { Fact(it.does.ifEmpty { label }, SearchRole.PRESENTER, listOf(CreditLine.Name(it.name))) }
        }
    }

    /** [role] is null for what isn't a name to search for. */
    data class Fact(val label: String, val role: SearchRole?, val names: List<CreditLine.Name>) {
        override fun toString() = "$label: " + names.joinToString { if (it.note.isEmpty()) it.name else "${it.name} (${it.note})" }
    }

    /** A few lines for the day list. */
    val summary: String by lazy {
        buildList {
            addAll(subtitles)
            facts.forEach { add(it.toString()) }
            val names = items.flatMap { it.all }.flatMap { it.composers }.map { it.name }.distinct()
            if (names.isNotEmpty()) add("Művek: " + names.joinToString())
            addAll(about)
            staff.forEach { f -> add(f.names.joinToString { it.name } + " – " + f.label) }
        }.joinToString("\n")
    }

    val isEmpty: Boolean get() = this == ProgramForm(series = series, title = title)

    companion object {
        private val ZONE: ZoneId = ZoneId.of("Europe/Budapest")

        private fun words(texts: List<String>): Set<String> =
            Regex("[\\p{L}\\p{N}]+").findAll(foldName(texts.joinToString(" "))).map { it.value }.toSet()

        /** [startMs] is the programme's, to tell which day a published "0:08" is on. */
        fun parse(json: JSONObject, startMs: Long): ProgramForm = ProgramForm(
            series = json.text("series"),
            title = json.text("title"),
            subtitles = listOf(json.optJSONObject("installment")?.text("text").orEmpty(), json.text("subtitle"),
                json.text("genre"), json.text("text_by")).filter { it.isNotEmpty() },
            composers = composers(json),
            album = json.text("album"),
            credits = credits(json),
            event = event(json),
            about = json.texts("about"),
            items = json.optJSONArray("items").objects().map { item(it, startMs) },
            repeat = json.text("repeat"),
            contact = json.texts("contact")
        )

        private fun item(json: JSONObject, programStartMs: Long): Item {
            val measured = time(json.text("starts_at"))
            val start = measured ?: published(json.text("time"), programStartMs)
            return Item(
                kind = json.text("kind"),
                title = json.text("title"),
                number = json.text("number"),
                label = json.text("label"),
                composers = composers(json),
                catalogue = json.text("catalogue"),
                excerpt = json.text("excerpt"),
                composed = json.text("composed"),
                note = json.text("note"),
                album = json.text("album"),
                event = event(json),
                about = json.texts("about"),
                credits = credits(json),
                encore = json.optBoolean("encore"),
                unsure = json.optBoolean("unsure"),
                onlyHeard = json.text("from") == "speech",
                startMs = start,
                endMs = (time(json.text("ends_at")) ?: published(json.text("time_end"), programStartMs))
                    ?.takeIf { start != null && it > start },
                measured = measured != null,
                items = json.optJSONArray("items").objects().map { item(it, programStartMs) }
            )
        }

        private fun composers(json: JSONObject) =
            json.optJSONArray("composers").objects().map { Composer(it.text("name"), it.text("years")) }

        private fun credits(json: JSONObject): List<Credit> = json.optJSONArray("credits").objects().map {
            Credit(it.text("role"), it.text("name"), it.text("as"), it.text("voice"), credits(it))
        }

        private fun event(json: JSONObject): String = json.optJSONObject("event")
            ?.let { e -> listOf("place", "date", "note").map { e.text(it) }.filter { it.isNotEmpty() }.joinToString() }.orEmpty()

        private fun time(text: String): Long? = try {
            OffsetDateTime.parse(text).toInstant().toEpochMilli()
        } catch (_: java.time.format.DateTimeParseException) {
            null
        }

        /** "0:08", on the day that fits. It may be slightly before the programme's to-the-second start. */
        private fun published(text: String, programStartMs: Long): Long? {
            val (hour, minute) = Regex("""(\d{1,2})[:.](\d{2})""").matchEntire(text)?.destructured ?: return null
            if (hour.toInt() > 23 || minute.toInt() > 59) return null
            val earliest = Instant.ofEpochMilli(programStartMs).minus(Duration.ofMinutes(15)).atZone(ZONE)
            val at = earliest.toLocalDate().atTime(hour.toInt(), minute.toInt()).atZone(ZONE)
            return (if (at < earliest) at.plusDays(1) else at).toInstant().toEpochMilli()
        }

        private fun JSONObject.text(key: String): String = when (val value = opt(key)) {
            is String -> value.trim()
            is Number -> value.toString()
            else -> ""
        }

        private fun JSONObject.texts(key: String): List<String> =
            optJSONArray(key)?.let { a -> (0 until a.length()).mapNotNull { a.opt(it) as? String } }.orEmpty()

        private fun JSONArray?.objects(): List<JSONObject> =
            if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
    }
}

/** An item as it is shown: with what it takes over from the items it is in, and without what they already say. */
data class FormBlock(
    val item: ProgramForm.Item,
    val composers: List<ProgramForm.Composer>,
    val title: String,
    val people: List<Person>,
    val about: List<String>,
    val children: List<FormBlock>,
    /** Only what is in it is shown, since its recordings have its title. */
    val isHidden: Boolean,
    /** A title and nothing else, like the others of its list. These are set smaller. */
    val isBare: Boolean
) {
    /** [does] is empty for an ensemble, which then takes the whole width. */
    data class Person(val name: String, val does: String)

    val isGroup: Boolean get() = item.kind == "group"

    /** A work with several recordings or timed movements is a section of its own. */
    val isSection: Boolean get() = !isGroup && item.items.any { it.startMs != null || it.kind == "performance" }

    /** What stands in the place of a time that isn't known. */
    val mark: String get() = listOf(if (item.number.isEmpty()) "" else "${item.number}.", item.label)
        .filter { it.isNotEmpty() }.joinToString(" ")
}

object FormLayout {
    private const val GROUP_IS_ITS_FIRST_MS = 5 * 60_000L

    fun blocks(form: ProgramForm): List<FormBlock> =
        blocks(form.items, form.credits.flatMap { it.withAll }, null)

    /** [above] are the credits that hold here already, [mixed] the work that has recordings beside other works. */
    private fun blocks(items: List<ProgramForm.Item>, above: List<ProgramForm.Credit>, mixed: ProgramForm.Item?): List<FormBlock> =
        items.map { item ->
            val isRecording = mixed != null && item.kind == "performance"
            val isMixed = item.items.any { it.kind == "work" } && item.items.any { it.kind == "performance" }
            FormBlock(
                item = item,
                composers = item.composers.ifEmpty { if (isRecording) mixed!!.composers else emptyList() },
                title = item.title.ifEmpty { if (isRecording) mixed!!.title else "" },
                people = item.credits.flatMap { it.withAll }.map { person(it, above) },
                about = item.about + if (isRecording && item === mixed!!.items.first { it.kind == "performance" }) mixed.about else emptyList(),
                children = blocks(item.items, above + item.credits.flatMap { it.withAll }, item.takeIf { isMixed }),
                isHidden = isMixed,
                isBare = item.kind != "group" && items.filter { it.kind == item.kind }.all(::isBare)
            )
        }

    private fun isBare(item: ProgramForm.Item) = item.composers.isEmpty() && item.credits.isEmpty() && item.about.isEmpty() &&
        item.note.isEmpty() && item.album.isEmpty() && item.event.isEmpty() && item.items.isEmpty()

    private fun person(credit: ProgramForm.Credit, above: List<ProgramForm.Credit>) = FormBlock.Person(
        credit.name,
        when {
            credit.role == "conductor" -> credit.does.ifEmpty { "vezényel" }
            above.any { it.name == credit.name && it.does == credit.does } -> ""
            else -> credit.said
        }
    )

    // ── What can be jumped to ────────────────────────────────────────────

    private class Found(val block: FormBlock, val name: String, val detail: String, val group: String?)

    /**
     * The items with a known start, in order. Works without one after it may be what is playing, too, because
     * they were announced together.
     */
    fun separators(form: ProgramForm): List<Separator> {
        val found = mutableListOf<Found>()

        fun walk(blocks: List<FormBlock>, composers: List<ProgramForm.Composer>, titles: List<String>, people: List<String>, group: String?) {
            for (block in blocks) {
                val own = block.composers.ifEmpty { composers }
                val name = listOf(block.title, block.item.catalogue).filter { it.isNotEmpty() }.joinToString(" ") +
                    if (block.item.excerpt.isEmpty()) "" else " – ${block.item.excerpt}"
                // A movement is called by its work's title, too, and so is a recording that has none.
                val path = if (block.title.isNotEmpty() && block.item.kind != "part") listOf(name) else titles + name
                val whole = path.filter { it.isNotEmpty() }.distinct().joinToString(" – ")
                val who = people + block.people.map { if (it.does.isEmpty()) it.name else "${it.name} (${it.does})" }
                val isTalk = block.item.kind == "talk" || block.item.kind == "news"
                found += Found(
                    block,
                    listOf(if (isTalk) "" else own.joinToString(" – ") { it.name }, whole).filter { it.isNotEmpty() }.joinToString(": "),
                    who.distinct().joinToString(), group)
                walk(block.children, own, if (block.isGroup) emptyList() else path, who,
                    if (block.isGroup && block.title.isNotEmpty()) block.title else group)
            }
        }
        walk(blocks(form), form.composers, emptyList(), emptyList(), null)

        val separators = mutableListOf<Separator>()
        var last: Found? = null
        for (f in found) {
            val item = f.block.item
            val start = item.startMs
            if (start != null) {
                // A concert, or a work with recordings, begins with its first piece.
                val first = item.items.flatMap { it.all }.mapNotNull { it.startMs }.minOrNull()
                if (first != null && first - start < GROUP_IS_ITS_FIRST_MS) continue
                separators += Separator(start, f.name, f.detail, f.group, endMs = item.endMs)
                last = f
            } else if (item.isPiece && f.name.isNotEmpty() && !f.block.isHidden && separators.isNotEmpty() &&
                item.items.none { it.all.any { i -> i.startMs != null || i.isPiece } } && last!!.block.item.all.none { it === item }) {
                val before = separators.removeAt(separators.lastIndex)
                separators += before.copy(followedBy = before.followedBy + f.name)
            }
        }
        return separators.sortedBy { it.startMs }.distinctBy { it.startMs }
    }

    /** The block that starts at [startMs]: the innermost one if it is the first in another. */
    fun find(blocks: List<FormBlock>, startMs: Long): FormBlock? = blocks.firstNotNullOfOrNull { block ->
        find(block.children, startMs) ?: block.takeIf { it.item.startMs == startMs }
    }

    /**
     * Which piece is playing at [atMs], counted from 1, and how many there are. Null when it isn't known: the
     * list isn't complete, or several works share one announcement.
     */
    fun position(form: ProgramForm, finished: Boolean, atMs: Long): Pair<Int, Int>? {
        fun pieces(items: List<ProgramForm.Item>): List<ProgramForm.Item> = items.flatMap { item ->
            when {
                item.kind == "group" || item.items.any { it.kind == "performance" } -> pieces(item.items)
                item.isPiece -> listOf(item)
                else -> emptyList()
            }
        }
        val pieces = pieces(form.items)
        if (pieces.size < 2 || !finished && pieces.any { it.onlyHeard }) return null
        val now = form.separators.getOrNull(form.separators.indexAt(atMs))?.takeIf { it.followedBy.isEmpty() } ?: return null
        val index = pieces.indexOfFirst { piece -> piece.all.any { it.startMs == now.startMs } }
        return if (index < 0) null else index + 1 to pieces.size
    }
}
