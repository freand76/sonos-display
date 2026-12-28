package se.sonosdisplay.sonos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parsing of the speakers' answers, from examples shaped like theirs. */
class SonosApiTest {

    private fun esc(text: String) = text
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun didl(body: String) =
        "<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
            "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" " +
            "xmlns:r=\"urn:schemas-rinconnetworks-com:metadata-1-0/\" " +
            "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\">$body</DIDL-Lite>"

    private fun item(
        title: String,
        album: String,
        file: String,
        artist: String = "Artist",
        albumArtist: String = "Artist",
        upnpClass: String = "object.item.audioItem.musicTrack",
    ) = "<item id=\"x\" parentID=\"y\" restricted=\"true\">" +
        "<res protocolInfo=\"x-file-cifs:*:audio/mp4:*\">x-file-cifs://nas/music/$file</res>" +
        "<dc:title>$title</dc:title><upnp:class>$upnpClass</upnp:class>" +
        "<dc:creator>$artist</dc:creator><upnp:album>$album</upnp:album>" +
        "<r:albumArtist>$albumArtist</r:albumArtist></item>"

    private fun envelope(action: String, body: String) =
        "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body>" +
            "<u:${action}Response xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">$body</u:${action}Response>" +
            "</s:Body></s:Envelope>"

    @Test
    fun readsDurations() {
        assertEquals(207, SonosApi.parseDuration("0:03:27"))
        assertEquals(3723, SonosApi.parseDuration("1:02:03"))
        assertEquals(0, SonosApi.parseDuration("NOT_IMPLEMENTED"))
        assertEquals(0, SonosApi.parseDuration(null))
    }

    @Test
    fun splitsRadioNowPlayingText() {
        assertEquals(
            SonosApi.StreamText("Title", "Artist", null),
            SonosApi.parseStreamContent("Artist - Title"),
        )
        assertEquals(
            SonosApi.StreamText("Title", "Artist", "Morning show"),
            SonosApi.parseStreamContent("Morning show, nu spelas Artist - Title"),
        )
        assertEquals(SonosApi.StreamText("News", null, null), SonosApi.parseStreamContent("News"))
    }

    @Test
    fun splitsSiriusXmTaggedText() {
        assertEquals(
            SonosApi.StreamText("I Know What I Like (In Your Wardrobe)", "Genesis", "Selling England by the Pound"),
            SonosApi.parseStreamContent(
                "TYPE=SNG|TITLE I Know What I Like (In Your Wardrobe)|ARTIST Genesis|ALBUM Selling England by the Pound",
            ),
        )
        assertEquals(
            SonosApi.StreamText("Song - Live", "AC/DC", null),
            SonosApi.parseStreamContent("BR P|TYPE=SNG|TITLE Song - Live|ARTIST AC/DC|ALBUM "),
        )
        assertEquals(SonosApi.StreamText(null, null, null), SonosApi.parseStreamContent("TYPE=SPOT|TITLE |ARTIST "))
    }

    @Test
    fun keepsSongArtForSiriusXm() {
        val meta = didl(
            "<item id=\"-1\" parentID=\"-1\"><dc:title>x</dc:title>" +
                "<upnp:albumArtURI>https://art.example/cover.jpg</upnp:albumArtURI>" +
                "<r:streamContent>TYPE=SNG|TITLE Song|ARTIST Singer|ALBUM Record</r:streamContent></item>",
        )
        val resp = envelope(
            "GetPositionInfo",
            "<Track>1</Track><TrackDuration>0:00:00</TrackDuration><TrackMetaData>${esc(meta)}</TrackMetaData>" +
                "<TrackURI>x-sonosapi-hls:channel-linear:x?sid=37</TrackURI><RelTime>0:00:10</RelTime>",
        )
        val track = SonosApi.parsePositionInfo("10.0.0.2", resp)
        assertTrue(track.isStream)
        assertEquals("Song", track.title)
        assertEquals("Singer", track.artist)
        assertEquals("Record", track.album)
        assertEquals("https://art.example/cover.jpg", track.artUrl)
    }

    @Test
    fun fallsBackToTheStationLogo() {
        val radio = SonosApi.parsePositionInfo("10.0.0.2", envelope("GetPositionInfo", "<TrackURI>x-sonosapi-stream:s1</TrackURI>"))
        assertEquals(listOf("logo"), radio.withStationArt("logo").artChoices)
        assertEquals(emptyList<String>(), radio.withStationArt(null).artChoices)
        val song = radio.copy(artUrl = "cover")
        assertEquals("cover", song.withStationArt("logo").artUrl)
        assertEquals(listOf("cover", "logo"), song.withStationArt("logo").artChoices)
    }

    @Test
    fun namesTheStationOnce() {
        val between = SonosApi.parsePositionInfo("10.0.0.2", envelope("GetPositionInfo", "<TrackURI>x-sonosapi-stream:s1</TrackURI>"))
        val station = between.withStation("Station", null)
        assertEquals("Station", station.title)
        assertNull(station.album)
        val song = between.copy(title = "Song", artist = "Singer", album = "Programme").withStation("Station", null)
        assertEquals("Song", song.title)
        assertEquals("Station · Programme", song.album)
    }

