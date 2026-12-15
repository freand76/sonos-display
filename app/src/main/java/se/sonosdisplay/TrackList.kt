package se.sonosdisplay

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import se.sonosdisplay.sonos.AlbumTrack

/**
 * A scrollable list of an album's tracks, numbered from 1, with the playing
 * one marked. The artist shows under each title only when the tracks have
 * different artists.
 *
 * @param list the list's view.
 * @param onPick called when a track is tapped.
 */
class TrackList(private val list: RecyclerView, private val onPick: (AlbumTrack) -> Unit) {
    var tracks: List<AlbumTrack> = emptyList()
        private set
    private var current = -1
    private var showArtists = false
    private val layout = LinearLayoutManager(list.context)

    init {
        list.layoutManager = layout
        list.adapter = Adapter()
        list.itemAnimator = null
    }

    /** Shows [tracks], marking the one at index [current] (-1: none) and scrolling to it. */
    fun setTracks(tracks: List<AlbumTrack>, current: Int = -1) {
        this.tracks = tracks
        this.current = current
        showArtists = tracks.mapNotNull { it.artist }.distinct().size > 1
        list.adapter?.notifyDataSetChanged()
        // The track before the marked one stays in sight, to show where it is.
        layout.scrollToPositionWithOffset(maxOf(0, current - 1), 0)
    }

    /** Marks the track at index [index] as the playing one. */
    fun setCurrent(index: Int) {
        if (index == current) return
        val old = current
        current = index
        if (old >= 0) list.adapter?.notifyItemChanged(old)
        if (index >= 0) list.adapter?.notifyItemChanged(index)
    }

    private class Row(view: View) : RecyclerView.ViewHolder(view) {
        val number: TextView = view.findViewById(R.id.trackNumber)
        val title: TextView = view.findViewById(R.id.trackTitle)
        val artist: TextView = view.findViewById(R.id.trackArtist)
    }

    private inner class Adapter : RecyclerView.Adapter<Row>() {
        override fun getItemCount() = tracks.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Row {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.track_row, parent, false)
            // Rows are made after the screen was scaled, so they are scaled here.
            val root = parent.rootView
            if (root.width > 0 && root.height > 0) Scaler.apply(view, Scaler.factor(view, root.width, root.height))
            return Row(view).also { row ->
                view.setOnClickListener {
                    val pos = row.bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) onPick(tracks[pos])
                }
            }
        }

        override fun onBindViewHolder(holder: Row, position: Int) {
            val track = tracks[position]
            val playing = position == current
            val context = holder.itemView.context
            holder.number.text = if (playing) "▶" else (position + 1).toString()
            holder.number.setTextColor(ContextCompat.getColor(context, if (playing) R.color.nixie_orange else R.color.text_dim))
            holder.title.text = track.title
            holder.title.setTextColor(
                ContextCompat.getColor(context, if (playing) R.color.nixie_orange else R.color.text_primary),
            )
            holder.artist.text = track.artist
            holder.artist.visibility = if (showArtists && !track.artist.isNullOrBlank()) View.VISIBLE else View.GONE
            holder.itemView.contentDescription =
                if (playing) context.getString(R.string.cd_playing_track, track.title) else track.title
        }
    }
}
