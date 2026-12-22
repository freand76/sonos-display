package se.sonosdisplay

import android.graphics.Bitmap
import android.graphics.Color
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import se.sonosdisplay.sonos.AlbumKind
import se.sonosdisplay.sonos.LibraryAlbum

/**
 * The scrollable grid of all albums, or of one artist's, opened from the
 * idle screen. Sorted by artist; albums without one, such as compilations,
 * come last, followed by the collection's playlists and stations. A strip
 * of letters jumps through the artists and to those sections.
 *
 * @param root the grid's view, from layout album_grid.
 * @param onPick called when an album is tapped.
 * @param onClose called when the back button is tapped.
 */
class AlbumGrid(
    private val root: View,
    private val onPick: (LibraryAlbum, ip: String) -> Unit,
    onClose: () -> Unit,
    /** Views hidden while the grid is shown. */
    private val covered: List<View> = emptyList(),
) {
    private val list: RecyclerView = root.findViewById(R.id.gridList)
    private val title: TextView = root.findViewById(R.id.gridTitle)
    private val index: LetterIndex = root.findViewById(R.id.gridIndex)
    private val bigLetter: TextView = root.findViewById(R.id.gridLetter)
    /** All albums, sorted; [albums] is what is shown of them. */
    private var allAlbums: List<LibraryAlbum> = emptyList()
    /** The artist whose albums are shown, or null for all. */
    private var artist: String? = null
    /** Where each letter of [index] starts in [albums]. */
    private var letterStarts: List<Int> = emptyList()
    private val thumbs = AlbumThumbs(root.context.cacheDir) { key, bitmap -> onThumb(key, bitmap) }
    private var albums: List<LibraryAlbum> = emptyList()
    private var ip = ""
    /** True once the covers of albums other than [allAlbums] were deleted. */
    private var pruned = false
    private val columns: Int
    private val adapter = Adapter()

    init {
        val landscape = root.resources.configuration.screenWidthDp >= root.resources.configuration.screenHeightDp
        columns = if (landscape) COLUMNS_LANDSCAPE else COLUMNS_PORTRAIT
        list.layoutManager = GridLayoutManager(root.context, columns).apply { initialPrefetchItemCount = columns * 2 }
        list.adapter = adapter
        list.setHasFixedSize(true)
        list.setItemViewCacheSize(columns * 4)
        root.findViewById<View>(R.id.gridBack).setOnClickListener { onClose() }
        // The strip marks the letters of the albums on screen.
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = markShownLetters()
        })
        index.onTouchLetter = { i ->
            if (i < 0) {
                bigLetter.visibility = View.GONE
            } else {
                bigLetter.text = index.letters[i]
                bigLetter.visibility = View.VISIBLE
                list.stopScroll()
                (list.layoutManager as GridLayoutManager).scrollToPositionWithOffset(letterStarts[i], 0)
            }
        }
    }

    val isShown: Boolean get() = root.visibility == View.VISIBLE

    /** Sets the albums, sorted by artist and title, and fetches the covers not yet loaded. */
    fun setAlbums(found: AlbumList) {
        val sorted = AlbumShelf.sort(found.albums)
        if (found.ip != ip || sorted != allAlbums) {
            ip = found.ip
            allAlbums = sorted
            showAlbums()
            pruned = false
        }
        if (found.complete && !pruned) {
            // Covers of albums gone from the library are not kept.
            thumbs.keepOnly(sorted.map { it.artPath })
            pruned = true
        }
        // Also when unchanged: covers lost while the speaker was away are fetched again.
        for (album in sorted) thumbs.request(album.artPath, url(album), urgent = false)
    }

    /** The library's albums by [name], ignoring case. */
    fun albumsBy(name: String): List<LibraryAlbum> = allAlbums.filter { it.artist.equals(name, ignoreCase = true) }

    /** Shows only the albums by [name], or all albums when null. */
    fun showArtist(name: String?) {
        if (name == artist) return
        artist = name
        showAlbums()
        list.scrollToPosition(0)
    }

    /** Puts the albums of the chosen artist, or all, in the grid, with the letters to jump by. */
    private fun showAlbums() {
        val name = artist
        albums = if (name == null) allAlbums else albumsBy(name)
        val res = root.resources
        val count = AlbumKind.values().mapNotNull { kind ->
            val n = albums.count { it.kind == kind }
            val plural = when (kind) {
                AlbumKind.ALBUM -> R.plurals.albums_count
                AlbumKind.PLAYLIST -> R.plurals.playlists_count
                AlbumKind.RADIO -> R.plurals.stations_count
            }
            if (n == 0) null else res.getQuantityString(plural, n, n)
        }.joinToString(" · ").ifEmpty { res.getQuantityString(R.plurals.albums_count, 0, 0) }
        title.text = if (name == null) count else root.resources.getString(R.string.artist_albums, name, count)
        val letters = if (name == null) AlbumShelf.letters(albums) else emptyList()
        letterStarts = letters.map { it.second }
        index.letters = letters.map { it.first }
        index.visibility = if (letters.size > 1) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
        list.post { markShownLetters() }
    }

    /** Marks on the strip the letters of the albums on screen. */
    private fun markShownLetters() {
        val layout = list.layoutManager as GridLayoutManager
        index.shown = AlbumShelf.lettersShown(
            letterStarts, layout.findFirstVisibleItemPosition(), layout.findLastVisibleItemPosition(),
        )
    }

    fun show() {
        if (isShown) return
        root.animate().cancel()
        root.translationY = 0f
        root.alpha = 0f
        root.visibility = View.VISIBLE
        root.animate().alpha(1f).setDuration(FADE_MS)
        for (view in covered) view.visibility = View.INVISIBLE
    }

    /** Shows the grid moved [offset] pixels down (negative: up), following a drag. */
    fun dragTo(offset: Float) {
        // Also stops a closing fade, which would hide the grid mid-drag.
        root.animate().cancel()
        root.alpha = 1f
        root.visibility = View.VISIBLE
        for (view in covered) view.visibility = View.INVISIBLE
        root.translationY = offset
    }

    /**
     * Ends a drag: slides the grid fully in when [open], else out to
     * [awayOffset] and hides it, over [durationMs].
     */
    fun settle(open: Boolean, awayOffset: Float, durationMs: Long) {
        val slide = root.animate().setDuration(durationMs).setInterpolator(DecelerateInterpolator())
        if (open) {
            slide.translationY(0f)
        } else {
            slide.translationY(awayOffset).withEndAction {
                root.visibility = View.GONE
                root.translationY = 0f
                for (view in covered) view.visibility = View.VISIBLE
            }
        }
    }

    fun hide() {
        if (!isShown) return
        root.animate().cancel()
        for (view in covered) view.visibility = View.VISIBLE
        root.animate().alpha(0f).setDuration(FADE_MS).withEndAction {
            root.visibility = View.GONE
            list.scrollToPosition(0)
        }
    }

    /** Stops loading covers and frees them; the grid is not used after this. */
    fun destroy() = thumbs.close()

    private fun url(album: LibraryAlbum) = Bitmaps.coverUrl(album, ip)

    /** Shows a loaded cover in the tile that waits for it, if one is on screen. */
    private fun onThumb(key: String, bitmap: Bitmap) {
        for (i in 0 until list.childCount) {
            val holder = list.getChildViewHolder(list.getChildAt(i)) as Tile
            if (holder.key == key) holder.cover.setImageBitmap(bitmap)
        }
    }

    private inner class Tile(view: LinearLayout, val cover: ImageView, val name: TextView, val artist: TextView) :
        RecyclerView.ViewHolder(view) {
        var key: String? = null
    }

    private inner class Adapter : RecyclerView.Adapter<Tile>() {
        override fun getItemCount() = albums.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Tile {
            val context = parent.context
            val width = (parent.width - parent.paddingLeft - parent.paddingRight) / columns
            val gap = width / 14
            val text = width * 0.075f
            val cover = ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(width - 2 * gap, width - 2 * gap)
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(Color.rgb(30, 30, 30))
            }
            fun label(color: Int, size: Float) = TextView(context).apply {
                layoutParams = LinearLayout.LayoutParams(width - 2 * gap, ViewGroup.LayoutParams.WRAP_CONTENT)
                setSingleLine()
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(ContextCompat.getColor(context, color))
                setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
            }
            val name = label(R.color.text_primary, text).apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = gap / 2
            }
            val artist = label(R.color.text_dim, text * 0.9f)
            val tile = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT)
                setPadding(gap, gap, gap, gap)
                isClickable = true
                isFocusable = false
                val ripple = TypedValue()
                context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
                setBackgroundResource(ripple.resourceId)
                addView(cover)
                addView(name)
                addView(artist)
            }
            return Tile(tile, cover, name, artist).also { holder ->
                tile.setOnClickListener {
                    val pos = holder.bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) onPick(albums[pos], ip)
                }
            }
        }

        override fun onBindViewHolder(holder: Tile, position: Int) {
            val album = albums[position]
            holder.key = album.artPath
            holder.name.text = album.title
            holder.artist.text = when (album.kind) {
                AlbumKind.PLAYLIST -> root.resources.getString(R.string.kind_playlist)
                AlbumKind.RADIO -> root.resources.getString(R.string.kind_radio)
                AlbumKind.ALBUM -> album.artist.orEmpty()
            }
            val bitmap = thumbs.get(album.artPath)
            holder.cover.setImageBitmap(bitmap)
            if (bitmap == null) thumbs.request(album.artPath, url(album), urgent = true)
        }
    }

    companion object {
        private const val COLUMNS_LANDSCAPE = 6
        private const val COLUMNS_PORTRAIT = 4
        private const val FADE_MS = 250L
    }
}
