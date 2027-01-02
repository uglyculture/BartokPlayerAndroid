package com.bartokplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Date

class FavoriteWorksTest {
    private val start = 1_800_000_000_000L
    private fun at(minute: Int) = start + minute * 60_000L

    private fun program(recognised: List<Separator>, finished: Boolean = true, details: ProgramDetails? = null, moved: Int = 0) =
        ProgramInfo("Hangverseny", Date(at(moved)), Date(at(60)), "", recognised, finished, details)

    private val schubert = Separator(at(0), "Schubert: Esz-dúr zongoratrió", "Takács Trió", endMs = at(20))
    private val brahms = Separator(at(25), "Brahms: Intermezzo", "Ránki Dezső")

    @Test
    fun `a work is saved with its programme, performers and end`() {
        val fav = FavoriteWorks.create(program(listOf(schubert, brahms)), at(0))!!
        assertEquals(Favorite("Schubert: Esz-dúr zongoratrió", at(0), at(20), "Takács Trió",
            Favorite.Program("Hangverseny", at(0), at(60)), settled = true), fav)
        // The last one lasts until the end of the programme, unless more may come.
        assertEquals(at(60), FavoriteWorks.create(program(listOf(schubert, brahms)), at(25))!!.endMs)
        assertEquals(0L, FavoriteWorks.create(program(listOf(schubert, brahms), finished = false), at(25))!!.endMs)
        assertNull(FavoriteWorks.create(program(listOf(schubert)), at(7)))
    }

    @Test
    fun `movements and recording are kept, and the programme's performers if the work names none`() {
        val details = ProgramDetails(
            performance = listOf(CreditLine("Vezényel", SearchRole.CONDUCTOR, listOf(CreditLine.Name("Fischer Iván")))),
            works = listOf(ListedWork("Brahms", "Intermezzo", "", parts = listOf(WorkPart("a", "Andante")), recording = "Bécs, 1999"))
        )
        val fav = FavoriteWorks.create(program(listOf(brahms.copy(detail = "")), details = details), at(25))!!
        assertEquals("Vezényel: Fischer Iván\na) Andante\nFelvétel: Bécs, 1999", fav.description)
    }

    @Test
    fun `a programme and its first work are separate favorites`() {
        val whole = Favorite("Hangverseny", at(0), at(60), "")
        val first = FavoriteWorks.create(program(listOf(schubert)), at(0))!!
        assertEquals(2, listOf(whole, first).distinctBy { it.key }.size)
        assertEquals(setOf(at(0)), FavoriteWorks.starred(program(listOf(schubert)), listOf(whole, first)).keys)
        assertEquals(emptySet<Long>(), FavoriteWorks.starred(program(listOf(schubert)), listOf(whole)).keys)
    }

    @Test
    fun `a work starred on air gets its final times when the programme is complete`() {
        val fav = FavoriteWorks.create(program(listOf(schubert, brahms), finished = false), at(25))!!
        val final = brahms.copy(startMs = at(26), endMs = at(33))
        val complete = program(listOf(schubert, final), moved = 1)
        // The star stays on it, and only on it.
        assertEquals(setOf(at(26)), FavoriteWorks.starred(complete, listOf(fav)).keys)
        val settled = FavoriteWorks.settle(listOf(fav), listOf(complete)).single()
        assertEquals(at(26) to at(33), settled.startMs to settled.endMs)
        assertEquals(true, settled.settled)
        assertEquals(listOf(fav), FavoriteWorks.settle(listOf(fav), listOf(program(listOf(final), finished = false))))
    }

    @Test
    fun `the end of a work starred on air is known once the next one starts`() {
        val fav = FavoriteWorks.create(program(listOf(brahms), finished = false), at(25))!!
        assertNull(FavoriteWorks.endOf(fav, program(listOf(brahms), finished = false)))
        val next = Separator(at(34), "Liszt: Haláltánc")
        assertEquals(at(34), FavoriteWorks.endOf(fav, program(listOf(brahms, next), finished = false)))
    }

    @Test
    fun `a work missing from the complete list stays as it was saved`() {
        val fav = FavoriteWorks.create(program(listOf(schubert, brahms), finished = false), at(25))!!
        assertEquals(listOf(fav.copy(settled = true)), FavoriteWorks.settle(listOf(fav), listOf(program(listOf(schubert)))))
    }

    @Test
    fun `favorites survive saving, also those from older versions`() {
        val favorites = listOf(
            FavoriteWorks.create(program(listOf(schubert)), at(0))!!,
            Favorite("Régi", at(1), at(2), null), Favorite("Műsor", at(3), at(4), "leírás")
        )
        assertEquals(favorites, FavoritesStore.decode(FavoritesStore.encode(favorites)))
        assertEquals(listOf(Favorite("Régi", 5, 9, "x")),
            FavoritesStore.decode("""[{"title":"Régi","start":5,"end":9,"description":"x"}]"""))
    }
}
