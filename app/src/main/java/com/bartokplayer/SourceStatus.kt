package com.bartokplayer

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.math.roundToInt

/** A stream server answered with a non-2xx status (the recorder's counterpart of ExoPlayer's). */
class HttpStatusException(val code: Int) : IOException("HTTP $code")

/**
 * The one-line status the player shows when the audio is stuck or stuttering — so a provider outage
 * (Nov 16: live streams 404, archive host refusing connections) reads as that, not as an endless
 * spinner. Hungarian, like the rest of the UI.
 */
@UnstableApi
object SourceStatus {
    const val LIVE = "Élő adás"
    const val ARCHIVE = "Archívum"
    const val NO_NETWORK = "Nincs internetkapcsolat – újrapróbálkozás…"
    const val NOT_RESPONDING = "a szerver nem válaszol"
    // Neutral on purpose: a WiFi access-point switch looks the same from here as a stalled server.
    const val NO_DATA = "nem érkezik adat"

    /** Why fetching failed, in words, from the first recognisable cause in [error]'s chain. */
    fun reason(error: Throwable): String {
        var e: Throwable? = error
        while (e != null) {
            when (e) {
                is HttpStatusException -> return httpReason(e.code)
                is HttpDataSource.InvalidResponseCodeException -> return httpReason(e.responseCode)
                is UnknownHostException -> return "a szerver címe nem oldható fel"
                is SocketTimeoutException -> return NOT_RESPONDING
                is ConnectException -> return "a szerver elutasítja a kapcsolatot"
            }
            e = e.cause
        }
        return "kapcsolódási hiba"
    }

    private fun httpReason(code: Int) = "a szerver hibát jelez (HTTP $code)"

    /** Paused because the Bluetooth speaker dropped; playback resumes by itself if it reconnects. */
    fun speakerGone(name: String) =
        (if (name.isBlank()) "Megszakadt a Bluetooth-kapcsolat" else "$name: megszakadt a Bluetooth-kapcsolat") +
            " – ha visszacsatlakozik, folytatódik a lejátszás"

    /** Nothing is playing and we keep retrying. */
    fun stuck(source: String, reason: String) = "$source: $reason – újrapróbálkozás…"

    /**
     * Audio arrives, but slower than it plays ([ratio] of real time), so playback keeps running dry.
     * Doesn't name a culprit — a weak or roaming WiFi and a struggling server look alike here. The
     * percentage is rounded to 5 so the line doesn't change every couple of seconds.
     */
    fun slow(source: String, ratio: Double) =
        "$source: lassabban érkezik, mint ahogy szól (~${(ratio * 20).roundToInt() * 5}%), ezért akadozik"
}
