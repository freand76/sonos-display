package se.sonosdisplay

import se.sonosdisplay.sonos.AlbumKind
import se.sonosdisplay.sonos.LibraryAlbum
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/** How albums are ordered and filed by letter, as on a record shelf. */
object AlbumShelf {

    /** The letter of albums without an artist, such as compilations. */
    const val VARIOUS = "VA"

    /** The mark of the playlists' section, after the albums. */
    const val PLAYLISTS = "♫"

    /** The mark of the radio stations' section, last. */
    const val RADIO = "📻"

    /**
     * [albums] sorted by artist and title, in Swedish order and ignoring a
     * leading "The"; albums without an artist, such as compilations, last.
     * Playlists and then radio stations follow, each by name.
     */
    fun sort(albums: List<LibraryAlbum>): List<LibraryAlbum> {
        val collator = Collator.getInstance(Locale("sv"))
        return albums.sortedWith(
            compareBy<LibraryAlbum> { it.kind.ordinal }
                .thenComparator { a, b ->
                    if (a.kind != AlbumKind.ALBUM) 0 else compareValues(a.artist.isNullOrBlank(), b.artist.isNullOrBlank())
                }
                .thenComparator { a, b ->
                    if (a.kind != AlbumKind.ALBUM) 0 else collator.compare(sortName(a.artist), sortName(b.artist))
                }
                .thenComparator { a, b -> collator.compare(a.title, b.title) },
        )
    }

    /** The artist as sorted: without a leading "The", ignoring case. */
    fun sortName(artist: String?) = artist.orEmpty().removePrefix("The ").lowercase()

    /**
     * The letter [album] is filed under: its artist's first letter, "#" for
     * digits and signs, [VARIOUS] without an artist; [PLAYLISTS] and [RADIO]
     * for the sections of playlists and stations. Å, Ä and Ö are letters of
     * their own, as in Swedish; other accents are filed under the plain letter.
     */
    fun letterOf(album: LibraryAlbum): String {
        if (album.kind == AlbumKind.PLAYLIST) return PLAYLISTS
        if (album.kind == AlbumKind.RADIO) return RADIO
        if (album.artist.isNullOrBlank()) return VARIOUS
        val first = sortName(album.artist).trimStart().firstOrNull()?.uppercaseChar() ?: return "#"
        val plain = if (first in "ÅÄÖ") first else Normalizer.normalize(first.toString(), Normalizer.Form.NFD)[0]
        return if (plain.isLetter()) plain.toString() else "#"
    }

    /**
     * The letters of the sorted [albums], each with the position its albums
     * start at. A letter sorted apart from its first run keeps only that run.
     */
    fun letters(albums: List<LibraryAlbum>): List<Pair<String, Int>> {
        val out = ArrayList<Pair<String, Int>>()
        val seen = HashSet<String>()
        for ((i, album) in albums.withIndex()) {
            val letter = letterOf(album)
            if (seen.add(letter)) out += letter to i
        }
        return out
    }

    /**
     * The indexes in [starts], the positions where each letter begins, of
     * the letters whose albums are on screen from position [first] to [last];
     * empty when nothing is on screen.
     */
    fun lettersShown(starts: List<Int>, first: Int, last: Int): IntRange {
        if (starts.isEmpty() || first < 0 || last < first) return IntRange.EMPTY
        fun letterAt(position: Int) = starts.indexOfLast { it <= position }.coerceAtLeast(0)
        return letterAt(first)..letterAt(last)
    }
}
