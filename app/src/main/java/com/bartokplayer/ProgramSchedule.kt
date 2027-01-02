package com.bartokplayer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

data class ProgramInfo(
    val title: String,
    val start: Date,
    val end: Date,
    val description: String,
    /** Works found in the audio by the server, if any. See [RecognisedWorks]. */
    val recognised: List<Separator> = emptyList(),
    /** Whether [recognised] is the whole programme, and not only what was announced so far. */
    val recognisedAll: Boolean = false,
    /** Title and description split into fields by the server, if it has them. */
    val details: ProgramDetails? = null,
    /** All of the above in the server's common form, if it has one. Then only this is shown. */
    val form: ProgramForm? = null
)

/**
 * Listener contacts a programme publishes in its description, e.g. Muzsikáló reggel:
 * "SMS: 06-30-303-0160" and "e-mail: muzsikaloreggel@radio.hu" (plus "kinyerma@radio.hu" for its
 * quiz segment). [smsNumber] is in international form for the sms: URI; [smsDisplay] as printed.
 */
data class ProgramContact(
    val smsNumber: String?,
    val smsDisplay: String?,
    val emails: List<String>
) {
    val isEmpty: Boolean get() = smsNumber == null && emails.isEmpty()

    companion object {
        private val SMS_REGEX = Regex("""SMS\s*:\s*(\+?[\d][\d \-/]{5,}\d)""", RegexOption.IGNORE_CASE)
        private val EMAIL_REGEX = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")

        fun from(description: String): ProgramContact {
            val smsRaw = SMS_REGEX.find(description)?.groupValues?.get(1)?.trim()
            val sms = smsRaw?.let { raw ->
                val digits = raw.filter { it.isDigit() }
                when {
                    raw.startsWith("+") -> "+$digits"
                    // Hungarian domestic trunk prefix 06 → +36, so it also works from a foreign SIM.
                    digits.startsWith("06") -> "+36" + digits.substring(2)
                    else -> digits
                }
            }
            val emails = EMAIL_REGEX.findAll(description)
                .map { it.value.trimEnd('.') }
                .distinctBy { it.lowercase() }
                .toList()
            return ProgramContact(sms, smsRaw.takeIf { sms != null }, emails)
        }
    }
}

fun ProgramInfo.contact(): ProgramContact = ProgramContact.from(description)

data class ScheduleInfo(
    val current: ProgramInfo?,
    val next: ProgramInfo?,
    val programs: List<ProgramInfo> = emptyList()
)

object ProgramSchedule {
    private const val SCHEDULE_URL = "https://mediaklikk.hu/iface/broadcast/%s/broadcast_12.xml"

    private val dateFormats = listOf(
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy-MM-dd HH:mm:ss",
        "yyyy.MM.dd HH:mm:ss"
    )

    private fun parseDate(str: String): Date? {
        for (fmt in dateFormats) {
            try {
                return SimpleDateFormat(fmt, Locale.US).parse(str)
            } catch (_: Exception) {}
        }
        return null
    }

    suspend fun fetch(date: Date = Date()): ScheduleInfo = withContext(Dispatchers.IO) {
        try {
            // Use Budapest calendar day so it matches the broadcaster's schedule day.
            val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                .apply { timeZone = java.util.TimeZone.getTimeZone("Europe/Budapest") }
                .format(date)
            val url = URL(String.format(SCHEDULE_URL, dateStr))
            val conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 15000

            val xml = try {
                conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }

            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(InputSource(StringReader(xml)))

            val items = doc.getElementsByTagName("Item")
            val programs = mutableListOf<ProgramInfo>()

            for (i in 0 until items.length) {
                val item = items.item(i) as Element
                val title = item.getElementsByTagName("Title").item(0)?.textContent ?: ""
                val beginStr = item.getElementsByTagName("BeginDate").item(0)?.textContent ?: ""
                val endStr = item.getElementsByTagName("EndDate").item(0)?.textContent ?: ""
                val desc = item.getElementsByTagName("Description").item(0)?.textContent ?: ""

                val start = parseDate(beginStr) ?: continue
                val end = parseDate(endStr) ?: continue
                programs.add(ProgramInfo(title, start, end, desc))
            }

            programs.sortBy { it.start }

            val now = Date()
            val current = programs.lastOrNull { it.start <= now && it.end > now }
            val next = if (current != null) {
                programs.firstOrNull { it.start >= current.end }
            } else {
                programs.firstOrNull { it.start > now }
            }

            ScheduleInfo(current, next, programs)
        } catch (_: Exception) {
            ScheduleInfo(null, null)
        }
    }

    /** The program airing at an arbitrary instant (epoch millis); null if none covers it. */
    fun programAt(programs: List<ProgramInfo>, atMs: Long): ProgramInfo? {
        val at = Date(atMs)
        return programs.lastOrNull { it.start <= at && it.end > at }
    }
}
