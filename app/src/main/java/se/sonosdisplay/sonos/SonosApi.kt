package se.sonosdisplay.sonos

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.IOException
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/**
 * A speaker in a zone group.
 *
 * @property uuid the speaker's id, e.g. "RINCON_…".
 * @property name the room name.
 * @property ip the speaker's IP address.
 * @property invisible true for the hidden half of a stereo pair or a surround speaker.
 * @property bridge true for a Sonos Bridge or Boost, which plays nothing.
 */
data class Member(
    val uuid: String,
    val name: String,
    val ip: String,
    val invisible: Boolean,
    val bridge: Boolean = false,
)

/** Speakers that play together, controlled through their coordinator. */
data class ZoneGroup(val coordinatorUuid: String, val members: List<Member>) {
    /** The member that leads the group, or null if it is not listed. */
    val coordinator: Member? get() = members.firstOrNull { it.uuid == coordinatorUuid }
}

/** What an album in the grid is: an album, a playlist or a radio station, each in a section of its own. */
enum class AlbumKind { ALBUM, PLAYLIST, RADIO }

/**
 * An album in the Sonos music library, or an entry of the frame's own
 * album collection (see [inCollection]).
 *
 * @property id the library object id, e.g. "A:ALBUM/Blue%20Lines"; for a
 *   collection entry its key in the collection.
 * @property artist the album artist, or null when unknown.
 * @property artPath cover art path on the speaker; for a collection entry
 *   a key for its cover, which is [coverFile].
 * @property uri the URI that queues the album's tracks, or plays the station.
 * @property kind album, playlist or station.
 * @property meta for a collection entry, the speaker's description that
 *   plays [uri]; null for library albums.
 * @property coverFile for a collection entry, its cover saved on the frame.
 * @property sourceId for a collection entry, its favorite in My Sonos,
 *   e.g. "FV:2/16".
 * @property coverPending for a collection entry, true while its cover is a
 *   card with the title, as its art could not be read yet.
 */
data class LibraryAlbum(
    val id: String,
    val title: String,
    val artist: String?,
    val artPath: String,
    val uri: String,
    val kind: AlbumKind = AlbumKind.ALBUM,
    val meta: String? = null,
    val coverFile: String? = null,
    val sourceId: String? = null,
    val coverPending: Boolean = false,
) {
    /** True for an entry of the frame's collection, not of the music library. */
    val inCollection: Boolean get() = meta != null
}

/**
 * A Sonos favorite that can be in the frame's album collection.
 *
 * @property id the speaker's object id, e.g. "FV:2/6".
 * @property subtitle the artist, or for stations the service.
 * @property meta the description that plays or queues [uri].
 * @property artUrls its cover art, as the speaker gives it.
 */
data class SonosChoice(
    val id: String,
    val title: String,
    val subtitle: String?,
    val kind: AlbumKind,
    val uri: String,
    val meta: String,
    val artUrls: List<String>,
)

/**
 * The current source, e.g. a radio station, with its name and logo.
 *
 * @property uri the source URI; "x-rincon-queue:…" while the queue plays.
 */
data class MediaInfo(val title: String?, val artUrl: String?, val uri: String? = null)

/**
 * A track of a library album or of the queue.
 *
 * @property uri the track's file URI, as the queue holds it.
 * @property queueNumber its position in the queue, from 1; 0 when not from the queue.
 * @property albumArtist the album's artist, which tells same-named albums apart.
 */
data class AlbumTrack(
    val title: String,
    val artist: String?,
    val album: String?,
    val uri: String,
    val queueNumber: Int = 0,
    val albumArtist: String? = null,
)

/** A speaker's AVTransport state. */
enum class TransportState { PLAYING, PAUSED, STOPPED, TRANSITIONING, UNKNOWN }

/**
 * The track a speaker is playing.
 *
 * @property artUrl absolute cover art URL, or null when there is none.
 * @property positionSec playback position in seconds.
 * @property durationSec track length in seconds, 0 for streams.
 * @property isStream true for radio and other streams.
 * @property trackUri the speaker's URI for the track.
 * @property queueNumber the track's position in the queue, from 1; 0 when unknown.
 * @property albumArtist the album's artist, when the track names one.
 * @property fromQueue true while the track plays from the queue, so another
 *   queue track can be chosen.
 * @property stationArtUrl the station's logo, for a stream; shown when the
 *   image at [artUrl] cannot be loaded.
 */
data class Track(
    val title: String?,
    val artist: String?,
    val album: String?,
    val artUrl: String?,
    val positionSec: Int,
    val durationSec: Int,
    val isStream: Boolean,
    val trackUri: String,
    val queueNumber: Int = 0,
    val fromQueue: Boolean = false,
    val albumArtist: String? = null,
    val stationArtUrl: String? = null,
) {
    /** The images to show for the track, best first. */
    val artChoices: List<String> get() = listOfNotNull(artUrl, stationArtUrl).distinct()

    /** What the prompt shows under the title: the artist; for a stream also the album or programme. */
    val byLine: String get() = if (isStream) listOfNotNull(artist, album).joinToString(" · ") else artist.orEmpty()

    /**
     * This stream with its station's [name] and [logo]: the name becomes the
     * title when there is none, else it is shown before the programme as the album.
     */
    fun withStation(name: String?, logo: String?): Track {
        val shownTitle = title ?: name
        return copy(
            title = shownTitle,
            album = listOfNotNull(name?.takeIf { it != shownTitle }, album).joinToString(" · ").ifEmpty { null },
        ).withStationArt(logo)
    }

    /** This stream with [logo], its station's, as the art unless the song has its own cover. */
    fun withStationArt(logo: String?): Track = copy(artUrl = artUrl ?: logo, stationArtUrl = logo)
}

/** The music library's [albums] as a speaker listed them; [whole] when it listed all it counts, and has any. */
class LibraryAnswer(val albums: List<LibraryAlbum>, val whole: Boolean)

