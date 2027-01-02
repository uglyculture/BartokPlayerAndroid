package com.bartokplayer

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import java.time.OffsetDateTime
import java.util.Locale
import kotlin.math.abs

/**
 * What the server knows about one programme: the works found in it, or announced so far if it isn't
 * [finished], and its description as fields.
 */
data class RecognisedProgram(
    val startMs: Long,
    val title: String,
    val works: List<Separator>,
    val finished: Boolean = false,
    val details: ProgramDetails? = null,
    val form: ProgramForm? = null
)

/** Something found by a search. [playMs] is where it starts, or where its programme does. */
data class SearchHit(
    val title: String,
    val detail: String,
    /** The programme a work was played in; empty for a programme. */
    val programTitle: String,
    val programStartMs: Long,
    val programEndMs: Long,
    val playMs: Long,
    /** Whether the work's own start is known. */
    val exact: Boolean,
    /** The names that matched when searching in one role. */
    val matched: List<String>
)

/** A person or place that matches the search, and in how many programmes it occurs. */
data class FoundName(val name: String, val role: SearchRole, val programs: Int)

data class SearchResult(val names: List<FoundName>, val works: List<SearchHit>, val programs: List<SearchHit>) {
    /**
     * The full programmes: those found themselves, then those in which a found work is played. A search
     * for a composer, for one, finds only works.
     */
    val fullPrograms: List<SearchHit> = run {
        val played = works.groupBy { it.programStartMs to it.programTitle }
        val own = programs.map { p ->
            val inIt = played[p.programStartMs to p.title].orEmpty()
            p.copy(matched = (p.matched + inIt.flatMap { it.matched }).distinct())
        }
        val known = programs.map { it.programStartMs to it.title }.toSet()
        own + (played - known).values.map { inIt ->
            val first = inIt.first()
            SearchHit(
                title = first.programTitle,
                detail = inIt.joinToString("\n") { it.title },
                programTitle = "",
                programStartMs = first.programStartMs,
                programEndMs = first.programEndMs,
                playMs = first.programStartMs,
                exact = false,
                matched = inIt.flatMap { it.matched }.distinct()
            )
        }
    }

    fun hits(scope: SearchScope): List<SearchHit> = if (scope == SearchScope.WORKS) works else fullPrograms
}

/** What a search lists: single works, which start right at the piece, or full programmes. */
enum class SearchScope(val label: String) { WORKS("Művek"), PROGRAMS("Teljes műsorok") }

/**
 * Works and their start times from the speech-recognition server (BartokAI, folder "server").
 * The server is optional: without an address or a connection the app shows what the published
 * schedule has.
 */
object RecognisedWorks {
    val isEnabled: Boolean get() = BuildConfig.SERVER_URL.isNotEmpty()

    private const val TAG = "RecognisedWorks"
    private const val SAME_ITEM_MS = 5 * 60_000L
    private const val MAX_HITS = 100
    private const val MOVED_MS = 60 * 60_000L

    /** Programmes of a Budapest day ("yyyy-MM-dd"); null when the server can't be reached. */
    suspend fun fetchDay(day: String): List<RecognisedProgram>? =
        (get("/forms?date=$day") ?: get("/programmes?date=$day"))?.let(::parseDay)     // an older server has no forms

    /**
     * The programme on air with the pieces announced so far; null when unknown. The server hurries, at a cost,
     * only for those who are [listeningLive].
     */
    suspend fun fetchNow(listeningLive: Boolean): RecognisedProgram? = get("/now?live=$listeningLive")?.let(::parseNow)

    /** Works and programmes that match [query], in any role or only in [role]; null when the server can't be reached. */
    suspend fun search(query: String, role: SearchRole?): SearchResult? =
        get("/search?limit=$MAX_HITS&q=" + URLEncoder.encode(query, "UTF-8") + (role?.let { "&role=${it.key}" } ?: ""))?.let(::parseSearch)

    private suspend fun get(path: String): String? = withContext(Dispatchers.IO) {
        try {
            val conn = URL(BuildConfig.SERVER_URL + path).openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            try {
                conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "$path: $e")
            null
        }
    }

    fun parseDay(json: String): List<RecognisedProgram> =
        JSONObject(json).getJSONArray("programmes").objects()
            .map { program(it, it.optJSONArray("works") ?: JSONArray(), it.optJSONObject("form")) }

    fun parseNow(json: String): RecognisedProgram? {
        val now = JSONObject(json)
        return now.optJSONObject("programme")?.let { program(it, now.getJSONArray("pieces"), now.optJSONObject("form")) }
    }

