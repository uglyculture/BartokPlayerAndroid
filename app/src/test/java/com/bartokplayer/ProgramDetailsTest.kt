package com.bartokplayer

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Date

class ProgramDetailsTest {
    private val json = """{"show_title": "Esti koncert", "episode_title": "A Fesztiválzenekar",
        "listed": [{"composer": "Bartók Béla", "title": "Tánc-szvit", "performers": ""},
                   {"composer": "Franz Schubert", "title": "IV. (c-moll) szimfónia", "performers": ""},
                   {"composer": "Franz Schubert", "title": "Rosamunda – nyitány", "performers": "ráadás"},
                   {"composer": "Pjotr Csajkovszkij", "title": "Diótörő", "performers": ""}],
        "details": {"performance_personnel": {"conductor": "Fischer Iván", "ensembles": ["Budapesti Fesztiválzenekar"],
                      "soloists": [{"name": "Ránki Dezső", "instrument": "zongora"}, 7], "members": "?!" },
                    "staff": {"presenter": ["Katona Márta"], "editor": null},
                    "venue": "Müpa", "city": "Budapest", "performance_date": "2026-11-20", "cast": {"odd": true}}}"""
    private val details = ProgramDetails.parse(JSONObject(json))!!

    private fun program(recognised: List<Separator> = emptyList(), all: Boolean = false) =
        ProgramInfo("Esti koncert", Date(0), Date(10_000), "", recognised, all, details)

    @Test
    fun `fields become lines and odd values are left out`() {
        assertEquals("Vezényel: Fischer Iván", details.performance[0].toString())
        assertEquals("Közreműködik: Ránki Dezső (zongora), Budapesti Fesztiválzenekar, ?!", details.performance[1].toString())
        assertEquals("Helyszín: Müpa, Budapest (2026. 11. 20.)", details.performance.last().toString())
        assertEquals("Műsorvezető: Katona Márta", details.staff.single().toString())
        assertNull(ProgramDetails.parse(JSONObject("""{"details": "?", "listed": null}""")))
    }

    @Test
    fun `the piece announced on air is found in the list`() {
        val pieces = listOf(Separator(100, "Bartók Béla: Táncszvit"), Separator(200, "Franz Schubert: c-moll szimfónia"))
        assertEquals(listOf(100L, 200L, null, null), ProgramPosition.match(details.works, pieces).map { it?.startMs })
        assertEquals(1 to 4, ProgramPosition.at(program(), pieces, 150))
        assertEquals(2 to 4, ProgramPosition.at(program(), pieces, 250))
        assertNull(ProgramPosition.at(program(), pieces, 50))
    }

    @Test
    fun `no position where it could be one of several works or none`() {
        assertNull(ProgramPosition.at(program(), listOf(Separator(100, "Franz Schubert: Zenekari mű")), 150))
        assertNull(ProgramPosition.at(program(), listOf(Separator(100, "Joseph Haydn: Szimfónia")), 150))
        assertNull(ProgramPosition.at(program(), listOf(Separator(100, "Bartók Béla: Tánc-szvit", followedBy = listOf("X"))), 150))
    }

    @Test
    fun `without a published list only a finished programme has a position`() {
        val works = listOf(Separator(100, "A"), Separator(200, "B"))
        assertNull(ProgramPosition.at(program(works).copy(details = null), works, 150))
        assertEquals(1 to 2, ProgramPosition.at(program(works, all = true).copy(details = null), works, 150))
    }

    @Test
    fun `search results`() {
        val found = RecognisedWorks.parseSearch("""{"names": [{"role": "conductor", "name": "Fischer Iván", "programmes": 3}],
            "works": [{"composer": "Bartók Béla", "title": "Tánc-szvit", "performers": "", "starts_at": null, "ends_at": null,
              "programme_title": "Esti koncert", "programme_starts_at": "2026-12-22T18:00:00+00:00",
              "programme_ends_at": "2026-12-22T20:00:00+00:00", "matched": ["Fischer Iván"]}], "programmes": []}""")
        assertEquals(FoundName("Fischer Iván", SearchRole.CONDUCTOR, 3), found.names.single())
        val hit = found.works.single()
        assertEquals("Bartók Béla: Tánc-szvit", hit.title)
        assertEquals(hit.programStartMs, hit.playMs)
        assertEquals(listOf("Fischer Iván"), hit.matched)
    }
}
