package se.sonosdisplay

import se.sonosdisplay.sonos.AlbumTrack
import se.sonosdisplay.sonos.Track

/** The playing album as a run of queue tracks: where a track is in it, and when it has played through. */
object QueueAlbum {

    /** True when another track of [track]'s album can be chosen: it plays from the queue. */
    fun canChooseTrack(track: Track?) =
        track != null && track.fromQueue && !track.isStream && track.queueNumber > 0

    /** The index of [track] in [run], the album's queue tracks, or -1. */
    fun indexOf(run: List<AlbumTrack>, track: Track) =
        run.indexOfFirst { it.queueNumber == track.queueNumber && it.uri == track.trackUri }

    /**
     * True when [track] is the last of [run] and was within [marginSec] of
     * its end: stopping there, the album played through.
     */
    fun playedThrough(run: List<AlbumTrack>, track: Track, marginSec: Int): Boolean {
        if (!canChooseTrack(track) || track.durationSec <= 0) return false
        val last = run.lastOrNull() ?: return false
        return last.queueNumber == track.queueNumber && last.uri == track.trackUri &&
            track.positionSec >= track.durationSec - marginSec
    }

    /**
     * The artist of [track]'s album: its album artist, else the track's artist
     * when the album artist is unknown. Null for a compilation, whose album
     * artist is "(Compilations)", rather than one of many.
     */
    fun albumArtist(track: Track): String? =
        track.albumArtist?.takeUnless { it.startsWith("(") } ?: track.artist.takeIf { track.albumArtist == null }

    /** The names to look up [track]'s artist by: the album artist, then the track's own. */
    fun artistNames(track: Track): List<String> =
        listOfNotNull(track.albumArtist?.takeUnless { it.startsWith("(") }, track.artist).distinct()
}
