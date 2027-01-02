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
        assertEquals(listOf(0, 1), ProgramPosition.places(details.works, pieces).map { it?.work })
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

    @Test
    fun `full programmes include those in which a found work is played`() {
        fun work(title: String, hour: Int) = """{"composer": "Bach", "title": "$title", "performers": "", "starts_at": null,
            "ends_at": null, "programme_title": "Koncert $hour", "programme_starts_at": "2026-12-22T$hour:00:00+00:00",
            "programme_ends_at": "2026-12-22T$hour:50:00+00:00", "matched": ["Bach"]}"""
        val found = RecognisedWorks.parseSearch("""{"works": [${work("Magnificat", 18)}, ${work("Air", 18)}, ${work("Chaconne", 20)}],
            "programmes": [{"title": "Koncert 20", "description": "1. Bach: Chaconne", "starts_at": "2026-12-22T20:00:00+00:00",
              "ends_at": "2026-12-22T20:50:00+00:00"}]}""")
        assertEquals(listOf("Bach: Magnificat", "Bach: Air", "Bach: Chaconne"), found.hits(SearchScope.WORKS).map { it.title })
        val programs = found.hits(SearchScope.PROGRAMS)
        assertEquals(listOf("Koncert 20", "Koncert 18"), programs.map { it.title })
        assertEquals(listOf("1. Bach: Chaconne", "Bach: Magnificat\nBach: Air"), programs.map { it.detail })
        assertEquals(listOf(listOf("Bach"), listOf("Bach")), programs.map { it.matched })
        assertEquals(programs[1].programStartMs, programs[1].playMs)
    }

    // "Mesterek órája" of 30 December 2026, as the server described it, with what was announced on air.
    private val master = ProgramDetails.parse(JSONObject(
        javaClass.getResource("/details/mesterek-oraja-2026-12-30.json")!!.readText()))!!
    private val announced = listOf(
        "Giuseppe Verdi: Simon Boccanegra – Amelia áriája (I. felvonás)",
        "Giuseppe Verdi: Alfréd áriája a Traviatából, II. felvonás",
        "Ruggero Leoncavallo: Nedda áriája (Madárdal) az I. felvonásból, a Bajazzók című operából",
        "Ruggero Leoncavallo: Bajazzók – Canio áriája (Vesti la giubba), I. felvonás",
        "Ruggero Leoncavallo: Canio áriája (Vesti la giubba) a Bajazzók című operából",
        "Antonín Dvořák: Ruszalka áriája (Dal a Holdhoz)",
        "Camille Saint-Saëns: Bacchanália a Sámson és Delila című operából",
        "Ottorino Respighi: Róma fenyői"
    ).mapIndexed { i, title -> Separator(i * 100L, title) }

    @Test
    fun `everything the description says about a work is kept`() {
        val respighi = master.works.last()
        assertEquals("Ottorino Respighi: Róma fenyői", respighi.fullTitle)
        assertEquals(listOf("a) A Villa Borghese fenyői", "b) Fenyők a katakombák mellett", "c) A Gianicolo fenyői",
            "d) Fenyők a Via Appián"), respighi.parts.map { it.fullTitle })
        assertEquals("Zeneakadémia, Nagyterem, 1978. 02. 08.", respighi.recording)
        assertEquals("Magyar Állami Hangversenyzenekar", respighi.performers)
        assertEquals("Kincses Veronika – szoprán, Magyar Állami Operaház Zenekara", master.works[0].parts[0].performers)
        assertEquals("Kingsway Hall, London, 1977", master.works[1].recording)
    }

    @Test
    fun `arias announced one by one belong to one entry`() {
        assertEquals(
            listOf(0 to 0, 0 to 1, 1 to 0, 1 to 1, 1 to 1, 2 to null, 3 to null, 4 to null),
            ProgramPosition.places(master.works, announced).map { it?.work to it?.part }
        )
        assertEquals(5 to 5, ProgramPosition.at(ProgramInfo("", Date(0), Date(9000), "", details = master), announced, 750))
    }

    @Test
    fun `years and encores are shown, and a list made in another way stays as it is`() {
        val works = ProgramDetails.parse(JSONObject("""{"listed": [
            {"composer": "Arvo Pärt", "title": "Magnificat", "performers": "X"}, {"composer": "Bach", "title": "Air", "performers": ""}],
            "details": {"works": [{"composer": {"name": "Arvo Pärt", "birth_year": 1935}, "title": "Magnificat", "is_encore": true},
                                  {"composer": {"name": "Händel"}, "title": "Largo"}]}}"""))!!.works
        assertEquals(listOf("Ráadás – Arvo Pärt (1935–): Magnificat", "Bach: Air"), works.map { it.fullTitle })
    }

    @Test
    fun `parts left in one line are taken apart`() {
        fun work(title: String) = ProgramDetails.parse(JSONObject().put("listed", org.json.JSONArray().put(
            JSONObject().put("composer", "Anton Bruckner").put("title", title).put("performers", "X"))))!!.works.single()

        val motets = work("Három motetta – a) Ave Maria, b) Christus factus est, c) Locus iste")
        assertEquals("Anton Bruckner: Három motetta", motets.fullTitle)
        assertEquals(listOf("a) Ave Maria", "b) Christus factus est", "c) Locus iste"), motets.parts.map { it.fullTitle })
        val untitled = work("a) G-dúr szonáta – Allegro, b) C-dúr szonáta – Adagio")
        assertEquals("Anton Bruckner", untitled.fullTitle)
        assertEquals("a) G-dúr szonáta – Allegro", untitled.parts[0].fullTitle)
        assertEquals(emptyList<WorkPart>(), work("Szvit – a) Induló").parts)
        assertEquals("X", motets.performers)
    }
}
