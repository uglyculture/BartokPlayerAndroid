package com.bartokplayer

/**
 * A starred subprogramme played by itself: playback pauses at its end instead of going on into the
 * rest of the programme, and playing again starts it over. Times are wall-clock epoch ms.
 */
class SinglePiece(val startMs: Long, endMs: Long) {
    /** The music's end was found in the audio to within seconds; better a breath of silence than a cut chord. */
    private val stopMs = endMs + TAIL_MS

    var isOver = false
        private set

    /** How long to wait before looking again when the playhead is at [atMs]; null when the end is reached. */
    fun checkAgainIn(atMs: Long): Long? {
        if (atMs >= stopMs) isOver = true
        return if (isOver) null else (stopMs - atMs).coerceIn(50L, 1_000L)
    }

    /**
     * Where a jump to [targetMs] goes while this piece is on, or null if it leaves the piece. A [seek] (±15 s,
     * ±60 s, or resuming) back past the start stays at the start, and one after the end starts the piece over.
     * Choosing a place in the programme keeps the piece only if that is inside it.
     */
    fun jump(targetMs: Long, seek: Boolean): Long? = when {
        targetMs >= stopMs -> if (seek && isOver) startMs else null
        seek -> maxOf(targetMs, startMs)
        targetMs > startMs -> targetMs
        else -> null
    }?.also { isOver = false }

    /** Plays it again from the start. */
    fun restart(): Long {
        isOver = false
        return startMs
    }

    companion object {
        private const val TAIL_MS = 3_000L
    }
}