    @Test
    fun namesTheArtistUnderTheTitle() {
        val stream = SonosApi.parsePositionInfo("10.0.0.2", envelope("GetPositionInfo", "<TrackURI>x-sonosapi-stream:s1</TrackURI>"))
        assertEquals("", stream.byLine)
        assertEquals("Programme", stream.copy(album = "Programme").byLine)
        assertEquals("Singer · Record", stream.copy(artist = "Singer", album = "Record").byLine)
        assertEquals("Singer", stream.copy(artist = "Singer", album = "Record", isStream = false).byLine)
    }

    @Test
    fun ignoresSiriusXmArtBetweenSongs() {
        val meta = didl(
            "<item id=\"-1\" parentID=\"-1\"><upnp:albumArtURI>https://art.example/ad.jpg</upnp:albumArtURI>" +
                "<r:streamContent>TYPE=SPOT|TITLE Advert|ARTIST </r:streamContent></item>",
        )
        val track = SonosApi.parsePositionInfo(
            "10.0.0.2",
            envelope(
                "GetPositionInfo",
                "<TrackMetaData>${esc(meta)}</TrackMetaData><TrackURI>x-sonosapi-hls:channel-linear:x</TrackURI>",
            ),
        )
        assertNull(track.title)
        assertNull(track.artUrl)
    }

    @Test
    fun numbersQueueTracksCountingEverythingQueued() {
        val result = didl(
            item("One", "Album", "A/01.m4a") +
                item("Not a track", "Album", "A/x", upnpClass = "object.container") +
                item("Three", "Album", "A/03.m4a"),
        )
        val tracks = SonosApi.parseTracks(result, firstNumber = 11)
        assertEquals(listOf("One", "Three"), tracks.map { it.title })
        assertEquals(listOf(11, 13), tracks.map { it.queueNumber })
        assertEquals("x-file-cifs://nas/music/A/01.m4a", tracks[0].uri)
        assertEquals("Artist", tracks[0].albumArtist)
    }

    @Test
    fun libraryTracksHaveNoQueueNumber() {
        val tracks = SonosApi.parseTracks(didl(item("One", "Album", "A/01.m4a")), firstNumber = 0)
        assertEquals(0, tracks.single().queueNumber)
    }

    private fun queued(number: Int, album: String, albumArtist: String = "Artist") =
        AlbumTrack("T$number", "Artist", album, "file$number", number, albumArtist)

    @Test
    fun findsThePlayingAlbumInAMixedQueue() {
        val queue = listOf(
            queued(1, "First"), queued(2, "First"),
            queued(3, "Second"), queued(4, "Second"), queued(5, "Second"),
            queued(6, "Third"),
        )
        assertEquals(listOf(3, 4, 5), SonosApi.albumRunAround(queue, 4).map { it.queueNumber })
        assertEquals(listOf(1, 2), SonosApi.albumRunAround(queue, 1).map { it.queueNumber })
        assertEquals(listOf(6), SonosApi.albumRunAround(queue, 6).map { it.queueNumber })
        assertTrue(SonosApi.albumRunAround(queue, 9).isEmpty())
    }

    @Test
    fun tellsSameNamedAlbumsApartByAlbumArtist() {
        val queue = listOf(queued(1, "Greatest Hits", "One"), queued(2, "Greatest Hits", "Two"))
        assertEquals(listOf(2), SonosApi.albumRunAround(queue, 2).map { it.queueNumber })
    }

    @Test
    fun readsLibraryAlbumsWithArt() {
        val result = didl(
            "<container id=\"A:ALBUM/One\" parentID=\"A:ALBUM\" restricted=\"true\">" +
                "<dc:title>One</dc:title><dc:creator>Band</dc:creator>" +
                "<upnp:albumArtURI>/getaa?u=x</upnp:albumArtURI><res>x-rincon-playlist:RINCON_1#A:ALBUM/One</res>" +
                "</container>" +
                "<container id=\"A:ALBUM/Hits\" parentID=\"A:ALBUM\" restricted=\"true\">" +
                "<dc:title>Hits</dc:title><dc:creator>(Compilations)</dc:creator>" +
                "<upnp:albumArtURI>/getaa?u=y</upnp:albumArtURI><res>x-rincon-playlist:RINCON_1#A:ALBUM/Hits</res>" +
                "</container>" +
                "<container id=\"A:ALBUM/NoArt\" parentID=\"A:ALBUM\" restricted=\"true\">" +
                "<dc:title>NoArt</dc:title><res>x-rincon-playlist:RINCON_1#A:ALBUM/NoArt</res></container>",
        )
        val albums = SonosApi.parseAlbums(result)
        assertEquals(listOf("One", "Hits"), albums.map { it.title })
        assertEquals("Band", albums[0].artist)
        // A compilation has no single artist.
        assertNull(albums[1].artist)
    }

