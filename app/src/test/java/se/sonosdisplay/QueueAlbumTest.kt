package se.sonosdisplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import se.sonosdisplay.sonos.AlbumTrack
import se.sonosdisplay.sonos.Track

class QueueAlbumTest {

    private fun track(
        number: Int,
        position: Int = 0,
        duration: Int = 200,
        fromQueue: Boolean = true,
        isStream: Boolean = false,
        artist: String? = "Singer",
        albumArtist: String? = "Band",
    ) = Track("T$number", artist, "Record", null, position, duration, isStream, "file$number", number, fromQueue, albumArtist)

    private fun queued(number: Int) = AlbumTrack("T$number", "Singer", "Record", "file$number", number, "Band")

    private val run = listOf(queued(4), queued(5), queued(6))

    @Test
    fun choosesTracksOnlyFromTheQueue() {
        assertTrue(QueueAlbum.canChooseTrack(track(5)))
        assertFalse(QueueAlbum.canChooseTrack(track(5, fromQueue = false)))
        assertFalse(QueueAlbum.canChooseTrack(track(5, isStream = true)))
        assertFalse(QueueAlbum.canChooseTrack(track(0)))
        assertFalse(QueueAlbum.canChooseTrack(null))
    }

    @Test
    fun findsTheTrackInTheAlbumByNumberAndFile() {
        assertEquals(1, QueueAlbum.indexOf(run, track(5)))
        assertEquals(-1, QueueAlbum.indexOf(run, track(7)))
        // Same number, another file: the queue changed.
        assertEquals(-1, QueueAlbum.indexOf(run, track(5).copy(trackUri = "other")))
    }

    @Test
    fun playedThroughOnlyAtTheEndOfTheLastTrack() {
        assertTrue(QueueAlbum.playedThrough(run, track(6, position = 195), marginSec = 8))
        assertFalse(QueueAlbum.playedThrough(run, track(6, position = 100), marginSec = 8))
        assertFalse(QueueAlbum.playedThrough(run, track(5, position = 199), marginSec = 8))
        assertFalse(QueueAlbum.playedThrough(run, track(6, position = 195, duration = 0), marginSec = 8))
        assertFalse(QueueAlbum.playedThrough(emptyList(), track(6, position = 195), marginSec = 8))
    }

    @Test
    fun namesTheAlbumArtistButNotForCompilations() {
        assertEquals("Band", QueueAlbum.albumArtist(track(1)))
        assertEquals("Singer", QueueAlbum.albumArtist(track(1, albumArtist = null)))
        assertNull(QueueAlbum.albumArtist(track(1, albumArtist = "(Compilations)")))
    }

    @Test
    fun looksUpTheAlbumArtistFirst() {
        assertEquals(listOf("Band", "Singer"), QueueAlbum.artistNames(track(1)))
        assertEquals(listOf("Singer"), QueueAlbum.artistNames(track(1, albumArtist = "(Compilations)")))
        assertEquals(listOf("Band"), QueueAlbum.artistNames(track(1, artist = "Band")))
    }

    @Test
    fun showsClockTimes() {
        assertEquals("0:07", clockTime(7))
        assertEquals("3:27", clockTime(207))
        assertEquals("1:02:03", clockTime(3723))
    }
}