/**
 * Local UPnP/SOAP control of Sonos speakers on port 1400. All calls block and
 * throw [IOException] when the speaker cannot be reached or answers with an error.
 */
object SonosApi {
    /** The speakers' HTTP port. */
    const val PORT = 1400
    private const val AV_TRANSPORT = "/MediaRenderer/AVTransport/Control"
    private const val INSTANCE = "<InstanceID>0</InstanceID>"
    private const val RENDERING = "/MediaRenderer/RenderingControl/Control"
    private const val GROUP_RENDERING = "/MediaRenderer/GroupRenderingControl/Control"

    /** All zone groups of the household, as reported by the speaker at [ip]. */
    fun zoneGroups(ip: String): List<ZoneGroup> {
        val resp = soap(ip, "/ZoneGroupTopology/Control", "ZoneGroupTopology", "GetZoneGroupState", "")
        val state = XmlText.fields(resp, setOf("ZoneGroupState"))["ZoneGroupState"]
            ?: throw IOException("GetZoneGroupState: no ZoneGroupState")
        return parseZoneGroups(state)
    }

    /** Whether the speaker at [ip] is playing, paused or stopped. */
    fun transportState(ip: String): TransportState {
        val resp = soap(ip, AV_TRANSPORT, "AVTransport", "GetTransportInfo", INSTANCE)
        return when (XmlText.fields(resp, setOf("CurrentTransportState"))["CurrentTransportState"]) {
            "PLAYING" -> TransportState.PLAYING
            "PAUSED_PLAYBACK" -> TransportState.PAUSED
            "STOPPED" -> TransportState.STOPPED
            "TRANSITIONING" -> TransportState.TRANSITIONING
            else -> TransportState.UNKNOWN
        }
    }

    /**
     * The track playing on the speaker at [ip]. For streams, title and artist
     * come from the station's "now playing" text, and the art URL is null
     * unless the station sends the song's own cover, as SiriusXM does.
     */
    fun positionInfo(ip: String): Track =
        parsePositionInfo(ip, soap(ip, AV_TRANSPORT, "AVTransport", "GetPositionInfo", INSTANCE))

    /** The track in a GetPositionInfo answer from the speaker at [ip]; see [positionInfo]. */
    internal fun parsePositionInfo(ip: String, resp: String): Track {
        val f = XmlText.fields(resp, setOf("TrackMetaData", "RelTime", "TrackDuration", "TrackURI", "Track"))
        val meta = f["TrackMetaData"]?.takeIf { it.startsWith("<") }
            ?.let { XmlText.fields(it, setOf("title", "creator", "album", "albumArtist", "albumArtURI", "streamContent")) }
            ?: emptyMap()
        val trackUri = f["TrackURI"].orEmpty()

        val stream = meta["streamContent"].clean()?.takeUnless { it.startsWith("ZPSTR_") }
        val isStream = stream != null || STREAM_PREFIXES.any { trackUri.startsWith(it) }
        var songArt: String? = null
        var title = meta["title"].clean()?.takeUnless { it.startsWith("x-") }
        var artist = meta["creator"].clean()
        var album = meta["album"].clean()
        if (isStream) {
            title = null
            artist = null
            if (stream != null) {
                val parsed = parseStreamContent(stream)
                title = parsed.title
                artist = parsed.artist
                album = parsed.programme
                // Tagged now-playing text (SiriusXM) comes with the song's own cover in albumArtURI.
                if (parsed.title != null && taggedFields(stream) != null) {
                    songArt = absoluteUrl(ip, meta["albumArtURI"].clean())
                }
            }
        }
        when {
            trackUri.startsWith("x-sonos-htastream:") -> title = title ?: "TV"
            trackUri.startsWith("x-rincon-stream:") -> title = title ?: "Line-in"
        }

        return Track(
            title = title,
            artist = artist,
            album = album,
            artUrl = if (isStream) songArt else absoluteUrl(ip, meta["albumArtURI"].clean()),
            positionSec = parseDuration(f["RelTime"]),
            durationSec = parseDuration(f["TrackDuration"]),
            isStream = isStream,
            trackUri = trackUri,
            queueNumber = f["Track"]?.toIntOrNull() ?: 0,
            albumArtist = if (isStream) null else meta["albumArtist"].clean(),
        )
    }

    /**
     * What Play would resume on the group coordinator at [ip]: the current
     * queue track, or the stream with its station name, and its logo unless
     * the song has its own cover. Null when there is nothing to play.
     */
    fun resumable(ip: String): Track? {
        val track = positionInfo(ip)
        if (track.trackUri.isEmpty()) return null
        val resumed = if (track.isStream) {
            val station = mediaInfo(ip)
            track.copy(title = track.title ?: station.title).withStationArt(station.artUrl)
        } else {
            track
        }
        return resumed.takeUnless { it.title.isNullOrBlank() }
    }

    /** Starts or resumes playback on the group coordinator at [ip]. */
    fun play(ip: String) {
        soap(ip, AV_TRANSPORT, "AVTransport", "Play", "$INSTANCE<Speed>1</Speed>")
    }

    /** Pauses playback on the group coordinator at [ip]. */
    fun pause(ip: String) {
        soap(ip, AV_TRANSPORT, "AVTransport", "Pause", INSTANCE)
    }

    /** Stops playback on the group coordinator at [ip]. */
    fun stop(ip: String) {
        soap(ip, AV_TRANSPORT, "AVTransport", "Stop", INSTANCE)
    }

    /** Skips to the next track on the group coordinator at [ip]. */
    fun next(ip: String) {
        soap(ip, AV_TRANSPORT, "AVTransport", "Next", INSTANCE)
    }

    /** Goes back to the previous track on the group coordinator at [ip]. */
    fun previous(ip: String) {
        soap(ip, AV_TRANSPORT, "AVTransport", "Previous", INSTANCE)
    }

