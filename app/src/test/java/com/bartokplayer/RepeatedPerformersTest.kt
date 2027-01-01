package com.bartokplayer

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class RepeatedPerformersTest {
    private fun details(personnel: String, vararg listed: String) = ProgramDetails.parse(JSONObject().apply {
        put("show_title", "Hangverseny")
        put("listed", JSONArray(listed.mapIndexed { i, who ->
            JSONObject().put("composer", "Composer$i").put("title", "Mű").put("performers", who)
        }))
        put("details", JSONObject("""{"performance_personnel": $personnel, "venue": "Zeneakadémia"}"""))
    })!!

    private fun heard(vararg performers: String) = performers.mapIndexed { i, who -> Separator(i * 100L, "Mű $i", who) }

    /** What stands at each work, and above them. */
    private fun shown(details: ProgramDetails, heard: List<Separator>, finished: Boolean = true) =
        RepeatedPerformers.hide(details, heard, finished).let { s ->
            s.separators.map { it.detail } to s.details.performance.filter { it.role != SearchRole.VENUE }.map { it.toString() }
        }

    private val argerich = """{"soloists": [{"name": "Martha Argerich", "instrument": "zongora"}]}"""
    private val orchestra = """{"conductor": "Kovács János", "ensembles": ["Magyar Rádió Szimfonikus Zenekara"],
        "soloists": [{"name": "Ránki Dezső", "instrument": "zongora"}]}"""

    @Test
    fun `a soloist of the whole concert is named only above`() {
        val above = listOf("Közreműködik: Martha Argerich (zongora)")
        val names = Array(6) { "Martha Argerich" }
        assertEquals(List(6) { "" } to above, shown(details(argerich), heard(*names)))
        // Also while the first piece is on air.
        assertEquals(listOf("") to above, shown(details(argerich), heard("Martha Argerich"), finished = false))
    }

    @Test
    fun `whoever joins for one work stays there`() {
        assertEquals(
            listOf("", "Ránki Dezső, zongora"),
            shown(details(orchestra), heard(
                "Magyar Rádió Szimfonikus Zenekara, vezényel Kovács János",
                "Magyar Rádió Szimfonikus Zenekara, vezényel: Kovács János; Ránki Dezső, zongora")).first
        )
        val isserlis = """{"soloists": [{"name": "Steven Isserlis", "instrument": "gordonka"}]}"""
        assertEquals(
            listOf("", "Várjon Dénes (zongora)", "Philharmonia Zenekar, vezényel Paavo Järvi"),
            shown(details(isserlis), heard("Steven Isserlis", "Steven Isserlis, Várjon Dénes (zongora)",
                "Steven Isserlis, Philharmonia Zenekar, vezényel Paavo Järvi")).first
        )
    }

    @Test
    fun `whoever is missing at one work stays at the others`() {
        val works = heard("Ránki Dezső (zongora), Magyar Rádió Szimfonikus Zenekara, vezényel Kovács János", "Ránki Dezső (zongora)")
        assertEquals(listOf("Magyar Rádió Szimfonikus Zenekara, vezényel Kovács János", ""), shown(details(orchestra), works).first)
        // Nobody said who plays the second one.
        val unknown = heard("Martha Argerich", "")
        assertEquals(unknown.map { it.detail }, shown(details(argerich), unknown).first)
    }

    @Test
    fun `the first work alone does not tell who comes later`() {
        val first = heard("Magyar Rádió Szimfonikus Zenekara, vezényel Kovács János")
        assertEquals(first.map { it.detail }, shown(details(orchestra), first, finished = false).first)
    }

    @Test
    fun `another role than usual is named`() {
        val both = """{"conductor": "Kristian Bezuidenhout", "ensembles": ["Concerto Copenhagen"]}"""
        assertEquals(
            listOf("", "", "Kristian Bezuidenhout, fortepianón közreműködik és vezényel"),
            shown(details(both), heard("Concerto Copenhagen; Kristian Bezuidenhout, vezényel", "Concerto Copenhagen; Kristian Bezuidenhout, vezényel",
                "Concerto Copenhagen; Kristian Bezuidenhout, fortepianón közreműködik és vezényel")).first
        )
    }

    @Test
    fun `whoever is missing above is added there once everything is known`() {
        val singer = """{"soloists": [{"name": "Szvorák Katalin", "instrument": "népdalénekes"}]}"""
        val songs = heard("Szvorák Katalin; Monarchia zenekar", "Szvorák Katalin; Monarchia zenekar")
        assertEquals(listOf("", "") to listOf("Közreműködik: Szvorák Katalin (népdalénekes), Monarchia zenekar"), shown(details(singer), songs))
        assertEquals(listOf("Monarchia zenekar", "Monarchia zenekar"), shown(details(singer), songs, finished = false).first)
        assertEquals(listOf("Vezényel: Josep Pons", "Közreműködik: A Capitole Zenekara"),
            shown(details("{}"), heard("A Capitole Zenekara, vezényel Josep Pons", "A Capitole Zenekara, vezényel Josep Pons")).second)
    }

    @Test
    fun `an orchestra spelled in another way is not added again`() {
        val rome = """{"ensembles": ["Római Rádió, Televízió Zenekara"]}"""
        val acts = heard("A Római Rádió és Televízió Zenekara", "A Római Rádió és Televízió Zenekara")
        assertEquals(listOf("", "") to listOf("Közreműködik: Római Rádió, Televízió Zenekara"), shown(details(rome), acts))
    }

    @Test
    fun `members and chorus masters in brackets are not repeated either`() {
        val trio = """{"members": [{"name": "Rafael Mário", "instrument": "zongora"}, {"name": "Hidász Tamás", "instrument": "dob"}]}"""
        val name = "Rafael Mário Trió (Rafael Mário – zongora; Hidász Tamás – dob)"
        assertEquals(listOf("", "") to listOf("Közreműködik: Rafael Mário (zongora), Hidász Tamás (dob), Rafael Mário Trió"),
            shown(details(trio), heard(name, name)))
        val choir = """{"choirs": ["Cantemus Vegyeskar"], "chorus_master": "Szabó Soma"}"""
        assertEquals(listOf(""), shown(details(choir), heard("Cantemus Vegyeskar (karig.: Szabó Soma)")).first)
        val guest = heard("Cantemus Vegyeskar (karig.: Somos Csaba)")
        assertEquals(guest.map { it.detail }, shown(details(choir), guest).first)
    }

    @Test
    fun `before the broadcast the list of the description decides`() {
        fun listed(vararg who: String) = RepeatedPerformers.hide(details(argerich, *who), emptyList(), false).details.works.map { it.performers }
        assertEquals(listOf("", "Charles Dutoit – vezényel"), listed("Argerich – zongora", "Argerich, Charles Dutoit – vezényel"))
        assertEquals(listOf("", "Argerich", ""), listed("", "Argerich", ""))
    }
}