    private fun program(json: JSONObject, works: JSONArray, formJson: JSONObject?): RecognisedProgram {
        if (formJson != null) {
            val startMs = time(json, "starts_at")!!
            val form = ProgramForm.parse(formJson, startMs)
            return RecognisedProgram(startMs, json.getString("title"), if (form.isHeard) form.separators else emptyList(),
                finished = json.optBoolean("recognised"), form = form)
        }
        val separators = mutableListOf<Separator>()
        for (work in works.objects().filter { it.optString("source") != "schedule" }) {
            val title = listOf(work.getString("composer"), work.getString("title"))
                .filter { it.isNotBlank() }.joinToString(": ")
            val startMs = time(work, "starts_at")
            val endMs = time(work, "ends_at")
            if (startMs != null) {
                separators += Separator(
                    startMs = startMs,
                    title = title,
                    detail = work.getString("performers"),
                    isGuess = work.optString("status") == "uncertain",
                    endMs = endMs
                )
            } else if (work.optString("status") == "start unknown" && separators.isNotEmpty()) {
                // Announced together with the work before it, and played in the same stretch of music.
                val first = separators.removeAt(separators.lastIndex)
                separators += first.copy(followedBy = first.followedBy + title, endMs = endMs)
            }
        }
        return RecognisedProgram(
            time(json, "starts_at")!!, json.getString("title"), separators.sortedBy { it.startMs },
            finished = json.optBoolean("recognised"),
            details = json.optJSONObject("details")?.let(ProgramDetails::parse)
        )
    }

    fun parseSearch(json: String): SearchResult {
        val found = JSONObject(json)
        return SearchResult(
            names = found.optJSONArray("names")?.objects().orEmpty().mapNotNull { n ->
                SearchRole.of(n.getString("role"))?.let { FoundName(n.getString("name"), it, n.getInt("programmes")) }
            },
            works = found.getJSONArray("works").objects().map { w ->
                val programStart = time(w, "programme_starts_at")!!
                val start = time(w, "starts_at")
                SearchHit(
                    title = listOf(w.getString("composer"), w.getString("title")).filter { it.isNotBlank() }.joinToString(": "),
                    detail = w.getString("performers"),
                    programTitle = w.getString("programme_title"),
                    programStartMs = programStart,
                    programEndMs = time(w, "programme_ends_at")!!,
                    playMs = start ?: programStart,
                    exact = start != null,
                    matched = matched(w)
                )
            },
            programs = found.getJSONArray("programmes").objects().map { p ->
                val start = time(p, "starts_at")!!
                SearchHit(p.getString("title"), p.getString("description"), "", start, time(p, "ends_at")!!, start,
                    exact = false, matched = matched(p))
            }
        )
    }

    private fun matched(json: JSONObject): List<String> =
        json.optJSONArray("matched")?.let { names -> (0 until names.length()).map { names.getString(it) } }.orEmpty()

    private fun time(json: JSONObject, name: String): Long? =
        if (json.isNull(name)) null
        else OffsetDateTime.parse(json.getString(name)).toInstant().toEpochMilli()

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

    /**
     * What the server has for [program]. The two schedules can differ in the start time, which gets revised
     * around the broadcast, so the same title within an hour will do. The title goes first, because
     * the news can be listed with the same start as the programme it opens.
     */
    fun find(program: ProgramInfo, recognised: List<RecognisedProgram>): RecognisedProgram? =
        recognised.filter { it.title == program.title }
            .minByOrNull { abs(it.startMs - program.start.time) }
            ?.takeIf { abs(it.startMs - program.start.time) < MOVED_MS }
            ?: recognised.firstOrNull { it.startMs == program.start.time }

    /** [program] with what the server has in its [day], or only in what is on air [now]. */
    fun complete(program: ProgramInfo, day: List<RecognisedProgram>, now: RecognisedProgram?): ProgramInfo {
        val listed = find(program, day)
        val onAir = find(program, listOfNotNull(now))
        // On air, the server adds each piece to the form as soon as it is announced.
        val latest = listOfNotNull(listed?.takeIf { it.finished }, onAir, listed).firstOrNull { it.form != null }
        if (latest != null) {
            return program.copy(recognised = latest.works, recognisedAll = latest.finished, form = latest.form)
        }
        val withWorks = listed?.takeIf { it.works.isNotEmpty() } ?: onAir
        return program.copy(
            recognised = withWorks?.works.orEmpty(),
            recognisedAll = withWorks?.finished == true,
            details = listed?.details
        )
    }

    /** [recognised] works plus the [published] items that aren't among them, such as the news. */
    fun merge(recognised: List<Separator>, published: List<Separator>): List<Separator> {
        if (recognised.isEmpty()) return published
        val extra = published.filter { item -> recognised.none { isSameItem(it, item) } }
        return (recognised + extra).sortedBy { it.startMs }
    }

    /** Whether both are likely the same item from two sources: a name in common, at about the same time. */
    fun isSameItem(a: Separator, b: Separator): Boolean =
        abs(a.startMs - b.startMs) <= SAME_ITEM_MS && names(b).let { names -> names(a).any(names::contains) }

    private fun names(item: Separator): Set<String> =
        Normalizer.normalize(item.title.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .split(Regex("[^\\p{L}]+")).filter { it.length >= 5 }.toSet()
}
