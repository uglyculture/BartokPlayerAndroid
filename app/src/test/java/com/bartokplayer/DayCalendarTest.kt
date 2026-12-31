package com.bartokplayer

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class DayCalendarTest {
    private val zone = ZoneId.of("Europe/Budapest")
    private fun at(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun findsTheDayInTheList() {
        val now = at("2026-12-31T14:12")
        assertEquals(0, dayOffsetFor(LocalDate.parse("2026-12-31"), now, zone))
        assertEquals(-181, dayOffsetFor(LocalDate.parse("2026-07-03"), now, zone))
        assertEquals(14, dayOffsetFor(LocalDate.parse("2027-01-14"), now, zone))
    }

    @Test
    fun theListShowsThePickedDateAlsoAcrossAClockChange() {
        // Late in the evening in winter, 24-hour steps into summer land on the next date.
        val now = at("2026-12-31T23:30")
        val picked = LocalDate.parse("2026-07-03")
        val shown = Instant.ofEpochMilli(now + dayOffsetFor(picked, now, zone) * 86_400_000L)
        assertEquals(picked, shown.atZone(zone).toLocalDate())
    }
}
