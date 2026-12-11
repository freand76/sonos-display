package se.sonosdisplay.sonos

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL

data class Member(val uuid: String, val name: String, val ip: String, val invisible: Boolean)

data class ZoneGroup(val coordinatorUuid: String, val members: List<Member>) {
    val coordinator: Member? get() = members.firstOrNull { it.uuid == coordinatorUuid }
}

/** The current source, e.g. a radio station. */
data class MediaInfo(val title: String?, val artUrl: String?)

enum class TransportState { PLAYING, PAUSED, STOPPED, TRANSITIONING, UNKNOWN }

data class Track(
    val title: String?,
    val artist: String?,
    val album: String?,
    /** Absolute URL, or null when the track has no cover art. */
    val artUrl: String?,
    val positionSec: Int,
    val durationSec: Int,
    /** Radio and other streams: station name and logo live in the media info. */
    val isStream: Boolean,
    val trackUri: String,
)

/** Local UPnP/SOAP control of Sonos speakers on port 1400. */
object SonosApi {
    const val PORT = 1400
    private const val AV_TRANSPORT = "/MediaRenderer/AVTransport/Control"
    private const val INSTANCE = "<InstanceID>0</InstanceID>"

    fun zoneGroups(ip: String): List<ZoneGroup> {
        val resp = soap(ip, "/ZoneGroupTopology/Control", "ZoneGroupTopology", "GetZoneGroupState", "")
        val state = XmlText.fields(resp, setOf("ZoneGroupState"))["ZoneGroupState"]
            ?: throw IOException("GetZoneGroupState: no ZoneGroupState")
        return parseZoneGroups(state)
    }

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

    fun positionInfo(ip: String): Track {
        val resp = soap(ip, AV_TRANSPORT, "AVTransport", "GetPositionInfo", INSTANCE)
        val f = XmlText.fields(resp, setOf("TrackMetaData", "RelTime", "TrackDuration", "TrackURI"))
        val meta = f["TrackMetaData"]?.takeIf { it.startsWith("<") }
            ?.let { XmlText.fields(it, setOf("title", "creator", "album", "albumArtURI", "streamContent")) }
            ?: emptyMap()
        val trackUri = f["TrackURI"].orEmpty()

        val stream = meta["streamContent"].clean()?.takeUnless { it.startsWith("ZPSTR_") }
        // Library tracks carry an empty streamContent too, so only real text counts.
        val isStream = stream != null || STREAM_PREFIXES.any { trackUri.startsWith(it) }
        var title = meta["title"].clean()?.takeUnless { it.startsWith("x-") }
        var artist = meta["creator"].clean()
        var album = meta["album"].clean()
        if (isStream) {
            // dc:title of a stream is usually the stream's file name, e.g. "p3-aac-320".
            title = null
            artist = null
            if (stream != null) {
                val parsed = parseStreamContent(stream)
                title = parsed.title
                artist = parsed.artist
                album = parsed.programme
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
            // A stream's track art can be a stale image cached by the speaker; the
            // station logo from the media info is used instead.
            artUrl = if (isStream) null else absoluteUrl(ip, meta["albumArtURI"].clean()),
            positionSec = parseDuration(f["RelTime"]),
            durationSec = parseDuration(f["TrackDuration"]),
            isStream = isStream,
            trackUri = trackUri,
        )
    }

    /** The current source: for radio, the station name and logo. */
    fun mediaInfo(ip: String): MediaInfo {
        val resp = soap(ip, AV_TRANSPORT, "AVTransport", "GetMediaInfo", INSTANCE)
        val meta = XmlText.fields(resp, setOf("CurrentURIMetaData"))["CurrentURIMetaData"]
            ?.takeIf { it.startsWith("<") } ?: return MediaInfo(null, null)
        val f = XmlText.fields(meta, setOf("title", "albumArtURI"))
        return MediaInfo(f["title"].clean(), largerLogo(absoluteUrl(ip, f["albumArtURI"].clean())))
    }

    /** TuneIn logos come in sizes t/q/d/g (75-600 px); the URL names the 145 px one. */
    private fun largerLogo(url: String?): String? =
        url?.replace(TUNEIN_LOGO, "$1g.$2")

    private val TUNEIN_LOGO = Regex("""(radiotime-logos\.tunein\.com/[a-z]\d+)[tqd]\.(png|jpg)$""")

    private data class StreamText(val title: String?, val artist: String?, val programme: String?)

    /**
     * Radio "now playing" text: "Artist - Title", or with a programme in front
     * as Sveriges Radio sends it: "Programme, nu spelas Artist - Title".
     */
    private fun parseStreamContent(text: String): StreamText {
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
            StreamText(text, null, null) // a programme or show name only
        }
    }

