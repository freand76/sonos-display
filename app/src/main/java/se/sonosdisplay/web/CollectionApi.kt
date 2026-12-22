package se.sonosdisplay.web

import org.json.JSONArray
import org.json.JSONObject
import se.sonosdisplay.AlbumCollection
import se.sonosdisplay.Prefs
import se.sonosdisplay.sonos.LibraryAlbum
import se.sonosdisplay.sonos.ShareLink
import se.sonosdisplay.sonos.SonosApi
import java.io.File
import java.io.IOException

/**
 * The album collection's part of the web settings' API, under
 * /api/collection. Answers are JSON; errors throw [IOException] or
 * [IllegalArgumentException] with a message for the page.
 *
 * | Request | Answer |
 * |---|---|
 * | `GET /api/collection` | the entries; with `?sync=1` first brought in line with My Sonos |
 * | `GET /api/collection/link?url=<link>` | what a Spotify share link holds, to show before adding |
 * | `POST /api/collection` | {"link": url} adds a Spotify album or playlist to My Sonos and the collection |
 * | `DELETE /api/collection/<id>` | removes a favorite from My Sonos and the collection |
 * | `GET /api/collection/cover/<id>` | an entry's cover, as JPEG |
 */
internal class CollectionApi(
    private val collection: AlbumCollection,
    private val prefs: Prefs,
    private val checkHousehold: (ip: String) -> Unit,
) {

    fun entries(sync: Boolean): JSONObject {
        if (sync) collection.sync(speaker(), now = true)
        return JSONObject().put("entries", JSONArray(collection.entries().map { entryJson(it) }))
    }

    /** What the Spotify link in [url] holds; throws [IllegalArgumentException] for other links. */
    fun describe(url: String): JSONObject {
        val info = collection.describe(link(url))
        return JSONObject()
            .put("kind", info.link.kind.name)
            .put("title", info.title)
            .put("subtitle", info.artist ?: JSONObject.NULL)
            .put("cover", info.cover ?: JSONObject.NULL)
    }

    /** Adds the link in [body]'s "link"; returns the new entry. */
    fun add(body: JSONObject): JSONObject {
        val ip = speaker()
        return entryJson(collection.addLink(ip, speakers(ip), link(body.optString("link"))))
    }

    fun remove(id: String): JSONObject {
        collection.remove(speaker(), id)
        return entries(sync = false)
    }

    /** The saved cover of entry [id], or null. */
    fun cover(id: String): File? = collection.entries().firstOrNull { it.id == id }?.coverFile?.let(::File)?.takeIf { it.isFile }

    private fun link(url: String): ShareLink =
        ShareLink.parse(url) ?: throw IllegalArgumentException("not a Spotify album or playlist link")

    /**
     * The speaker that answered last; throws [IOException] before one has.
     * Notices a move to another Sonos system, which the screens may not have yet.
     */
    private fun speaker(): String {
        val ip = prefs.lastSpeakerIp ?: throw IOException("no speaker found yet")
        runCatching { checkHousehold(ip) }
        return ip
    }

    /** Every speaker of the household that [ip] knows of, [ip] first. */
    private fun speakers(ip: String): List<String> = try {
        listOf(ip) + SonosApi.zoneGroups(ip).flatMap { g -> g.members.map { it.ip } }.filter { it != ip }.distinct()
    } catch (e: IOException) {
        listOf(ip)
    }

    private fun entryJson(e: LibraryAlbum) = JSONObject()
        .put("id", e.id)
        .put("title", e.title)
        .put("subtitle", e.artist ?: JSONObject.NULL)
        .put("kind", e.kind.name)
        // Changes with the cover, so the browser does not keep an old one.
        .put("cover", "/api/collection/cover/${e.id}?v=${e.artPath.hashCode()}")
        // Lets the page find a Spotify album or playlist it added.
        .put("spotify", ShareLink.fromUri(e.uri)?.key ?: JSONObject.NULL)
}
