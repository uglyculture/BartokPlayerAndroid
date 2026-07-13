package com.bartokplayer

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Builds MédiaKlikk Audio-On-Demand (AOD) stream URLs for the Bartók Rádió archive.
 *
 * Pattern: https://hangtar-cdn.connectmedia.hu/{start}/{end}/mr3.mp3
 *   - timestamps are YYYYMMDDHHmmss in **Europe/Budapest local time** (CET in winter,
 *     CEST = UTC+2 in summer). Do NOT hardcode a fixed offset.
 *   - the file is 320 kbps CBR; the CDN ignores HTTP Range requests, so we encode the
 *     desired play point into the URL's `start` rather than seeking inside one big file.
 */
object AodUrl {
    const val BASE = "https://hangtar-cdn.connectmedia.hu"

    // Budapest wall-clock formatter. SimpleDateFormat is not thread-safe, so build per call.
    private fun formatter(): SimpleDateFormat =
        SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("Europe/Budapest")
        }

    /** Build the AOD mp3 URL for the absolute time window [startMs, endMs] (epoch millis). */
    fun url(startMs: Long, endMs: Long): String {
        val fmt = formatter()
        return "$BASE/${fmt.format(Date(startMs))}/${fmt.format(Date(endMs))}/mr3.mp3"
    }

    // Matches a shared AOD link anywhere in a blob of text (e.g. a forwarded message).
    private val URL_REGEX =
        Regex("""hangtar-cdn\.connectmedia\.hu/(\d{14})/(\d{14})/mr3\.mp3""")

    /**
     * Extracts the window start (epoch millis) from a shared AOD link found in [text], or null if
     * there isn't a recognizable one. Timestamps are parsed as Budapest wall-clock (see [formatter]).
     */
    fun parseStartMs(text: String): Long? {
        val match = URL_REGEX.find(text) ?: return null
        return try {
            formatter().parse(match.groupValues[1])?.time
        } catch (_: Exception) {
            null
        }
    }
}