    private val NOW_PLAYING = Regex("""\b(nu spelas|now playing|nu:|now:)""", RegexOption.IGNORE_CASE)

    /** Cover art paths (relative to the speaker) of every library album that has art. */
    fun libraryAlbumArt(ip: String): List<String> {
        val result = ArrayList<String>()
        var start = 0
        while (true) {
            val args = "<ObjectID>A:ALBUM</ObjectID><BrowseFlag>BrowseDirectChildren</BrowseFlag>" +
                "<Filter>upnp:albumArtURI</Filter><StartingIndex>$start</StartingIndex>" +
                "<RequestedCount>200</RequestedCount><SortCriteria></SortCriteria>"
            val resp = soap(ip, "/MediaServer/ContentDirectory/Control", "ContentDirectory", "Browse", args)
            val f = XmlText.fields(resp, setOf("Result", "NumberReturned", "TotalMatches"))
            f["Result"]?.let { didl -> XmlText.all(didl, "albumArtURI").mapNotNullTo(result) { it.clean() } }
            val returned = f["NumberReturned"]?.toIntOrNull() ?: 0
            val total = f["TotalMatches"]?.toIntOrNull() ?: 0
            start += returned
            if (returned == 0 || start >= total) return result
        }
    }

    fun absoluteUrl(ip: String, uri: String?): String? = when {
        uri.isNullOrBlank() -> null
        uri.startsWith("http://") || uri.startsWith("https://") -> uri
        uri.startsWith("/") -> "http://$ip:$PORT$uri"
        else -> null
    }

    private val STREAM_PREFIXES = listOf(
        "x-sonosapi-stream:", "x-sonosapi-radio:", "x-rincon-mp3radio:", "aac:", "hls-radio:", "x-sonosapi-hls:",
    )

    private fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotEmpty() && it != "NOT_IMPLEMENTED" }

    private fun parseDuration(s: String?): Int {
        val parts = s?.split(":")?.mapNotNull { it.toIntOrNull() } ?: return 0
        return if (parts.size == 3) parts[0] * 3600 + parts[1] * 60 + parts[2] else 0
    }

    private fun parseZoneGroups(xml: String): List<ZoneGroup> {
        val groups = ArrayList<ZoneGroup>()
        try {
            val p = Xml.newPullParser()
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
    /** Text of the first element with each of the given local names. */
    fun fields(xml: String, names: Set<String>): Map<String, String> {
        val out = HashMap<String, String>()
        parse(xml) { local, p ->
            if (local in names && local !in out) out[local] = p.nextText()
        }
        return out
    }

    /** Text of every element with the given local name. */
    fun all(xml: String, name: String): List<String> {
        val out = ArrayList<String>()
        parse(xml) { local, p -> if (local == name) out += p.nextText() }
        return out
    }

    private inline fun parse(xml: String, onStart: (String, XmlPullParser) -> Unit) {
        try {
            val p = Xml.newPullParser()
            p.setInput(StringReader(xml))
            while (p.next() != XmlPullParser.END_DOCUMENT) {
                if (p.eventType == XmlPullParser.START_TAG) onStart(p.name.substringAfter(':'), p)
            }
        } catch (e: Exception) {
            throw IOException("Bad XML", e)
        }
    }
}
