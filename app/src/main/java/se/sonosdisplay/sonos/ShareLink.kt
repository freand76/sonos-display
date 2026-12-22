package se.sonosdisplay.sonos

import org.json.JSONObject
import java.net.URLEncoder

/**
 * A Spotify album or playlist from a share link, such as
 * "https://open.spotify.com/album/1LszH7Tu8af3uWzi2VhQcQ", and how Sonos
 * plays it. Sonos plays Spotify containers by URI as long as the Spotify
 * account is named: [account] is its number on the speakers, seen in the
 * links of Spotify music they already hold (see [accountIn]).
 *
 * @property kind [AlbumKind.ALBUM] or [AlbumKind.PLAYLIST].
 * @property spotifyId the id in the link.
 */
data class ShareLink(val kind: AlbumKind, val spotifyId: String) {
    /** A short name for it, the same for every link to it, e.g. "album:2fenSS68JI1h4Fo296JfGr". */
    val key: String get() = (if (kind == AlbumKind.ALBUM) "album:" else "playlist:") + spotifyId


    private val type get() = if (kind == AlbumKind.ALBUM) "album" else "playlist"

    /** The link's public page, which names the artist. */
    val pageUrl: String get() = "https://open.spotify.com/$type/$spotifyId"

    /** Spotify's oEmbed address for the link, which gives the plain title and a cover. */
    val oembedUrl: String get() = "https://open.spotify.com/oembed?url=" + URLEncoder.encode(pageUrl, "UTF-8")

    /** The id Sonos knows the container by. */
    private val itemId: String
        get() = (if (kind == AlbumKind.ALBUM) "1004206c" else "1006206c") + "spotify%3a$type%3a$spotifyId"

    /** The URI that plays it with Spotify account [account]. */
    fun uri(account: Int): String = "x-rincon-cpcontainer:$itemId?sid=$SPOTIFY&flags=8300&sn=$account"

    /** The description that goes with [uri], titled [title]. */
    fun meta(title: String): String {
        val upnpClass = if (kind == AlbumKind.ALBUM) "object.container.album.musicAlbum" else "object.container.playlistContainer"
        return "<DIDL-Lite $DIDL_NAMESPACES>" +
            "<item id=\"$itemId\" parentID=\"\" restricted=\"true\">" +
            "<dc:title>${escape(title)}</dc:title><upnp:class>$upnpClass</upnp:class>" +
            "<desc id=\"cdudn\" nameSpace=\"urn:schemas-rinconnetworks-com:metadata-1-0/\">" +
            "SA_RINCON${SPOTIFY * 256 + 7}_X_#Svc${SPOTIFY * 256 + 7}-0-Token</desc>" +
            "</item></DIDL-Lite>"
    }

    companion object {
        /** Spotify's service id on Sonos. */
        const val SPOTIFY = 9

        internal const val DIDL_NAMESPACES = "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
            "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" " +
            "xmlns:r=\"urn:schemas-rinconnetworks-com:metadata-1-0/\" " +
            "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\""

        private val WEB_LINK = Regex("""open\.spotify\.com/(?:intl-[\w-]+/)?(album|playlist)/([A-Za-z0-9]+)""")
        private val APP_LINK = Regex("""spotify:(album|playlist):([A-Za-z0-9]+)""")
        /** A Spotify album or playlist in a Sonos URI, also an old "spotify:user:…:playlist:…" one. */
        private val IN_URI = Regex("""spotify%3a(?:user%3a[^%]+%3a)?(album|playlist)%3a([A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)
        private val ACCOUNT = Regex("""sid=$SPOTIFY(?:&|&amp;)flags=\d+(?:&|&amp;)sn=(\d+)""")

        /** The album or playlist in [text], a share link or "spotify:album:…"; null for anything else. */
        fun parse(text: String): ShareLink? {
            val m = WEB_LINK.find(text) ?: APP_LINK.find(text) ?: return null
            val kind = if (m.groupValues[1] == "album") AlbumKind.ALBUM else AlbumKind.PLAYLIST
            return ShareLink(kind, m.groupValues[2])
        }

        /**
         * The Spotify album or playlist a Sonos URI plays, whatever its flags
         * and account; null for other URIs.
         */
        fun fromUri(uri: String): ShareLink? {
            val m = IN_URI.find(uri) ?: return null
            val kind = if (m.groupValues[1].equals("album", ignoreCase = true)) AlbumKind.ALBUM else AlbumKind.PLAYLIST
            return ShareLink(kind, m.groupValues[2])
        }

        /** The Spotify account numbers in the Spotify links in [text], e.g. a Browse result, in their order. */
        fun accountsIn(text: String): List<Int> =
            ACCOUNT.findAll(text).mapNotNull { it.groupValues[1].toIntOrNull() }.distinct().toList()

        /** The first of [accountsIn] [text]; null when none. */
        fun accountIn(text: String): Int? = accountsIn(text).firstOrNull()

        /** The title and cover in an oEmbed answer. */
        fun parseOembed(json: String): Pair<String, String?> {
            val o = JSONObject(json)
            val title = o.optString("title").trim()
            require(title.isNotEmpty()) { "Spotify gave no title" }
            return title to o.optString("thumbnail_url").takeIf { it.startsWith("https://") }
        }

        /**
         * The artist and the large cover named in an album page's meta tags:
         * the description starts with the artist ("Henry Mancini · Album ·
         * 1962"), in any language. Nulls when the page does not say.
         */
        fun parsePage(html: String): Pair<String?, String?> {
            val artist = meta(html, "og:description")?.substringBefore(" · ")?.trim()?.takeIf { it.isNotEmpty() }
            return artist to meta(html, "og:image")?.takeIf { it.startsWith("https://") }
        }

        /** The content of the meta tag with property [name], unescaped. */
        private fun meta(html: String, name: String): String? =
            Regex("""<meta[^>]+property="${Regex.escape(name)}"[^>]+content="([^"]*)"""").find(html)
                ?.groupValues?.get(1)?.let(::unescapeHtml)

        private fun unescapeHtml(s: String) = s
            .replace("&quot;", "\"").replace("&#x27;", "'").replace("&#39;", "'")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

        private fun escape(text: String) = text
            .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    }
}
