package com.bartokplayer

import android.content.Context
import android.content.SharedPreferences
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.Executors

/**
 * A starred program airing — a specific broadcast the user can replay from the archive — or, if
 * [program] is set, one subprogramme of it (see [FavoriteWorks]).
 * [description] is the schedule's text for it (presenter, works played). null means "not known
 * yet": favorites saved before descriptions were stored get it filled in from that day's schedule.
 * [endMs] is 0 when the end of a subprogramme isn't known yet.
 */
data class Favorite(
    val title: String,
    val startMs: Long,
    val endMs: Long,
    val description: String? = null,
    /** The programme a subprogramme belongs to; null when this is a whole programme. */
    val program: Program? = null,
    /** Whether a subprogramme's times come from the complete list of its programme. */
    val settled: Boolean = false
) {
    data class Program(val title: String, val startMs: Long, val endMs: Long)

    /** The identity everywhere. The first subprogramme can start together with its programme. */
    val key: String get() = (if (program == null) "p" else "w") + startMs
}

/**
 * Persists favorites as a JSON array in `files/favorites.json`. Not SharedPreferences: with
 * descriptions a hundred favorites run to hundreds of KB (a Notturno listing alone is ~4 KB), and
 * prefs would rewrite all of that, plus every setting, on each change.
 *
 * Favorites used to be a prefs string set of "start|end|title"; the first load migrates them.
 */
object FavoritesStore {
    private const val LEGACY_KEY = "favorites"
    private const val FILE_NAME = "favorites.json"

    // One thread, so saves land on disk in the order they were made.
    private val writer = Executors.newSingleThreadExecutor()

    private fun file(context: Context) = AtomicFile(File(context.filesDir, FILE_NAME))

    fun load(context: Context, prefs: SharedPreferences): List<Favorite> {
        val file = file(context)
        val stored = try {
            decode(file.readFully().toString(Charsets.UTF_8))
        } catch (_: FileNotFoundException) {
            null
        } catch (e: Exception) {
            DebugLogger.w("FavoritesStore: unreadable $FILE_NAME: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
        val favorites = stored ?: loadLegacy(prefs).also { legacy ->
            if (legacy.isNotEmpty()) {
                // Synchronously, so the old key is only dropped once the new file really exists.
                if (write(file, legacy)) prefs.edit().remove(LEGACY_KEY).apply()
            }
        }
        return favorites.distinctBy { it.key }.sortedByDescending { it.startMs }
    }

    fun save(context: Context, favorites: List<Favorite>) {
        val file = file(context)
        val snapshot = favorites.toList()
        writer.execute { write(file, snapshot) }
    }

    private fun write(file: AtomicFile, favorites: List<Favorite>): Boolean {
        val bytes = encode(favorites).toByteArray(Charsets.UTF_8)
        val out = try { file.startWrite() } catch (e: Exception) {
            DebugLogger.w("FavoritesStore: cannot write: ${e.message}")
            return false
        }
        return try {
            out.write(bytes)
            file.finishWrite(out)
            true
        } catch (e: Exception) {
            file.failWrite(out)
            DebugLogger.w("FavoritesStore: write failed: ${e.message}")
            false
        }
    }

    internal fun encode(favorites: List<Favorite>): String {
        val array = JSONArray()
        favorites.forEach { f ->
            array.put(JSONObject().apply {
                put("title", f.title)
                put("start", f.startMs)
                put("end", f.endMs)
                if (f.description != null) put("description", f.description)
                f.program?.let {
                    put("program", JSONObject().put("title", it.title).put("start", it.startMs).put("end", it.endMs))
                    put("settled", f.settled)
                }
            })
        }
        return array.toString()
    }

    internal fun decode(json: String): List<Favorite> {
        val array = JSONArray(json)
        return (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            Favorite(
                title = o.optString("title"),
                startMs = o.optLong("start").takeIf { it > 0L } ?: return@mapNotNull null,
                endMs = o.optLong("end"),
                description = if (o.has("description")) o.optString("description") else null,
                program = o.optJSONObject("program")?.let {
                    Favorite.Program(it.optString("title"), it.optLong("start"), it.optLong("end"))
                },
                settled = o.optBoolean("settled")
            )
        }
    }

    // Legacy entries are "start|end|title"; start/end are numeric, so splitting on the first two
    // '|' is unambiguous even if the title contains '|'.
    private fun loadLegacy(prefs: SharedPreferences): List<Favorite> =
        (prefs.getStringSet(LEGACY_KEY, emptySet()) ?: emptySet()).mapNotNull { s ->
            val parts = s.split("|", limit = 3)
            if (parts.size < 3) return@mapNotNull null
            val start = parts[0].toLongOrNull() ?: return@mapNotNull null
            val end = parts[1].toLongOrNull() ?: return@mapNotNull null
            Favorite(parts[2], start, end)
        }
}
