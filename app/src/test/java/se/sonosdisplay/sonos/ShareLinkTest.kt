package se.sonosdisplay.sonos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareLinkTest {

    @Test
    fun readsShareLinksOfAlbumsAndPlaylists() {
        assertEquals(
            ShareLink(AlbumKind.ALBUM, "1LszH7Tu8af3uWzi2VhQcQ"),
            ShareLink.parse("https://open.spotify.com/album/1LszH7Tu8af3uWzi2VhQcQ?si=abc123"),
        )
        assertEquals(
            ShareLink(AlbumKind.PLAYLIST, "37i9dQZF1DXcBWIGoYBM5M"),
            ShareLink.parse(" https://open.spotify.com/intl-sv/playlist/37i9dQZF1DXcBWIGoYBM5M "),
        )
        assertEquals(ShareLink(AlbumKind.ALBUM, "abc"), ShareLink.parse("spotify:album:abc"))
        assertNull(ShareLink.parse("https://open.spotify.com/track/7bCzddZdqYTvkudliLxMh1"))
        assertNull(ShareLink.parse("hello"))
    }

    @Test
    fun buildsWhatSonosPlays() {
        val album = ShareLink(AlbumKind.ALBUM, "XYZ")
        assertEquals("x-rincon-cpcontainer:1004206cspotify%3aalbum%3aXYZ?sid=9&flags=8300&sn=7", album.uri(7))
        val meta = album.meta("Rock & Roll")
        assertTrue(meta.contains("<dc:title>Rock &amp; Roll</dc:title>"))
        assertTrue(meta.contains("object.container.album.musicAlbum"))
        assertTrue(meta.contains("SA_RINCON2311_X_#Svc2311-0-Token"))
        val list = ShareLink(AlbumKind.PLAYLIST, "PL")
        assertTrue(list.uri(3).startsWith("x-rincon-cpcontainer:1006206cspotify%3aplaylist%3aPL?"))
        assertTrue(list.meta("Mix").contains("object.container.playlistContainer"))
    }

    @Test
    fun findsTheSpotifyAccountInLinks() {
        assertEquals(7, ShareLink.accountIn("<res>x-sonos-spotify:spotify%3atrack%3aA?sid=9&amp;flags=8232&amp;sn=7</res>"))
        assertEquals(2, ShareLink.accountIn("x-rincon-cpcontainer:1004206cspotify%3aalbum%3aB?sid=9&flags=8300&sn=2"))
        // Other services and links without an account do not count.
        assertNull(ShareLink.accountIn("x-sonosapi-stream:s25059?sid=333&amp;flags=32&amp;sn=16 sid=9&amp;flags=0"))
    }

    @Test
    fun findsEveryAccount() {
        fun link(account: Int) = "x-sonos-spotify:spotify%3atrack%3aA?sid=9&amp;flags=8232&amp;sn=$account"
        assertEquals(listOf(5, 3), ShareLink.accountsIn(link(5) + " " + link(3) + " " + link(5)))
        assertEquals(emptyList<Int>(), ShareLink.accountsIn("x-file-cifs://nas/a.mp3"))
    }

    @Test
    fun readsTitleArtistAndCover() {
        val (title, thumb) = ShareLink.parseOembed("""{"title":"Hatari!","thumbnail_url":"https://i.example/s.jpg"}""")
        assertEquals("Hatari!", title)
        assertEquals("https://i.example/s.jpg", thumb)
        val page = """<meta property="og:title" content="Lyssna på Hatari!"/>""" +
            """<meta property="og:description" content="Simon &amp; Garfunkel · Album · 1962 · 10 songs"/>""" +
            """<meta property="og:image" content="https://i.example/l.jpg"/>"""
        assertEquals("Simon & Garfunkel" to "https://i.example/l.jpg", ShareLink.parsePage(page))
        assertEquals(null to null, ShareLink.parsePage("<html></html>"))
    }

    @Test
    fun theSameAlbumIsFoundInUrisWithOtherFlags() {
        val link = ShareLink(AlbumKind.ALBUM, "2fenSS68JI1h4Fo296JfGr")
        assertEquals(link, ShareLink.fromUri(link.uri(7)))
        assertEquals(link, ShareLink.fromUri("x-rincon-cpcontainer:1004206cspotify%3Aalbum%3A2fenSS68JI1h4Fo296JfGr?sid=9&flags=8232&sn=3"))
        assertEquals("album:2fenSS68JI1h4Fo296JfGr", link.key)
    }

    @Test
    fun oldPlaylistUrisAndOtherServicesAreKnown() {
        assertEquals(
            ShareLink(AlbumKind.PLAYLIST, "37i9dQZF1DXcBWIGoYBM5M"),
            ShareLink.fromUri("x-rincon-cpcontainer:10062a6cspotify%3auser%3aspotify%3aplaylist%3a37i9dQZF1DXcBWIGoYBM5M?sid=9&flags=10860&sn=7"),
        )
        assertNull(ShareLink.fromUri("x-sonosapi-stream:s1234?sid=254&flags=32&sn=1"))
    }
}
