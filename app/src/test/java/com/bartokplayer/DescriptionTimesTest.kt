package com.bartokplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The descriptions under resources/descriptions are real ones, published in March 2026. */
class DescriptionTimesTest {

    private fun ms(iso: String) = OffsetDateTime.parse(iso).toInstant().toEpochMilli()

    private fun real(name: String) =
        javaClass.getResource("/descriptions/$name.txt")!!.readText()

    private fun notturno(day: String) = DescriptionTimes.parse(
        real("notturno-$day"), ms("${day}T00:00:00+01:00"), ms("${day}T06:00:00+01:00")
    )

    private fun clock(s: Separator): String = DateTimeFormatter.ofPattern("H:mm")
        .withZone(ZoneId.of("Europe/Budapest")).format(Instant.ofEpochMilli(s.startMs))

    @Test
    fun everyTimedLineOfNotturnoIsFound() {
        for ((day, count) in listOf("2026-03-03" to 36, "2026-03-09" to 20, "2026-03-14" to 23)) {
            val items = notturno(day).separators
            assertEquals(day, count, items.size)
            assertEquals(day, items.sortedBy { it.startMs }, items)
            assertTrue(day, items.none { it.isGuess })
        }
    }

    @Test
    fun notturnoItemsCarryTheirTimeAndText() {
        val result = notturno("2026-03-03")
        assertEquals("A mikrofonnál: Némethy Attila\nFelelős szerk.: Katona Márta", result.intro)
        assertEquals("", result.outro)
        assertEquals(ms("2026-03-03T00:00:00+01:00"), result.separators.first().startMs)
        assertEquals(ms("2026-03-03T05:52:00+01:00"), result.separators.last().startMs)
        assertEquals(
            "Grażyna Bacewicz (1909-1969): Szerenád (Lengyel Rádió Szimfonikus Zenekara, vez.: Jan Krenz)",
            result.separators[1].title
        )
    }

    @Test
    fun concertGroupsTheWorksUpToItsEnd() {
        val items = notturno("2026-03-14").separators
        val concert = items.single { clock(it) == "2:01" }
        assertTrue(concert.title.startsWith("A Magic Summer Fesztivál Zenekarának hangversenye"))
        // The first work has no time of its own, so it stays with the concert.
        assertEquals("B-dúr zongoraverseny op. 19", concert.detail)
        assertNull(concert.group)
        assertEquals(
            listOf("2:31", "3:09"),
            items.filter { it.group == concert.title }.map { clock(it) }
        )
    }

    @Test
    fun performersBelowASingleLongWorkStayWithIt() {
        val oratorio = notturno("2026-03-09").separators.single { clock(it) == "2:01" }
        assertEquals("Robert Schumann (1810-1856): Az Éden és a péri op. 50", oratorio.title)
        assertTrue(oratorio.detail.startsWith("Ea.: Lucy Crowe"))
    }

    @Test
    fun morningShowListsNewsTwiceAndKeepsItsContacts() {
        val result = DescriptionTimes.parse(
            real("muzsikalo-reggel-2026-03-03"),
            ms("2026-03-03T06:05:47+01:00"), ms("2026-03-03T08:59:34+01:00")
        )
        assertEquals(
            listOf("7:00 Hírek. Időjárás", "8:00 Hírek. Időjárás", "8:06 Ki nyer ma?"),
            result.separators.map { "${clock(it)} ${it.title}" }
        )
        assertTrue(result.outro.startsWith("Szerk.: Várgedő Anna"))
        assertTrue(result.outro.endsWith("e-mail: muzsikaloreggel@radio.hu"))
    }

    @Test
    fun afternoonShow() {
        val items = DescriptionTimes.parse(
            real("muzsikalo-delutan-2026-03-03"),
            ms("2026-03-03T15:05:37+01:00"), ms("2026-03-03T17:57:20+01:00")
        ).separators
        assertEquals(
            listOf("16:30 Játék", "17:00 Hírek. Időjárás"),
            items.map { "${clock(it)} ${it.title}" }
        )
    }

    @Test
    fun repeatNoticeIsNotASubprogramme() {
        val description = real("farkas-gabor-2026-03-04")
        val result = DescriptionTimes.parse(
            description, ms("2026-03-04T19:34:14+01:00"), ms("2026-03-04T20:52:27+01:00")
        )
        assertEquals(emptyList<Separator>(), result.separators)
        assertEquals(description, result.intro)
    }

    // The cases below are made up: the March sample has none of them.

    @Test
    fun timesAfterMidnightFallOnTheNextDay() {
        val items = DescriptionTimes.parse(
            "23:10 A\n0:20 B\n5:00 C", ms("2026-03-03T23:00:00+01:00"), ms("2026-03-04T01:00:00+01:00")
        ).separators
        assertEquals(
            listOf(ms("2026-03-03T23:10:00+01:00"), ms("2026-03-04T00:20:00+01:00")),
            items.map { it.startMs }
        )
    }

    @Test
    fun timeJustBeforeTheProgrammeStartsIsItsStart() {
        val start = ms("2026-03-03T00:00:12+01:00")
        val items = DescriptionTimes.parse("0:00 A", start, ms("2026-03-03T06:00:00+01:00")).separators
        assertEquals(start, items.single().startMs)
    }

    @Test
    fun outOfOrderTimeIsAGuess() {
        val items = DescriptionTimes.parse(
            "0:10 A\n0:50 B\n0:40 C", ms("2026-03-03T00:00:00+01:00"), ms("2026-03-03T06:00:00+01:00")
        ).separators
        assertEquals(listOf("A", "C", "B"), items.map { it.title })
        assertEquals(listOf("C"), items.filter { it.isGuess }.map { it.title })
    }

    @Test
    fun timesAroundAClockChangeAreGuesses() {
        val spring = DescriptionTimes.parse(
            "0:30 A\n3:30 B", ms("2026-03-29T00:00:00+01:00"), ms("2026-03-29T06:00:00+02:00")
        ).separators
        assertEquals(listOf(false, true), spring.map { it.isGuess })
        assertEquals(ms("2026-03-29T03:30:00+02:00"), spring[1].startMs)
    }

    @Test
    fun steppingBetweenItems() {
        val items = listOf(Separator(100_000L, "A"), Separator(200_000L, "B"), Separator(300_000L, "C"))
        assertEquals(-1, items.indexAt(99_999L))
        assertEquals(1, items.indexAt(200_000L))
        // Well into B → B's start; just after B's start → A.
        assertEquals("B", items.previousFrom(250_000L)?.title)
        assertEquals("A", items.previousFrom(201_000L)?.title)
        assertNull(items.previousFrom(101_000L))
        assertEquals("C", items.nextFrom(200_000L, nowMs = 400_000L)?.title)
        assertNull(items.nextFrom(200_000L, nowMs = 250_000L))
        assertNull(items.nextFrom(300_000L, nowMs = 400_000L))
    }
}
