package se.sonosdisplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import se.sonosdisplay.sonos.AlbumKind
import se.sonosdisplay.sonos.LibraryAlbum
import java.io.File

class AlbumCollectionTest {

    private val dir = File("/frame/files/collection")

    @Test
    fun entriesSurviveSavingAndReading() {
        val entries = listOf(
            LibraryAlbum(
                id = "a1", title = "Blue Fields", artist = "The Band", artPath = "collection:a1:5",
                uri = "x-rincon-cpcontainer:album", kind = AlbumKind.ALBUM, meta = "<DIDL-Lite/>",
                coverFile = File(dir, "a1.jpg").path, sourceId = "FV:2/16",
            ),
            LibraryAlbum(
                id = "p1", title = "Summer", artist = null, artPath = "collection:p1:7",
                uri = "x-rincon-cpcontainer:playlist", kind = AlbumKind.PLAYLIST, meta = "<DIDL-Lite/>",
                coverFile = File(dir, "p1.jpg").path, sourceId = "FV:2/17", coverPending = true,
            ),
        )
        assertEquals(entries, AlbumCollection.fromJson(AlbumCollection.toJson(entries), dir))
    }

    @Test
    fun unknownKindsAreLeftOut() {
        val text = """{"version":1,"entries":[{"key":"x","title":"T","kind":"PODCAST","uri":"u","meta":"m"},
            {"key":"y","title":"Station","artist":null,"kind":"RADIO","uri":"u2","meta":"m2"}]}"""
        val read = AlbumCollection.fromJson(text, dir)
        assertEquals(listOf("Station"), read.map { it.title })
        assertNull(read[0].artist)
        assertEquals("m2", read[0].meta)
    }

    @Test
    fun keysAreStableAndDiffer() {
        assertEquals(AlbumCollection.keyOf("uri-1"), AlbumCollection.keyOf("uri-1"))
        assertNotEquals(AlbumCollection.keyOf("uri-1"), AlbumCollection.keyOf("uri-2"))
        assertEquals(16, AlbumCollection.keyOf("uri-1").length)
    }
}
