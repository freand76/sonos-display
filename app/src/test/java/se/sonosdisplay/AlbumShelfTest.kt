package se.sonosdisplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import se.sonosdisplay.sonos.AlbumKind
import se.sonosdisplay.sonos.LibraryAlbum

class AlbumShelfTest {

    private fun album(title: String, artist: String?) = LibraryAlbum("A:ALBUM/$title", title, artist, "/art", "uri")

    private fun entry(title: String, kind: AlbumKind, artist: String? = null) =
        LibraryAlbum("C:$title", title, artist, "collection:$title", "uri", kind = kind, meta = "meta")

    @Test
    fun putsPlaylistsThenStationsAfterTheAlbumsInSections() {
        val sorted = AlbumShelf.sort(
            listOf(
                entry("Talk", AlbumKind.RADIO),
                entry("Summer", AlbumKind.PLAYLIST),
                album("Hits", null),
                entry("Beats", AlbumKind.PLAYLIST),
                entry("Morning", AlbumKind.RADIO),
                album("Mid", "Cure"),
            ),
        )
        assertEquals(listOf("Mid", "Hits", "Beats", "Summer", "Morning", "Talk"), sorted.map { it.title })
        assertEquals(
            listOf("C" to 0, AlbumShelf.VARIOUS to 1, AlbumShelf.PLAYLISTS to 2, AlbumShelf.RADIO to 4),
            AlbumShelf.letters(sorted),
        )
    }

    @Test
    fun sortsByArtistIgnoringTheThenByTitle() {
        val sorted = AlbumShelf.sort(
            listOf(
                album("Zeta", "The Beta Band"),
                album("Alpha", "The Beta Band"),
                album("Only", "Abba"),
                album("Mid", "Cure"),
            ),
        )
        assertEquals(listOf("Only", "Alpha", "Zeta", "Mid"), sorted.map { it.title })
    }

    @Test
    fun putsSwedishLettersAfterZAndAlbumsWithoutArtistLast() {
        val sorted = AlbumShelf.sort(
            listOf(
                album("Hits", null),
                album("Ö", "Östen"),
                album("Ä", "Ägget"),
                album("Å", "Åsa"),
                album("Z", "Zappa"),
            ),
        )
        assertEquals(listOf("Z", "Å", "Ä", "Ö", "Hits"), sorted.map { it.title })
    }

    @Test
    fun filesAlbumsUnderTheirArtistsFirstLetter() {
        assertEquals("B", AlbumShelf.letterOf(album("x", "The Beatles")))
        assertEquals("B", AlbumShelf.letterOf(album("x", "beck")))
        assertEquals("E", AlbumShelf.letterOf(album("x", "Édith Piaf")))
        assertEquals("Ö", AlbumShelf.letterOf(album("x", "Östen")))
        assertEquals("#", AlbumShelf.letterOf(album("x", "2 Unlimited")))
        assertEquals(AlbumShelf.VARIOUS, AlbumShelf.letterOf(album("x", null)))
        assertEquals(AlbumShelf.VARIOUS, AlbumShelf.letterOf(album("x", " ")))
    }

    @Test
    fun listsEachLetterOnceWhereItStarts() {
        val albums = AlbumShelf.sort(
            listOf(album("1", "Abba"), album("2", "Abba"), album("3", "Cure"), album("4", null)),
        )
        assertEquals(listOf("A" to 0, "C" to 2, AlbumShelf.VARIOUS to 3), AlbumShelf.letters(albums))
    }

    @Test
    fun marksTheLettersOfTheAlbumsOnScreen() {
        // A from 0, B from 10, C from 20.
        val starts = listOf(0, 10, 20)
        assertEquals(0..0, AlbumShelf.lettersShown(starts, 0, 9))
        assertEquals(0..1, AlbumShelf.lettersShown(starts, 5, 12))
        assertEquals(1..2, AlbumShelf.lettersShown(starts, 10, 30))
        assertTrue(AlbumShelf.lettersShown(starts, -1, -1).isEmpty())
        assertTrue(AlbumShelf.lettersShown(emptyList(), 0, 5).isEmpty())
    }
}
