package com.bartokplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.Date

class RecognisedWorksTest {
    private fun ms(utc: String) = Instant.parse(utc).toEpochMilli()

    private fun worksOf(program: ProgramInfo, programs: List<RecognisedProgram>) =
        RecognisedWorks.find(program, programs)?.works.orEmpty()

    private val kern = ProgramInfo(
        "Olga Kern (zongora) hangversenye",
        Date(ms("2026-12-21T12:43:59Z")), Date(ms("2026-12-21T13:59:59Z")),
        "1. Ludwig van Beethoven: Variációk\n2. Robert Schumann: Karnevál op. 9"
    )

    private val day = """{"programmes": [
        {"id": 1, "starts_at": "2026-12-21T12:43:59+00:00", "ends_at": "2026-12-21T13:59:59+00:00",
         "title": "Olga Kern (zongora) hangversenye", "episode": "", "description": "", "recognised": true,
         "works": [
          {"composer": "Ludwig van Beethoven", "title": "Variációk", "performers": "", "source": "speech",
           "starts_at": "2026-12-21T12:44:20.100000+00:00", "ends_at": "2026-12-21T12:53:50+00:00", "status": "found"},
          {"composer": "Robert Schumann", "title": "Karnevál op. 9", "performers": "Olga Kern", "source": "speech",
           "starts_at": "2026-12-21T12:54:15+00:00", "ends_at": null, "status": "uncertain"},
          {"composer": "", "title": "Ráadás", "performers": "", "source": "speech",
           "starts_at": null, "ends_at": "2026-12-21T13:58:00+00:00", "status": "start unknown"}]},
        {"id": 2, "starts_at": "2026-12-21T14:00:00+00:00", "ends_at": "2026-12-21T15:00:00+00:00",
         "title": "Később", "episode": "", "description": "", "recognised": false, "works": []}]}"""

    @Test
    fun `works of a finished programme become separators`() {
        val works = worksOf(kern, RecognisedWorks.parseDay(day))
        assertEquals(listOf("Ludwig van Beethoven: Variációk", "Robert Schumann: Karnevál op. 9"), works.map { it.title })
        assertEquals(ms("2026-12-21T12:44:20.100Z"), works[0].startMs)
        assertEquals(listOf(false, true), works.map { it.isGuess })
        assertEquals("Olga Kern", works[1].detail)

        // The description lists no times, so without the server there is nothing to jump to.
        assertTrue(DescriptionTimes.parse(kern).separators.isEmpty())
        val parsed = DescriptionTimes.parse(kern.copy(recognised = works))
        assertEquals(works, parsed.separators)
        assertEquals(kern.description, parsed.intro)
    }

    @Test
    fun `nothing is playing between a known end and the next start`() {
        val works = worksOf(kern, RecognisedWorks.parseDay(day))
        assertEquals(0, works.indexAt(ms("2026-12-21T12:50:00Z")))
        assertEquals(-1, works.indexAt(ms("2026-12-21T12:54:00Z")))
        assertEquals(1, works.indexAt(ms("2026-12-21T13:50:00Z")))
    }

    @Test
    fun `works announced together are kept with the first of them`() {
        val works = worksOf(kern, RecognisedWorks.parseDay(day))
        assertEquals(listOf("Ráadás"), works[1].followedBy)
        assertEquals("Robert Schumann: Karnevál op. 9 · Ráadás", works[1].playingTitle)
        assertEquals(1, works.indexAt(ms("2026-12-21T13:57:00Z")))
        assertEquals(-1, works.indexAt(ms("2026-12-21T13:59:00Z")))
    }

    @Test
    fun `a programme whose start was revised is still found`() {
        val programs = RecognisedWorks.parseDay(day)
        assertEquals(2, worksOf(kern.copy(start = Date(ms("2026-12-21T12:45:00Z"))), programs).size)
        assertEquals(0, worksOf(kern.copy(start = Date(ms("2026-12-22T12:43:59Z"))), programs).size)
    }

    @Test
    fun `the news with the same start does not hide a programme`() {
        val programs = RecognisedWorks.parseDay(day)
        val news = RecognisedProgram(kern.start.time, "Hírek", emptyList())
        assertEquals(2, worksOf(kern, listOf(news) + programs).size)
        assertEquals(0, worksOf(kern.copy(title = "Hírek"), programs + news).size)
    }

    @Test
    fun `pieces announced on air`() {
        val now = """{"at": "2026-12-25T21:06:00+00:00", "heard_until": "2026-12-25T21:05:00+00:00",
            "programme": {"id": 5, "starts_at": "2026-12-25T21:00:00+00:00", "ends_at": "2026-12-25T22:04:00+00:00",
              "title": "Ars nova", "episode": "", "description": "", "recognised": false},
            "piece": {"composer": "Benjamin Britten", "title": "A Ceremony of Carols op. 28", "performers": "",
              "starts_at": "2026-12-25T21:03:48.026001+00:00", "ends_at": null},
            "pieces": [{"composer": "Benjamin Britten", "title": "A Ceremony of Carols op. 28", "performers": "",
              "starts_at": "2026-12-25T21:03:48.026001+00:00", "ends_at": null}]}"""
        val piece = RecognisedWorks.parseNow(now)!!.works.single()
        assertEquals("Benjamin Britten: A Ceremony of Carols op. 28", piece.title)
        assertEquals(ms("2026-12-25T21:03:48.026Z"), piece.startMs)
        assertNull(RecognisedWorks.parseNow("""{"programme": null, "piece": null, "pieces": [], "heard_until": null}"""))
    }

    @Test
    fun `published items are kept unless the same work was recognised nearby`() {
        val hour = ms("2026-12-23T06:00:00Z")
        val published = listOf(
            Separator(hour, "Hírek. Időjárás"),
            Separator(hour + 600_000, "Antonín Dvořák (1841-1904): Karnevál-nyitány"),
            Separator(hour + 3_600_000, "Antonín Dvořák (1841-1904): Karnevál-nyitány")
        )
        val recognised = listOf(Separator(hour + 660_000, "Antonín Dvořák: Karnevál"))
        assertEquals(
            listOf(hour, hour + 660_000, hour + 3_600_000),
            RecognisedWorks.merge(recognised, published).map { it.startMs }
        )
        assertEquals(published, RecognisedWorks.merge(emptyList(), published))
    }
}
