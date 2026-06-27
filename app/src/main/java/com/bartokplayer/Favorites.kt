package com.bartokplayer

import android.content.SharedPreferences

/** A starred program airing — a specific broadcast the user can replay from the archive. */
data class Favorite(
    val title: String,
    val startMs: Long,
    val endMs: Long
)

/**
 * Persists favorites in SharedPreferences as a string set. Each entry is "start|end|title"
 * (start/end are numeric, so splitting on the first two '|' is unambiguous even if the title
 * contains '|').
 */
object FavoritesStore {
    private const val KEY = "favorites"

    fun load(prefs: SharedPreferences): List<Favorite> =
        (prefs.getStringSet(KEY, emptySet()) ?: emptySet())
            .mapNotNull { decode(it) }
            .sortedByDescending { it.startMs }

    fun save(prefs: SharedPreferences, favorites: List<Favorite>) {
        prefs.edit().putStringSet(KEY, favorites.map { encode(it) }.toSet()).apply()
    }

    private fun encode(f: Favorite): String = "${f.startMs}|${f.endMs}|${f.title}"

    private fun decode(s: String): Favorite? {
        val parts = s.split("|", limit = 3)
        if (parts.size < 3) return null
        val start = parts[0].toLongOrNull() ?: return null
        val end = parts[1].toLongOrNull() ?: return null
        return Favorite(parts[2], start, end)
    }
}