    @Test
    fun readsZoneGroups() {
        val xml = "<ZoneGroupState><ZoneGroups>" +
            "<ZoneGroup Coordinator=\"RINCON_A\" ID=\"g1\">" +
            "<ZoneGroupMember UUID=\"RINCON_A\" Location=\"http://10.0.0.2:1400/xml/device_description.xml\" " +
            "ZoneName=\"Kitchen\"/>" +
            "<ZoneGroupMember UUID=\"RINCON_B\" Location=\"http://10.0.0.3:1400/xml/device_description.xml\" " +
            "ZoneName=\"Kitchen\" Invisible=\"1\"/>" +
            "</ZoneGroup></ZoneGroups></ZoneGroupState>"
        val group = SonosApi.parseZoneGroups(xml).single()
        assertEquals("10.0.0.2", group.coordinator?.ip)
        assertEquals("Kitchen", group.coordinator?.name)
        assertTrue(group.members[1].invisible)
    }

    @Test
    fun readsAQueueTrack() {
        val meta = didl(
            "<item id=\"-1\" parentID=\"-1\"><dc:title>Song</dc:title><dc:creator>Singer</dc:creator>" +
                "<upnp:album>Record</upnp:album><r:albumArtist>Band</r:albumArtist>" +
                "<upnp:albumArtURI>/getaa?u=x</upnp:albumArtURI></item>",
        )
        val resp = envelope(
            "GetPositionInfo",
            "<Track>3</Track><TrackDuration>0:04:00</TrackDuration><TrackMetaData>${esc(meta)}</TrackMetaData>" +
                "<TrackURI>x-file-cifs://nas/music/Band/Record/03.m4a</TrackURI><RelTime>0:01:30</RelTime>",
        )
        val track = SonosApi.parsePositionInfo("10.0.0.2", resp)
        assertEquals("Song", track.title)
        assertEquals("Singer", track.artist)
        assertEquals("Record", track.album)
        assertEquals("Band", track.albumArtist)
        assertEquals(3, track.queueNumber)
        assertEquals(90, track.positionSec)
        assertEquals(240, track.durationSec)
        assertEquals("http://10.0.0.2:1400/getaa?u=x", track.artUrl)
        assertFalse(track.isStream)
    }

    @Test
    fun readsARadioStream() {
        val meta = didl(
            "<item id=\"-1\" parentID=\"-1\"><dc:title>x-sonosapi-stream:s1?sid=254</dc:title>" +
                "<r:streamContent>Drive time, nu spelas Singer - Song</r:streamContent></item>",
        )
        val resp = envelope(
            "GetPositionInfo",
            "<Track>1</Track><TrackDuration>0:00:00</TrackDuration><TrackMetaData>${esc(meta)}</TrackMetaData>" +
                "<TrackURI>x-sonosapi-stream:s1?sid=254</TrackURI><RelTime>0:12:00</RelTime>",
        )
        val track = SonosApi.parsePositionInfo("10.0.0.2", resp)
        assertTrue(track.isStream)
        assertEquals("Song", track.title)
        assertEquals("Singer", track.artist)
        assertEquals("Drive time", track.album)
        assertNull(track.artUrl)
        assertNull(track.albumArtist)
    }

    @Test
    fun namesTvAndLineIn() {
        fun track(uri: String) = SonosApi.parsePositionInfo(
            "10.0.0.2",
            envelope("GetPositionInfo", "<Track>1</Track><TrackMetaData></TrackMetaData><TrackURI>$uri</TrackURI>"),
        )
        assertEquals("TV", track("x-sonos-htastream:RINCON_A:spdif").title)
        assertEquals("Line-in", track("x-rincon-stream:RINCON_A").title)
    }

    @Test
    fun findsAlbumFoldersFromFiles() {
        assertEquals("S://nas/music/Band/Record", SonosApi.folderOf("x-file-cifs://nas/music/Band/Record/01.m4a"))
        assertNull(SonosApi.folderOf("x-sonos-spotify:track"))
        assertEquals(
            "x-file-cifs://nas/music/Band/Record/01.m4a",
            SonosApi.coverFile("/getaa?u=x-file-cifs%3a%2f%2fnas%2fmusic%2fBand%2fRecord%2f01.m4a&v=81"),
        )
    }

    @Test
    fun asksForLargerRadioLogos() {
        assertEquals(
            "http://cdn-radiotime-logos.tunein.com/s1234g.png",
            SonosApi.largerLogo("http://cdn-radiotime-logos.tunein.com/s1234q.png"),
        )
    }

    @Test
    fun readsTheHouseholdId() {
        assertEquals(
            "Sonos_abc",
            SonosApi.parseHouseholdId(envelope("GetHouseholdID", "<CurrentHouseholdID>Sonos_abc</CurrentHouseholdID>")),
        )
    }

    @Test(expected = java.io.IOException::class)
    fun aSpeakerNotSetUpHasNoHousehold() {
        SonosApi.parseHouseholdId(envelope("GetHouseholdID", "<CurrentHouseholdID></CurrentHouseholdID>"))
    }
}