    /** Plays the queue on the group coordinator at [ip] in order, without shuffle or repeat. */
    fun playInOrder(ip: String) {
        soap(ip, AV_TRANSPORT, "AVTransport", "SetPlayMode", "$INSTANCE<NewPlayMode>NORMAL</NewPlayMode>")
    }

    /** Jumps to track [number], counted from 1, of the queue on the group coordinator at [ip]. */
    fun seekTrack(ip: String, number: Int) {
        soap(ip, AV_TRANSPORT, "AVTransport", "Seek", "$INSTANCE<Unit>TRACK_NR</Unit><Target>$number</Target>")
    }

    /** Changes the volume of the group led by the coordinator at [ip] by [delta]; returns the new volume. */
    fun changeGroupVolume(ip: String, delta: Int): Int {
        val resp = soap(
            ip, GROUP_RENDERING, "GroupRenderingControl",
            "SetRelativeGroupVolume", "$INSTANCE<Adjustment>$delta</Adjustment>",
        )
        return XmlText.fields(resp, setOf("NewVolume"))["NewVolume"]?.toIntOrNull()
            ?: throw IOException("SetRelativeGroupVolume: no NewVolume")
    }

    /** The volume of the group led by the coordinator at [ip], 0–100. */
    fun groupVolume(ip: String): Int {
        val resp = soap(ip, GROUP_RENDERING, "GroupRenderingControl", "GetGroupVolume", INSTANCE)
        return XmlText.fields(resp, setOf("CurrentVolume"))["CurrentVolume"]?.toIntOrNull()
            ?: throw IOException("GetGroupVolume: no CurrentVolume")
    }

    /**
     * Notes how loud each room of the group led by the coordinator at [ip] is
     * against the others, which [setGroupVolume] keeps. Call it before a
     * series of [setGroupVolume], and again after a room's own volume changed.
     */
    fun snapshotGroupVolume(ip: String) {
        soap(ip, GROUP_RENDERING, "GroupRenderingControl", "SnapshotGroupVolume", INSTANCE)
    }

    /** Sets the group volume on the coordinator at [ip], scaling each room as of the last snapshot. */
    fun setGroupVolume(ip: String, volume: Int) {
        soap(
            ip, GROUP_RENDERING, "GroupRenderingControl", "SetGroupVolume",
            "$INSTANCE<DesiredVolume>${volume.coerceIn(0, 100)}</DesiredVolume>",
        )
    }

    /** The volume of the one room whose speaker is at [ip], 0–100; a stereo pair answers on its main speaker. */
    fun volume(ip: String): Int {
        val resp = soap(ip, RENDERING, "RenderingControl", "GetVolume", "$INSTANCE<Channel>Master</Channel>")
        return XmlText.fields(resp, setOf("CurrentVolume"))["CurrentVolume"]?.toIntOrNull()
            ?: throw IOException("GetVolume: no CurrentVolume")
    }

    /** Sets the volume of the one room whose speaker is at [ip]; on a stereo pair's main speaker, of both. */
    fun setVolume(ip: String, volume: Int) {
        soap(
            ip, RENDERING, "RenderingControl", "SetVolume",
            "$INSTANCE<Channel>Master</Channel><DesiredVolume>${volume.coerceIn(0, 100)}</DesiredVolume>",
        )
    }

    /**
     * Makes the room whose speaker is at [ip] join the group led by
     * [coordinatorUuid]. What the room played stops.
     */
    fun joinGroup(ip: String, coordinatorUuid: String) {
        soap(
            ip, AV_TRANSPORT, "AVTransport", "SetAVTransportURI",
            "$INSTANCE<CurrentURI>x-rincon:${escape(coordinatorUuid)}</CurrentURI><CurrentURIMetaData></CurrentURIMetaData>",
        )
    }

    /**
     * Takes the room whose speaker is at [ip] out of its group. When it led the
     * group, the others keep playing under a new leader.
     */
    fun leaveGroup(ip: String) {
        soap(ip, AV_TRANSPORT, "AVTransport", "BecomeCoordinatorOfStandaloneGroup", INSTANCE)
    }

    /** The source playing on the speaker at [ip]: for radio, the station name and logo. */
    fun mediaInfo(ip: String): MediaInfo {
        val resp = soap(ip, AV_TRANSPORT, "AVTransport", "GetMediaInfo", INSTANCE)
        val info = XmlText.fields(resp, setOf("CurrentURI", "CurrentURIMetaData"))
        val uri = info["CurrentURI"].clean()
        val meta = info["CurrentURIMetaData"]?.takeIf { it.startsWith("<") } ?: return MediaInfo(null, null, uri)
        val f = XmlText.fields(meta, setOf("title", "albumArtURI"))
        return MediaInfo(f["title"].clean(), largerLogo(absoluteUrl(ip, f["albumArtURI"].clean())), uri)
    }

    /** Turns a TuneIn logo URL into the one for the 600 px version of the logo. */
    internal fun largerLogo(url: String?): String? =
        url?.replace(TUNEIN_LOGO, "$1g.$2")

    /** A TuneIn logo URL in size t, q or d; the 600 px size is g. */
    private val TUNEIN_LOGO = Regex("""(radiotime-logos\.tunein\.com/[a-z]\d+)[tqd]\.(png|jpg)$""")

    /** The parts of a radio station's "now playing" text. */
    internal data class StreamText(val title: String?, val artist: String?, val programme: String?)

