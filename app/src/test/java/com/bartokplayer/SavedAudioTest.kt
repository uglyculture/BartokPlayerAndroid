package com.bartokplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class SavedAudioTest {
    private fun at(text: String) =
        LocalDateTime.parse(text).atZone(ZoneId.of("Europe/Budapest")).toInstant().toEpochMilli()

    @Test
    fun radioStopsPlayingWholeDays() {
        // As seen on 31 December 2026: links into 4 July failed, those into 5 July worked.
        for (now in listOf("2026-12-31T00:05", "2026-12-31T12:27", "2026-12-31T23:55")) {
            assertTrue(SavedAudio.isGone(at("2026-07-04T23:59"), at(now)))
            assertFalse(SavedAudio.isGone(at("2026-07-05T00:00"), at(now)))
        }
    }

    @Test
    fun windowsEndAtMidnightAlsoWhenTheClocksChange() {
        assertEquals(at("2026-07-04T00:00"), SavedAudio.midnightAfter(at("2026-07-03T00:00")))
        assertEquals(at("2026-10-26T00:00"), SavedAudio.midnightAfter(at("2026-10-25T00:00")))
        assertEquals(25 * 3_600_000L, SavedAudio.midnightAfter(at("2026-10-25T00:00")) - at("2026-10-25T00:00"))
    }

    @Test
    fun lastSecondsOfADayContinueWithTheNext() {
        assertEquals(at("2026-07-04T00:00"), SavedAudio.startFor(at("2026-07-03T23:59:58")))
        assertEquals(at("2026-07-03T23:59:40"), SavedAudio.startFor(at("2026-07-03T23:59:40")))
        assertEquals(at("2026-07-04T00:00"), SavedAudio.startFor(at("2026-07-04T00:00")))
    }

    @Test
    fun codeIsReadAsPeopleTypeIt() {
        assertEquals("abcd23efgh45", SavedAudio.cleanCode(" ABCD-23ef gh45\n"))
    }

    @Test
    fun firstDayIsReadFromTheServer() {
        val today = LocalDate.parse("2026-12-31")
        assertEquals(-181, SavedAudio.parseFirstDay("""{"days":3,"first_day":"2026-07-03"}""", today))
        assertNull(SavedAudio.parseFirstDay("""{"days":0,"first_day":null}""", today))
        assertNull(SavedAudio.parseFirstDay("<html>", today))
    }
}
