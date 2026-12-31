package com.bartokplayer

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.time.OffsetDateTime
import java.util.Locale
import kotlin.math.abs

/** The works the server found in one programme, or announced so far if it is still on air. */
data class RecognisedProgram(val startMs: Long, val title: String, val works: List<Separator>)

/**
 * Works and their start times from the speech-recognition server (BartokAI, folder "server").
 * The server is optional: without an address or a connection the app shows what the published
 * schedule has.
 */
object RecognisedWorks {
    val isEnabled: Boolean get() = BuildConfig.SERVER_URL.isNotEmpty()

    private const val TAG = "RecognisedWorks"
    private const val SAME_ITEM_MS = 5 * 60_000L
    private const val MOVED_MS = 60 * 60_000L

    /** Finished programmes of a Budapest day ("yyyy-MM-dd"); null when the server can't be reached. */
    suspend fun fetchDay(day: String): List<RecognisedProgram>? =
        get("/programmes?date=$day")?.let(::parseDay)

    /** The programme on air with the pieces announced so far; null when unknown. */
    suspend fun fetchNow(): RecognisedProgram? = get("/now")?.let(::parseNow)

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
            .filter { it.getBoolean("recognised") }
            .map { program(it, it.getJSONArray("works")) }

    fun parseNow(json: String): RecognisedProgram? {
        val now = JSONObject(json)
        return now.optJSONObject("programme")?.let { program(it, now.getJSONArray("pieces")) }
    }

    private fun program(json: JSONObject, works: JSONArray): RecognisedProgram {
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
        return RecognisedProgram(time(json, "starts_at")!!, json.getString("title"), separators.sortedBy { it.startMs })
    }

    private fun time(json: JSONObject, name: String): Long? =
        if (json.isNull(name)) null
        else OffsetDateTime.parse(json.getString(name)).toInstant().toEpochMilli()

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

    /**
     * The works for [program]. The two schedules can differ in the start time, which gets revised
     * around the broadcast, so the same title within an hour will do. The title goes first, because
     * the news can be listed with the same start as the programme it opens.
     */
    fun find(program: ProgramInfo, recognised: List<RecognisedProgram>): List<Separator> {
        val match = recognised.filter { it.title == program.title }
            .minByOrNull { abs(it.startMs - program.start.time) }
            ?.takeIf { abs(it.startMs - program.start.time) < MOVED_MS }
            ?: recognised.firstOrNull { it.startMs == program.start.time }
        return match?.works.orEmpty()
    }

    /** [recognised] works plus the [published] items that aren't among them, such as the news. */
    fun merge(recognised: List<Separator>, published: List<Separator>): List<Separator> {
        if (recognised.isEmpty()) return published
        val extra = published.filter { item ->
            val names = names(item)
            recognised.none { abs(it.startMs - item.startMs) <= SAME_ITEM_MS && names(it).any(names::contains) }
        }
        return (recognised + extra).sortedBy { it.startMs }
    }

    private fun names(item: Separator): Set<String> =
        Normalizer.normalize(item.title.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .split(Regex("[^\\p{L}]+")).filter { it.length >= 5 }.toSet()
}