    /**
     * Splits a radio station's "now playing" text, either "Artist - Title" or
     * "Programme, nu spelas Artist - Title", or in SiriusXM's tagged form (see
     * [taggedFields]), where the album takes the programme's place and all
     * parts are null when no song plays. Other text is returned as the title.
     */
    internal fun parseStreamContent(text: String): StreamText {
        taggedFields(text)?.let { f ->
            val title = f["TITLE"]
            // Not a song (station ID, show info): show the station instead.
            return if (f["TYPE"]?.equals("SNG", ignoreCase = true) == false || title == null) {
                StreamText(null, null, null)
            } else {
                StreamText(title, f["ARTIST"], f["ALBUM"])
            }
        }
        var programme: String? = null
        var song = text
        val marker = NOW_PLAYING.find(text)
        if (marker != null) {
            programme = text.substring(0, marker.range.first).trim().trimEnd(',', ';', ':', '-', '.').trim()
                .takeIf { it.isNotEmpty() }
            song = text.substring(marker.range.last + 1).trim().trimEnd('!', '.').trim()
        }
        val parts = song.split(" - ", limit = 2)
        return if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
            StreamText(parts[1].trim(), parts[0].trim(), programme)
        } else if (marker != null) {
            StreamText(song, null, programme)
        } else {
            StreamText(text, null, null)
        }
    }

    /**
     * The fields of tagged now-playing text, as SiriusXM sends it:
     * "TYPE=SNG|TITLE Song|ARTIST Artist|ALBUM Album", sometimes with a prefix
     * such as "BR P|" before TYPE. Keys are upper-cased; blank values are left out.
     * Null when [text] is not in this form.
     */
    internal fun taggedFields(text: String): Map<String, String>? {
        val start = text.indexOf("TYPE=")
        if (start < 0 || '|' !in text) return null
        return text.substring(start).split('|').mapNotNull { part ->
            val p = part.trim()
            val cut = p.indexOfFirst { it == '=' || it == ' ' }
            if (cut <= 0) return@mapNotNull null
            val value = p.substring(cut + 1).trim()
            if (value.isEmpty()) null else p.substring(0, cut).uppercase() to value
        }.toMap()
    }

    /** The marker between programme and song in "now playing" text. */
    private val NOW_PLAYING = Regex("""\b(nu spelas|now playing|nu:|now:)""", RegexOption.IGNORE_CASE)

    /**
     * Every music library album that has cover art and can be queued, once:
     * the index can list an album several times under the same id. A speaker
     * that is starting or indexing may answer with only some, or none.
     */
    fun libraryAlbums(ip: String): LibraryAnswer {
        val result = ArrayList<LibraryAlbum>()
        var start = 0
        while (true) {
            val args = "<ObjectID>A:ALBUM</ObjectID><BrowseFlag>BrowseDirectChildren</BrowseFlag>" +
                "<Filter>dc:title,dc:creator,upnp:albumArtURI,res</Filter><StartingIndex>$start</StartingIndex>" +
                "<RequestedCount>200</RequestedCount><SortCriteria></SortCriteria>"
            val resp = soap(ip, "/MediaServer/ContentDirectory/Control", "ContentDirectory", "Browse", args)
            val f = XmlText.fields(resp, setOf("Result", "NumberReturned", "TotalMatches"))
            f["Result"]?.let { result += parseAlbums(it) }
            val returned = f["NumberReturned"]?.toIntOrNull() ?: 0
            val total = f["TotalMatches"]?.toIntOrNull() ?: 0
            start += returned
            if (returned == 0 || start >= total) return LibraryAnswer(result.distinctBy { it.id }, whole = total > 0 && start >= total)
        }
    }

    /**
     * The Sonos favorites on the speaker at [ip] that the frame's
     * collection can hold: albums, playlists and stations. Other
     * favorites, such as single tracks and shortcuts, are left out.
     */
    fun collectionChoices(ip: String): List<SonosChoice> = browseAll(ip, "FV:2").flatMap { parseFavorites(it) }

    /**
     * Adds a favorite to My Sonos, through the speaker at [ip]: it is the
     * household's, so it shows in the Sonos app and on every speaker.
     * [description] is shown under the title, e.g. the artist. Returns its
     * object id, e.g. "FV:2/16".
     */
    fun addFavorite(ip: String, title: String, description: String?, artUrl: String?, uri: String, meta: String): String {
        val protocol = uri.substringBefore(':') + ":*:*:*"
        val didl = "<DIDL-Lite ${ShareLink.DIDL_NAMESPACES}>" +
            "<item id=\"\" parentID=\"FV:2\" restricted=\"false\">" +
            "<dc:title>${escape(title)}</dc:title>" +
            "<upnp:class>object.itemobject.item.sonos-favorite</upnp:class>" +
            "<res protocolInfo=\"${escape(protocol)}\">${escape(uri)}</res>" +
            (artUrl?.let { "<upnp:albumArtURI>${escape(it)}</upnp:albumArtURI>" } ?: "") +
            "<r:type>instantPlay</r:type>" +
            (description?.let { "<r:description>${escape(it)}</r:description>" } ?: "") +
            "<r:resMD>${escape(meta)}</r:resMD></item></DIDL-Lite>"
        val resp = soap(
            ip, CONTENT_DIRECTORY, "ContentDirectory", "CreateObject",
            "<ContainerID>FV:2</ContainerID><Elements>${escape(didl)}</Elements>",
        )
        return XmlText.fields(resp, setOf("ObjectID"))["ObjectID"].clean() ?: throw IOException("No favorite made")
    }

    /** Removes favorite [id], e.g. "FV:2/16", from My Sonos. */
    fun removeFavorite(ip: String, id: String) {
        require(id.startsWith("FV:2/")) { "not a favorite: $id" }
        soap(ip, CONTENT_DIRECTORY, "ContentDirectory", "DestroyObject", "<ObjectID>${escape(id)}</ObjectID>")
    }

    /**
     * The number of the Spotify account on the speakers, from the Spotify
     * favorites and the queues of the speakers at [ips]: [known] while any
     * of them still names it, as there may be several, else the first
     * found; null when none of them holds Spotify music that names one.
     */
    fun spotifyAccount(ips: List<String>, known: Int?): Int? {
        var first: Int? = null
        for (ip in ips) {
            for (container in listOf("FV:2", QUEUE)) {
                val found = try {
                    browseAll(ip, container).flatMap { ShareLink.accountsIn(it) }
                } catch (e: IOException) {
                    emptyList()
                }
                if (known != null && known in found) return known
                first = first ?: found.firstOrNull()
                if (known == null && first != null) return first
            }
        }
        return first
    }

    /** Every page of Browse results of container [id], as DIDL documents. */
    private fun browseAll(ip: String, id: String): List<String> {
        val pages = ArrayList<String>()
        var start = 0
        while (true) {
            val args = "<ObjectID>${escape(id)}</ObjectID><BrowseFlag>BrowseDirectChildren</BrowseFlag>" +
                "<Filter>*</Filter><StartingIndex>$start</StartingIndex>" +
                "<RequestedCount>$BROWSE_PAGE</RequestedCount><SortCriteria></SortCriteria>"
            val resp = soap(ip, CONTENT_DIRECTORY, "ContentDirectory", "Browse", args)
            val f = XmlText.fields(resp, setOf("Result", "NumberReturned", "TotalMatches"))
            f["Result"]?.let { pages += it }
            val returned = f["NumberReturned"]?.toIntOrNull() ?: 0
            val total = f["TotalMatches"]?.toIntOrNull() ?: 0
            start += returned
            if (returned == 0 || start >= total) return pages
        }
    }

    /**
     * The albums, playlists and stations among the favorites in a Browse
     * result of "FV:2". What a favorite is comes from the class in its
     * description; stations are also known by their stream URI.
     */
    internal fun parseFavorites(didl: String): List<SonosChoice> {
        val out = ArrayList<SonosChoice>()
        for (item in parseEntries(didl, "item")) {
            val uri = item.text["res"].clean() ?: continue
            val meta = item.text["resMD"].clean() ?: continue
            // A favorite whose description does not read is left out, not the whole list.
            val described = try {
                parseEntries(meta, "item") + parseEntries(meta, "container")
            } catch (e: IOException) {
                continue
            }
            val upnpClass = described.firstOrNull()?.text?.get("class").orEmpty()
            val kind = when {
                upnpClass.startsWith("object.container.album") -> AlbumKind.ALBUM
                upnpClass.startsWith("object.container.playlistContainer") -> AlbumKind.PLAYLIST
                upnpClass == "object.item.audioItem.audioBroadcast" ||
                    STREAM_PREFIXES.any { uri.startsWith(it) } -> AlbumKind.RADIO
                else -> continue
            }
            val title = item.text["title"].clean() ?: continue
            val creator = described.firstOrNull()?.text?.get("creator").clean()
            out += SonosChoice(
                id = item.id,
                title = title,
                subtitle = creator ?: item.text["description"].clean(),
                kind = kind,
                uri = uri,
                meta = meta,
                artUrls = item.arts,
            )
        }
        return out
    }

    /** An item or container in a DIDL document: its id, first text of each element, and all its art. */
    private class Entry(val id: String, val text: Map<String, String>, val arts: List<String>)

    /** The [tag] elements ("item" or "container") in [didl], not looking inside nested ones. */
    private fun parseEntries(didl: String, tag: String): List<Entry> {
        val out = ArrayList<Entry>()
        try {
            val p = XmlText.newParser()
            p.setInput(StringReader(didl))
            var id: String? = null
            var depth = 0
            val text = HashMap<String, String>()
            val arts = ArrayList<String>()
            while (p.next() != XmlPullParser.END_DOCUMENT) {
                val local = p.name?.substringAfter(':')
                when {
                    p.eventType == XmlPullParser.START_TAG && local == tag -> {
                        if (depth++ == 0) {
                            id = p.getAttributeValue(null, "id")
                            text.clear()
                            arts.clear()
                        }
                    }
                    p.eventType == XmlPullParser.END_TAG && local == tag -> {
                        if (--depth == 0) id?.let { out += Entry(it, HashMap(text), ArrayList(arts)) }
                    }
                    p.eventType == XmlPullParser.START_TAG && depth == 1 && local == "albumArtURI" ->
                        p.nextText().clean()?.let { arts += it }
                    p.eventType == XmlPullParser.START_TAG && depth == 1 && local in ENTRY_FIELDS && local !in text ->
                        text[local!!] = p.nextText()
                }
            }
        } catch (e: Exception) {
            throw IOException("Bad favorites list", e)
        }
        return out
    }

    /**
     * Replaces the queue of the group coordinator at [ip], whose id is
     * [coordinatorUuid], with [album] and starts playing it, from the track
     * whose file is [startUri] when given. The album is queued folder by
     * folder (see [albumFolders]), so it plays in full.
     */
    fun playAlbum(ip: String, coordinatorUuid: String, album: LibraryAlbum, startUri: String? = null) {
        val meta = album.meta
        if (meta != null && album.kind == AlbumKind.RADIO) {
            // A station plays by itself, leaving the queue alone.
            soap(
                ip, AV_TRANSPORT, "AVTransport", "SetAVTransportURI",
                "$INSTANCE<CurrentURI>${escape(album.uri)}</CurrentURI><CurrentURIMetaData>${escape(meta)}</CurrentURIMetaData>",
            )
            play(ip)
            return
        }
        val folders = if (meta == null) albumFolders(ip, album) else emptyList()
        soap(ip, AV_TRANSPORT, "AVTransport", "RemoveAllTracksFromQueue", INSTANCE)
        if (meta != null) {
            // A favorite of a library album names the speaker it was saved on; the coordinator queues it.
            enqueue(ip, album.uri.replace(PLAYLIST_SPEAKER, "$1$coordinatorUuid#"), meta)
        } else if (folders.isEmpty()) {
            val uri = album.uri.replace(PLAYLIST_SPEAKER, "$1$coordinatorUuid#")
            enqueue(ip, uri, containerDidl(album.id, "A:ALBUM", album.title, "object.container.album.musicAlbum"))
        } else {
            for (folder in folders) {
                val name = folder.substringAfterLast('/')
                enqueue(
                    ip, "x-rincon-playlist:$coordinatorUuid#$folder",
                    containerDidl(folder, folder.substringBeforeLast('/'), name, "object.container"),
                )
            }
        }
        soap(
            ip, AV_TRANSPORT, "AVTransport", "SetAVTransportURI",
            "$INSTANCE<CurrentURI>x-rincon-queue:$coordinatorUuid#0</CurrentURI><CurrentURIMetaData></CurrentURIMetaData>",
        )
        // An album plays in its own order, whatever was left on from before.
        playInOrder(ip)
        // Found in the queue itself, so the number is right however the folders were queued.
        val number = startUri?.let { uri -> browseTracks(ip, QUEUE).indexOfFirst { it.uri == uri } + 1 } ?: 0
        // Also the first track: with shuffle on, the queue started on a random one.
        seekTrack(ip, maxOf(1, number))
        play(ip)
    }

    /**
     * The tracks [playAlbum] queues for library album [album], in order;
     * empty for collection entries, whose tracks the speaker cannot list.
     */
    fun albumTracks(ip: String, album: LibraryAlbum): List<AlbumTrack> {
        if (album.inCollection) return emptyList()
        val folders = albumFolders(ip, album)
        return if (folders.isEmpty()) browseTracks(ip, album.id) else folders.flatMap { browseTracks(ip, it) }
    }

    /**
     * The run of queue tracks on the group coordinator at [ip] around queue
     * track [number] that share its album: the album being played, also
     * when the queue holds more. Albums longer than [QUEUE_REACH] tracks on
     * either side are cut there.
     */
    fun queueAlbumTracks(ip: String, number: Int): List<AlbumTrack> {
        val first = maxOf(1, number - QUEUE_REACH)
        return albumRunAround(browseTracks(ip, QUEUE, first - 1, number - first + 1 + QUEUE_REACH), number)
    }

    /** The run of tracks in [window] around queue track [number] that share its album and album artist. */
    internal fun albumRunAround(window: List<AlbumTrack>, number: Int): List<AlbumTrack> {
        val at = window.indexOfFirst { it.queueNumber == number }
        if (at < 0) return emptyList()
        fun sameAlbum(i: Int) =
            window[i].album == window[at].album && window[i].albumArtist == window[at].albumArtist
        var start = at
        while (start > 0 && sameAlbum(start - 1)) start--
        var end = at
        while (end < window.size - 1 && sameAlbum(end + 1)) end++
        return window.subList(start, end + 1)
    }

    /**
     * The tracks in the library or queue container [id], from index [start]
     * and at most [limit]. Sub-folders and other non-tracks are left out.
     */
    private fun browseTracks(ip: String, id: String, start: Int = 0, limit: Int = Int.MAX_VALUE): List<AlbumTrack> {
        val tracks = ArrayList<AlbumTrack>()
        var index = start
        while (index - start < limit) {
            val count = minOf(BROWSE_PAGE, limit - (index - start))
            val args = "<ObjectID>${escape(id)}</ObjectID><BrowseFlag>BrowseDirectChildren</BrowseFlag>" +
                "<Filter>dc:title,dc:creator,upnp:album,r:albumArtist,upnp:class,res</Filter><StartingIndex>$index</StartingIndex>" +
                "<RequestedCount>$count</RequestedCount><SortCriteria></SortCriteria>"
            val resp = soap(ip, "/MediaServer/ContentDirectory/Control", "ContentDirectory", "Browse", args)
            val f = XmlText.fields(resp, setOf("Result", "NumberReturned", "TotalMatches"))
            f["Result"]?.let { tracks += parseTracks(it, if (id == QUEUE) index + 1 else 0) }
            val returned = f["NumberReturned"]?.toIntOrNull() ?: 0
            val total = f["TotalMatches"]?.toIntOrNull() ?: 0
            index += returned
            if (returned == 0 || index >= total) break
        }
        return tracks
    }

    /**
     * The tracks in a Browse result. With [firstNumber] above 0 the items are
     * queue tracks numbered from it, non-tracks included in the count.
     */
    internal fun parseTracks(didl: String, firstNumber: Int): List<AlbumTrack> {
        val tracks = ArrayList<AlbumTrack>()
        try {
            val p = XmlText.newParser()
            p.setInput(StringReader(didl))
            var inItem = false
            var items = 0
            val f = HashMap<String, String>()
            while (p.next() != XmlPullParser.END_DOCUMENT) {
                val local = p.name?.substringAfter(':')
                when {
                    p.eventType == XmlPullParser.START_TAG && local == "item" -> {
                        inItem = true
                        f.clear()
                    }
                    p.eventType == XmlPullParser.START_TAG && inItem && local in TRACK_FIELDS && local !in f ->
                        f[local!!] = p.nextText()
                    p.eventType == XmlPullParser.END_TAG && local == "item" -> {
                        inItem = false
                        val number = if (firstNumber > 0) firstNumber + items else 0
                        items++
                        val uri = f["res"].clean() ?: continue
                        if (f["class"]?.startsWith("object.item.audioItem") != true) continue
                        tracks += AlbumTrack(
                            title = f["title"].clean() ?: uri.substringAfterLast('/'),
                            artist = f["creator"].clean(),
                            album = f["album"].clean(),
                            uri = uri,
                            queueNumber = number,
                            albumArtist = f["albumArtist"].clean(),
                        )
                    }
                }
            }
        } catch (e: Exception) {
            throw IOException("Bad track list", e)
        }
        return tracks
    }

    /** Adds [uri], described by [didl], to the end of the queue. */
    private fun enqueue(ip: String, uri: String, didl: String) {
        soap(
            ip, AV_TRANSPORT, "AVTransport", "AddURIToQueue",
            "$INSTANCE<EnqueuedURI>${escape(uri)}</EnqueuedURI>" +
                "<EnqueuedURIMetaData>${escape(didl)}</EnqueuedURIMetaData>" +
                "<DesiredFirstTrackNumberEnqueued>0</DesiredFirstTrackNumberEnqueued>" +
                "<EnqueueAsNext>0</EnqueueAsNext>",
        )
    }

    private fun containerDidl(id: String, parentId: String, title: String, upnpClass: String) =
        "<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
            "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" " +
            "xmlns:r=\"urn:schemas-rinconnetworks-com:metadata-1-0/\" " +
            "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\">" +
            "<container id=\"${escape(id)}\" parentID=\"${escape(parentId)}\" restricted=\"true\">" +
            "<dc:title>${escape(title)}</dc:title>" +
            "<upnp:class>$upnpClass</upnp:class>" +
            "<desc id=\"cdudn\" nameSpace=\"urn:schemas-rinconnetworks-com:metadata-1-0/\">" +
            "RINCON_AssociatedZPUDN</desc></container></DIDL-Lite>"

    /**
     * The music library folders ("S://host/share/dir") that hold [album], in
     * track order. The speaker's album index can lose or split albums, while
     * its folders always hold every track, so albums are queued by folder:
     * those of the tracks the index lists, or else the folder of the cover's
     * track. Empty when neither is known.
     */
    private fun albumFolders(ip: String, album: LibraryAlbum): List<String> {
        val folders = LinkedHashSet<String>()
        try {
            albumTrackFiles(ip, album.id).mapNotNullTo(folders) { folderOf(it) }
        } catch (e: IOException) {
            // The cover's folder below still plays the album.
        }
        if (folders.isEmpty()) coverFile(album.artPath)?.let { file -> folderOf(file)?.let { folders += it } }
        return folders.toList()
    }

    /** The file URIs ("x-file-cifs://...") of the tracks the index lists for album [id]. */
    private fun albumTrackFiles(ip: String, id: String): List<String> {
        val files = ArrayList<String>()
        var start = 0
        while (true) {
            val args = "<ObjectID>${escape(id)}</ObjectID><BrowseFlag>BrowseDirectChildren</BrowseFlag>" +
                "<Filter>res</Filter><StartingIndex>$start</StartingIndex>" +
                "<RequestedCount>200</RequestedCount><SortCriteria></SortCriteria>"
            val resp = soap(ip, "/MediaServer/ContentDirectory/Control", "ContentDirectory", "Browse", args)
            val f = XmlText.fields(resp, setOf("Result", "NumberReturned", "TotalMatches"))
            f["Result"]?.let { files += texts(it, "res") }
            val returned = f["NumberReturned"]?.toIntOrNull() ?: 0
            val total = f["TotalMatches"]?.toIntOrNull() ?: 0
            start += returned
            if (returned == 0 || start >= total) return files
        }
    }

    /** The text of every [name] element in [xml]. */
    internal fun texts(xml: String, name: String): List<String> {
        val out = ArrayList<String>()
        try {
            val p = XmlText.newParser()
            p.setInput(StringReader(xml))
            while (p.next() != XmlPullParser.END_DOCUMENT) {
                if (p.eventType == XmlPullParser.START_TAG && p.name?.substringAfter(':') == name) out += p.nextText()
            }
        } catch (e: Exception) {
            throw IOException("Bad browse result", e)
        }
        return out
    }

    /** The track file of a library cover path: "/getaa?...&u=<file URI>". */
    internal fun coverFile(artPath: String): String? =
        artPath.substringAfter('?').split('&').firstOrNull { it.startsWith("u=") }
            ?.let { URLDecoder.decode(it.substring(2), "UTF-8") }

    /** The folder id of a library file URI: "x-file-cifs://h/s/d/f.m4a" gives "S://h/s/d". */
    internal fun folderOf(file: String): String? =
        if (file.startsWith(FILE_SCHEME)) "S:" + file.removePrefix(FILE_SCHEME).substringBeforeLast('/') else null

    private const val FILE_SCHEME = "x-file-cifs:"

    /** The queue's container id. */
    private const val QUEUE = "Q:0"

    private const val CONTENT_DIRECTORY = "/MediaServer/ContentDirectory/Control"

    /** Tracks asked for in one Browse call. */
    private const val BROWSE_PAGE = 100

    /** How far before and after the playing track the queue is read for its album. */
    private const val QUEUE_REACH = 200

    /** Elements of a track that [parseTracks] reads. */
    private val TRACK_FIELDS = setOf("title", "creator", "album", "albumArtist", "res", "class")

    /** The speaker id in a library album URI: "x-rincon-playlist:<speaker>#<album id>". */
    private val PLAYLIST_SPEAKER = Regex("""^(x-rincon-playlist:)[^#]+#""")

    /** Elements of a favorite or playlist that [parseEntries] reads. */
    private val ENTRY_FIELDS = setOf("title", "class", "res", "description", "resMD", "creator")

    /** Elements of a library album that [parseAlbums] reads. */
    private val ALBUM_FIELDS = setOf("title", "creator", "albumArtURI", "res")

    /** [text] with the XML special characters escaped. */
    private fun escape(text: String): String = text
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** The albums in a library Browse result; those without art or a queue URI are left out. */
    internal fun parseAlbums(didl: String): List<LibraryAlbum> {
        val albums = ArrayList<LibraryAlbum>()
        try {
            val p = XmlText.newParser()
            p.setInput(StringReader(didl))
            var id: String? = null
            val f = HashMap<String, String>()
            while (p.next() != XmlPullParser.END_DOCUMENT) {
                val local = p.name?.substringAfter(':')
                when {
                    p.eventType == XmlPullParser.START_TAG && local == "container" -> {
                        id = p.getAttributeValue(null, "id")
                        f.clear()
                    }
                    p.eventType == XmlPullParser.START_TAG && id != null &&
                        local in ALBUM_FIELDS -> f[local!!] = p.nextText()
                    p.eventType == XmlPullParser.END_TAG && local == "container" -> {
                        val art = f["albumArtURI"].clean()
                        val uri = f["res"].clean()
                        if (id != null && art != null && uri != null) {
                            albums += LibraryAlbum(
                                id = id,
                                title = f["title"].clean() ?: id.substringAfterLast('/'),
                                artist = f["creator"].clean()?.takeUnless { it.startsWith("(") },
                                artPath = art,
                                uri = uri,
                            )
                        }
                        id = null
                    }
                }
            }
        } catch (e: Exception) {
            throw IOException("Bad album list", e)
        }
        return albums
    }

    /** [uri] as an absolute URL; paths are resolved against the speaker at [ip]. */
    fun absoluteUrl(ip: String, uri: String?): String? = when {
        uri.isNullOrBlank() -> null
        uri.startsWith("http://") || uri.startsWith("https://") -> uri
        uri.startsWith("/") -> "http://$ip:$PORT$uri"
        else -> null
    }

    /** Track URI schemes of radio and other streams. */
    private val STREAM_PREFIXES = listOf(
        "x-sonosapi-stream:", "x-sonosapi-radio:", "x-rincon-mp3radio:", "aac:", "hls-radio:", "x-sonosapi-hls:",
    )

    /** The trimmed text, or null when it is blank or "NOT_IMPLEMENTED". */
    private fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotEmpty() && it != "NOT_IMPLEMENTED" }

    /** "H:MM:SS" in seconds; 0 when it does not parse. */
    internal fun parseDuration(s: String?): Int {
        val parts = s?.split(":")?.mapNotNull { it.toIntOrNull() } ?: return 0
        return if (parts.size == 3) parts[0] * 3600 + parts[1] * 60 + parts[2] else 0
    }

    /** Parses the ZoneGroupState XML into groups and their members. */
    internal fun parseZoneGroups(xml: String): List<ZoneGroup> {
        val groups = ArrayList<ZoneGroup>()
        try {
            val p = XmlText.newParser()
            p.setInput(StringReader(xml))
            var coordinator: String? = null
            var members = ArrayList<Member>()
            while (p.next() != XmlPullParser.END_DOCUMENT) {
                when {
                    p.eventType == XmlPullParser.START_TAG && p.name == "ZoneGroup" -> {
                        coordinator = p.getAttributeValue(null, "Coordinator")
                        members = ArrayList()
                    }
                    p.eventType == XmlPullParser.START_TAG && p.name == "ZoneGroupMember" -> {
                        val uuid = p.getAttributeValue(null, "UUID") ?: continue
                        val host = p.getAttributeValue(null, "Location")
                            ?.let { runCatching { URL(it).host }.getOrNull() } ?: continue
                        members += Member(
                            uuid = uuid,
                            name = p.getAttributeValue(null, "ZoneName") ?: uuid,
                            ip = host,
                            invisible = p.getAttributeValue(null, "Invisible") == "1",
                            bridge = p.getAttributeValue(null, "IsZoneBridge") == "1",
                        )
                    }
                    p.eventType == XmlPullParser.END_TAG && p.name == "ZoneGroup" -> {
                        coordinator?.let { groups += ZoneGroup(it, members) }
                        coordinator = null
                    }
                }
            }
        } catch (e: Exception) {
            throw IOException("Bad ZoneGroupState", e)
        }
        return groups
    }

    /** The id of the Sonos system the speaker at [ip] belongs to, the same on all its speakers. */
    fun householdId(ip: String): String =
        parseHouseholdId(soap(ip, "/DeviceProperties/Control", "DeviceProperties", "GetHouseholdID", ""))

    /** The id in a GetHouseholdID answer; throws [IOException] when there is none, as on a speaker not set up. */
    internal fun parseHouseholdId(resp: String): String =
        XmlText.fields(resp, setOf("CurrentHouseholdID"))["CurrentHouseholdID"].clean() ?: throw IOException("No household id")

    /** Sends a SOAP [action] to a [service] on the speaker at [ip] and returns the response body. */
    private fun soap(ip: String, path: String, service: String, action: String, args: String): String {
        val body = "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
            "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
            "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>" +
            "<u:$action xmlns:u=\"urn:schemas-upnp-org:service:$service:1\">$args</u:$action>" +
            "</s:Body></s:Envelope>"
        val bytes = body.toByteArray(Charsets.UTF_8)
        val conn = URL("http://$ip:$PORT$path").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 3000
            conn.readTimeout = 6000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            conn.setRequestProperty("SOAPACTION", "\"urn:schemas-upnp-org:service:$service:1#$action\"")
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            if (conn.responseCode != 200) throw IOException("$action on $ip: HTTP ${conn.responseCode}")
            return conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            conn.disconnect()
        }
    }
}

/** Minimal XML helpers. Element names are matched without their namespace prefix. */
internal object XmlText {
    /** Makes parsers that report local names, as on Android; they also run off the device, in tests. */
    private val factory: XmlPullParserFactory by lazy {
        XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }
    }

    /** A new pull parser; one per parse, as a parser is not shared between threads. */
    fun newParser(): XmlPullParser = factory.newPullParser()

    /** Text of the first element with each of the given local names. */
    fun fields(xml: String, names: Set<String>): Map<String, String> {
        val out = HashMap<String, String>()
        parse(xml) { local, p ->
            if (local in names && local !in out) out[local] = p.nextText()
        }
        return out
    }

    /** Calls [onStart] with the local name of every start tag. */
    private inline fun parse(xml: String, onStart: (String, XmlPullParser) -> Unit) {
        try {
            val p = newParser()
            p.setInput(StringReader(xml))
            while (p.next() != XmlPullParser.END_DOCUMENT) {
                if (p.eventType == XmlPullParser.START_TAG) onStart(p.name.substringAfter(':'), p)
            }
        } catch (e: Exception) {
            throw IOException("Bad XML", e)
        }
    }
}
