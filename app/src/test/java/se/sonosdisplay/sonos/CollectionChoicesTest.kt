package se.sonosdisplay.sonos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading Sonos favorites, from examples shaped like the speakers' answers. */
class CollectionChoicesTest {

    private fun esc(text: String) = text
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun didl(body: String) =
        "<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
            "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" " +
            "xmlns:r=\"urn:schemas-rinconnetworks-com:metadata-1-0/\" " +
            "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\">$body</DIDL-Lite>"

    /** A favorite whose description has [inner] as its item or container. */
    private fun favorite(id: String, title: String, res: String, inner: String, art: String? = null, description: String = "") =
        "<item id=\"$id\" parentID=\"FV:2\" restricted=\"false\"><dc:title>$title</dc:title>" +
            "<upnp:class>object.itemobject.item.sonos-favorite</upnp:class>" +
            "<res protocolInfo=\"x:*:*:*\">${esc(res)}</res>" +
            (art?.let { "<upnp:albumArtURI>${esc(it)}</upnp:albumArtURI>" } ?: "") +
            "<r:description>$description</r:description>" +
            "<r:resMD>${esc(didl(inner))}</r:resMD></item>"

    @Test
    fun favoritesKeepAlbumsPlaylistsAndStations() {
        val result = didl(
            favorite(
                "FV:2/1", "Morning Radio", "x-sonosapi-stream:s1234?sid=254&flags=32&sn=1",
                "<item id=\"s1234\" parentID=\"p\" restricted=\"true\"><dc:title>Morning Radio</dc:title>" +
                    "<upnp:class>object.item.audioItem.audioBroadcast</upnp:class></item>",
                art = "http://cdn.example/s1234.png", description = "Radio service",
            ) +
                favorite(
                    "FV:2/2", "Blue Fields", "x-rincon-cpcontainer:1004206calbum%3aabc?sid=9&flags=8300&sn=2",
                    "<container id=\"1004206calbum%3aabc\" parentID=\"p\" restricted=\"true\"><dc:title>Blue Fields</dc:title>" +
                        "<upnp:class>object.container.album.musicAlbum</upnp:class><dc:creator>The Band</dc:creator></container>",
                    art = "/getaa?s=1&u=x", description = "Streaming album",
                ) +
                favorite(
                    "FV:2/3", "Road Trip", "x-rincon-cpcontainer:1006206cplaylist%3axyz?sid=9&flags=8300&sn=2",
                    "<container id=\"1006206cplaylist%3axyz\" parentID=\"p\" restricted=\"true\"><dc:title>Road Trip</dc:title>" +
                        "<upnp:class>object.container.playlistContainer</upnp:class></container>",
                ) +
                favorite(
                    "FV:2/4", "One Song", "x-sonos-http:track%3a1.mp3?sid=9",
                    "<item id=\"t1\" parentID=\"p\" restricted=\"true\"><dc:title>One Song</dc:title>" +
                        "<upnp:class>object.item.audioItem.musicTrack</upnp:class></item>",
                ),
        )
        val choices = SonosApi.parseFavorites(result)
        assertEquals(listOf("Morning Radio", "Blue Fields", "Road Trip"), choices.map { it.title })
        assertEquals(listOf(AlbumKind.RADIO, AlbumKind.ALBUM, AlbumKind.PLAYLIST), choices.map { it.kind })
        val album = choices[1]
        assertEquals("The Band", album.subtitle)
        assertEquals("x-rincon-cpcontainer:1004206calbum%3aabc?sid=9&flags=8300&sn=2", album.uri)
        assertEquals(listOf("/getaa?s=1&u=x"), album.artUrls)
        assertTrue(album.meta.contains("object.container.album.musicAlbum"))
        // A station without an artist names its service.
        assertEquals("Radio service", choices[0].subtitle)
    }

    @Test
    fun shortcutsWithoutLinkAreLeftOut() {
        val result = didl(
            "<item id=\"FV:2/9\" parentID=\"FV:2\" restricted=\"false\"><dc:title>Trending</dc:title>" +
                "<upnp:class>object.itemobject.item.sonos-favorite</upnp:class><res></res>" +
                "<r:resMD>${esc(didl("<item id=\"x\" parentID=\"x\" restricted=\"true\"><upnp:class>object.container</upnp:class></item>"))}</r:resMD></item>",
        )
        assertTrue(SonosApi.parseFavorites(result).isEmpty())
    }

    @Test
    fun aFavoriteWithABrokenDescriptionIsLeftOutAlone() {
        val broken = "<item id=\"FV:2/5\" parentID=\"FV:2\" restricted=\"false\"><dc:title>Odd</dc:title>" +
            "<res protocolInfo=\"x:*:*:*\">x-rincon-cpcontainer:odd</res>" +
            "<r:resMD>${esc("<DIDL-Lite><item id=\"x\"><dc:title>unclosed")}</r:resMD></item>"
        val album = favorite(
            "FV:2/6", "Blue Fields", "x-rincon-cpcontainer:1004206calbum%3aabc?sid=9&flags=8300&sn=2",
            "<container id=\"1004206calbum%3aabc\" parentID=\"p\" restricted=\"true\"><dc:title>Blue Fields</dc:title>" +
                "<upnp:class>object.container.album.musicAlbum</upnp:class></container>",
        )
        assertEquals(listOf("Blue Fields"), SonosApi.parseFavorites(didl(broken + album)).map { it.title })
    }
}
