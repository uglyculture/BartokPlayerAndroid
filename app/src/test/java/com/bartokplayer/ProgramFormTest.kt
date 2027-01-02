package com.bartokplayer

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Date

class ProgramFormTest {
    private val start = OffsetDateTime.parse("2026-12-30T20:00:00+01:00").toInstant().toEpochMilli()

    private fun form(json: String) = ProgramForm.parse(JSONObject(json), start)

    private fun clock(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.of("Europe/Budapest")).toLocalTime().toString().take(5)

    /** Real programmes as the server makes them. */
    private val real = RecognisedWorks.parseDay(javaClass.getResource("/details/forms.json")!!.readText())

    private fun real(title: String) = real.first { title in it.title || title in it.form!!.title || title in it.form!!.subtitles.joinToString() }.form!!

    @Test
    fun `every real programme has its pieces in order`() {
        assertTrue(real.size >= 8)
        for (program in real) {
            val form = program.form!!
            assertTrue(program.title, form.blocks.isNotEmpty())
            val starts = form.separators.map { it.startMs }
            assertEquals(program.title, starts.sorted().distinct(), starts)
            form.separators.forEach { assertNotNull(program.title, FormLayout.find(form.blocks, it.startMs)) }
        }
    }

    @Test
    fun `a movement is called by its work, too, and a group's pieces have its composer`() {
        val names = real("A Berlini").separators.map { it.title }
        assertTrue(names.toString(), names.any { it.startsWith("Pjotr Csajkovszkij: Anyegin – Polonéz") })
        assertTrue(names.toString(), names.any { it.startsWith("Georges Bizet: Az arles-i lány") })
    }

    @Test
    fun `bare titles are set smaller only when all of the list are bare`() {
        assertTrue(real("Orbit").blocks.all { it.isBare })
        val form = form("""{"items":[{"kind":"work","title":"A"},{"kind":"work","title":"B","note":"x"},{"kind":"talk","title":"C"}]}""")
        assertEquals(listOf(false, false, true), form.blocks.map { it.isBare })
    }

    @Test
    fun `works announced together may all be playing`() {
        val form = real("Orbit")
        assertEquals(1, form.separators.size)
        assertEquals(9, form.separators[0].followedBy.size)
        assertEquals("Barabás Lőrinc: Fanfare · Barabás Lőrinc: Red · …", form.separators[0].playingTitle)
        assertNull(FormLayout.position(form, true, form.separators[0].startMs))
    }

    @Test
    fun `movements without times belong to their work`() {
        val form = form("""{"items":[
            {"kind":"work","title":"Szonáta","starts_at":"2026-12-30T20:05:00+01:00","items":[{"kind":"part","title":"Allegro"},{"kind":"part","title":"Adagio"}]},
            {"kind":"work","title":"Dal","starts_at":"2026-12-30T20:25:00+01:00"}]}""")
        assertEquals(listOf("Szonáta", "Dal"), form.separators.map { it.title })
        assertTrue(form.separators.all { it.followedBy.isEmpty() })
        assertEquals(1 to 2, FormLayout.position(form, true, form.separators[0].startMs + 1))
    }

    @Test
    fun `a recording takes the title of its work when other works stand beside it`() {
        val form = form("""{"items":[{"kind":"work","title":"Ave Maria","composers":[{"name":"Franz Schubert"}],"about":["Dal."],"items":[
            {"kind":"performance","starts_at":"2026-12-30T20:05:00+01:00","credits":[{"role":"performer","name":"X"}]},
            {"kind":"performance","starts_at":"2026-12-30T20:09:00+01:00"},
            {"kind":"work","title":"Átirat","starts_at":"2026-12-30T20:15:00+01:00"}]}]}""")
        val work = form.blocks.single()
        assertTrue(work.isHidden)
        assertEquals(listOf("Ave Maria", "Ave Maria", "Átirat"), work.children.map { it.title })
        assertEquals(listOf("Dal."), work.children[0].about)
        assertEquals("Franz Schubert: Ave Maria", form.separators[0].title)
        assertEquals("X", form.separators[0].detail)
    }

    @Test
    fun `a conductor is always said to conduct, and nobody's instrument is repeated`() {
        val form = form("""{"credits":[{"role":"performer","name":"A","as":"zongora"}],"items":[{"kind":"work","title":"T","credits":[
            {"role":"conductor","name":"K"},{"role":"performer","name":"A","as":"zongora"},{"role":"performer","name":"B","as":"hegedű"}]}]}""")
        assertEquals(listOf("vezényel", "", "hegedű"), form.blocks[0].people.map { it.does })
    }

    @Test
    fun `what the title says is not repeated below it`() {
        val form = form("""{"title":"Lemezbemutató","subtitle":"Barabás: Orbit","album":"Barabás: Orbit","composers":[{"name":"Barabás Lőrinc"}],
            "credits":[{"role":"guest","name":"Barabás Lőrinc","as":"kompozíció, trombita"}]}""")
        assertEquals(listOf("Vendég: Barabás Lőrinc (kompozíció, trombita)"), form.facts.map { it.toString() })
    }

    @Test
    fun `a published time falls on the day that fits`() {
        val night = ProgramForm.parse(JSONObject("""{"items":[{"kind":"work","title":"A","time":"23:58"},{"kind":"work","title":"B","time":"0:08"}]}"""),
            OffsetDateTime.parse("2026-12-31T00:00:10+01:00").toInstant().toEpochMilli())
        assertEquals(listOf("23:58", "00:08"), night.separators.map { clock(it.startMs) })
        assertEquals(10 * 60_000L, night.separators[1].startMs - night.separators[0].startMs)
        assertTrue(!night.isHeard)
    }

    @Test
    fun `unknown fields and kinds do no harm`() {
        val form = form("""{"schema":1,"mood":{"x":1},"items":[{"kind":"jingle","title":"Szignál","starts_at":"tegnap","credits":"?"}]}""")
        assertEquals("Szignál", form.blocks.single().title)
        assertTrue(form.separators.isEmpty())
    }

    @Test
    fun `on air the latest announcements count until the finished list is there`() {
        fun known(title: String, finished: Boolean) = RecognisedProgram(start, "Est", emptyList(), finished, form = ProgramForm(title = title))
        val program = ProgramInfo("Est", Date(start), Date(start + 3_600_000), "")
        assertEquals("most", RecognisedWorks.complete(program, listOf(known("lista", false)), known("most", false)).form!!.title)
        assertEquals("lista", RecognisedWorks.complete(program, listOf(known("lista", true)), known("most", false)).form!!.title)
        assertEquals("lista", RecognisedWorks.complete(program, listOf(known("lista", false)), null).form!!.title)
    }
}
