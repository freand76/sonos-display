package se.sonosdisplay

import android.graphics.Rect
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import se.sonosdisplay.sonos.GroupChange
import se.sonosdisplay.sonos.GroupVolume
import se.sonosdisplay.sonos.PanelRoom
import se.sonosdisplay.sonos.RoomGroups
import se.sonosdisplay.sonos.RoomsState
import se.sonosdisplay.sonos.SonosApi
import se.sonosdisplay.sonos.TransportState
import java.io.IOException
import java.util.concurrent.Executors

/**
 * The rooms panel, pulled down over any screen: ticks the rooms that play
 * with the followed room, and sets the group's volume and each room's.
 * It reads the speakers while it is shown, and closes by its button, by a
 * swipe up, or after a while without a touch.
 *
 * @param root the panel's view, from layout rooms_panel.
 * @param speakerIps speakers to ask for the zone groups, the most likely first.
 * @param scale the factor the screen's layout is scaled by, for rows added later.
 * @param onGroupsChanged called on the main thread after a room joined or left.
 */
class RoomsPanel(
    private val root: View,
    private val prefs: Prefs,
    private val handler: Handler,
    private val busy: Busy,
    private val speakerIps: () -> List<String>,
    private val scale: () -> Float,
    private val onGroupsChanged: () -> Unit,
) {
    /** What the panel shows: the rooms, their volumes, and what the other groups do. */
    private data class Snapshot(
        val state: RoomsState,
        val volumes: Map<String, Int>,
        val groupVolume: Int?,
        val others: Map<String, TransportState>,
    )

    private val list: LinearLayout = root.findViewById(R.id.roomsList)
    private val scroll: ScrollView = list.parent as ScrollView
    private val note: TextView = root.findViewById(R.id.roomsNote)
    private val inflater = LayoutInflater.from(root.context)
    private val res = root.resources
    /** Talks to the speakers, one request at a time and in order. */
    private val worker = Executors.newSingleThreadExecutor()

    private var shown: Snapshot? = null
    /** False once a read found no speaker; the panel then says so. */
    private var reachable = true
    /** The room whose change failed, named in the note until the next change. */
    private var failedRoom: String? = null
    /** The row whose volume slider is held, or null. */
    private var heldKey: String? = null
    private val sliding: Boolean get() = heldKey != null
    /** The rooms' volumes when the group's slider was taken hold of, which the speakers scale from. */
    private var slideStart: Map<String, Int> = emptyMap()
    /** Until this [SystemClock.uptimeMillis], reads do not overwrite the volumes just set. */
    private var holdUntil = 0L
    /** Changes with each tap on a room, so reads started before it are not shown. */
    private var generation = 0
    /** Room changes not yet done. */
    private var changing = 0
    /** Volumes waiting to be sent, by what they set; only the latest of each is sent. */
    private val pending = LinkedHashMap<String, () -> Unit>()

    /** Reads the speakers again every few seconds while shown. */
    private val refreshTick = object : Runnable {
        override fun run() {
            if (!isShown) return
            if (!sliding && changing == 0) refresh()
            handler.postDelayed(this, REFRESH_MS)
        }
    }

    /** Closes the panel when nobody uses it. */
    private val autoClose = Runnable { hide() }

    // A swipe up that closes the panel.
    private var downX = 0f
    private var downY = 0f
    private var mayClose = false
    var closing = false
        private set
    private var velocity: VelocityTracker? = null

    init {
        root.findViewById<View>(R.id.roomsClose).setOnClickListener { hide() }
    }

    val isShown: Boolean get() = root.visibility == View.VISIBLE

    /** The panel's full height, known also while it is hidden: it fills its parent. */
    private val height: Float get() = (root.parent as View).height.toFloat()

    /** Moves the panel to show its lower [offset] pixels, following a drag down; reads the speakers once it comes. */
    fun dragTo(offset: Float) {
        root.animate().cancel()
        if (!isShown) {
            root.visibility = View.VISIBLE
            opened()
        }
        root.translationY = minOf(0f, offset - height)
    }

    /** Ends a drag down: slides the panel fully in when [open], else away again, over [durationMs]. */
    fun settle(open: Boolean, durationMs: Long) {
        if (open) {
            root.animate().translationY(0f).setDuration(durationMs).setInterpolator(DecelerateInterpolator())
        } else {
            slideAway(durationMs)
        }
    }

    /** Slides the panel up and away. */
    fun hide() {
        if (!isShown) return
        slideAway(SLIDE_MS)
    }

    /** Hides the panel at once, as when the screen is left. */
    fun close() {
        root.animate().cancel()
        gone()
    }

    /** Hides the panel and stops talking to the speakers, for good: the screen is gone. */
    fun destroy() {
        close()
        worker.shutdownNow()
    }

    /** Keeps the panel open while it is used. */
    fun touched() {
        if (!isShown) return
        handler.removeCallbacks(autoClose)
        handler.postDelayed(autoClose, SHOWN_MS)
    }

    /**
     * Follows a swipe up anywhere on the open panel, except on a slider or a
     * list that can still scroll, and closes it when let go far or fast
     * enough. True while the swipe is the panel's: the touch then goes no
     * further. [closing] turns true on the move that takes the swipe.
     */
    fun swipe(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX
                downY = e.rawY
                closing = false
                mayClose = !onSlider(e) && !(hits(scroll, e) && scroll.canScrollVertically(1))
                velocity?.recycle()
                velocity = VelocityTracker.obtain().apply { addMovement(e) }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(e)
                val dx = e.rawX - downX
                val dy = e.rawY - downY
                val slop = ViewConfiguration.get(root.context).scaledTouchSlop
                if (!closing && mayClose && dy < -slop && Math.abs(dy) > 2 * Math.abs(dx)) {
                    closing = true
                    downY -= slop
                    root.animate().cancel()
                }
                if (closing) root.translationY = minOf(0f, e.rawY - downY)
                return closing
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!closing) return false
                closing = false
                val tracker = velocity
                tracker?.addMovement(e)
                tracker?.computeCurrentVelocity(1000)
                val vy = tracker?.yVelocity ?: 0f
                velocity?.recycle()
                velocity = null
                val moved = -root.translationY
                val away = e.actionMasked == MotionEvent.ACTION_UP &&
                    (moved > height * CLOSE_FRACTION || vy < -FLICK_PX_PER_SEC)
                if (away) slideAway(SLIDE_MS) else settle(true, SLIDE_MS)
                return true
            }
        }
        return closing
    }

    private fun slideAway(durationMs: Long) {
        root.animate().cancel()
        root.animate().translationY(-height).setDuration(durationMs)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction { gone() }
    }

    private fun gone() {
        root.visibility = View.GONE
        root.translationY = 0f
        handler.removeCallbacks(refreshTick)
        handler.removeCallbacks(autoClose)
        heldKey = null
    }

    /** Starts reading the speakers for a panel just brought in. */
    private fun opened() {
        failedRoom = null
        scroll.scrollTo(0, 0)
        if (shown == null) render()
        handler.removeCallbacks(refreshTick)
        handler.post(refreshTick)
        touched()
    }

    /** Reads the rooms and volumes in the background and shows them, unless a change came first. */
    private fun refresh() {
        val started = generation
        worker.execute {
            val snapshot = read()
            handler.post {
                if (started != generation || changing > 0 || sliding) return@post
                show(snapshot, keepVolumes = SystemClock.uptimeMillis() < holdUntil)
            }
        }
    }

    /** The rooms, volumes and the other groups' playback, or null when no speaker answers. Blocking. */
    private fun read(): Snapshot? {
        val groups = speakerIps().firstNotNullOfOrNull { ip -> runCatching { SonosApi.zoneGroups(ip) }.getOrNull() }
            ?: return null
        val followed = prefs.roomUuid
        val state = RoomGroups.state(groups, followed)
        val volumes = HashMap<String, Int>()
        for (room in state.members) runCatching { SonosApi.volume(room.ip) }.onSuccess { volumes[room.uuid] = it }
        val groupVolume = state.coordinatorIp?.takeIf { state.members.size > 1 }
            ?.let { ip -> runCatching { SonosApi.groupVolume(ip) }.getOrNull() }
        val others = HashMap<String, TransportState>()
        for (group in groups) {
            if (group.members.any { it.uuid == followed }) continue
            val coordinator = group.coordinator ?: continue
            val playback = runCatching { SonosApi.transportState(coordinator.ip) }.getOrDefault(TransportState.UNKNOWN)
            for (member in group.members) others[member.uuid] = playback
        }
        return Snapshot(state, volumes, groupVolume, others)
    }

    /** Shows [snapshot]; with [keepVolumes] the volumes on screen stay, as they were just set. */
    private fun show(snapshot: Snapshot?, keepVolumes: Boolean = false) {
        reachable = snapshot != null
        if (snapshot != null) {
            val old = shown
            shown = if (keepVolumes && old != null) {
                snapshot.copy(volumes = snapshot.volumes + old.volumes, groupVolume = old.groupVolume ?: snapshot.groupVolume)
            } else {
                snapshot
            }
        }
        render()
    }

    /**
     * What a row shows: [name] and [detail] beside a [tick], which [onTick]
     * answers when not null, and a slider for [volume] when it is known. The
     * slider calls [onStartVolume] when held and [onVolume] as it moves.
     */
    private class RowSpec(
        val key: String,
        val name: String,
        val detail: String,
        val tick: Int,
        val volume: Int?,
        val onTick: (() -> Unit)?,
        val onStartVolume: () -> Unit,
        /** False for a row that only keeps its place free. */
        val visible: Boolean = true,
        val onVolume: (Int) -> Unit,
    )

    /** A row on screen and what it shows now, which its listeners use. */
    private class Row(val view: View, var spec: RowSpec) {
        val name: TextView = view.findViewById(R.id.roomName)
        val detail: TextView = view.findViewById(R.id.roomState)
        val tick: ImageView = view.findViewById(R.id.roomTick)
        val toggle: View = view.findViewById(R.id.roomToggle)
        val slider: SeekBar = view.findViewById(R.id.roomVolume)
        val value: TextView = view.findViewById(R.id.roomVolumeValue)
    }

    private val rows = ArrayList<Row>()

    /**
     * Shows what is shown in the rows. The rows are updated where they are,
     * so a reading in the middle of a tap does not lose it; they are built
     * again only when other rooms are listed.
     */
    private fun render() {
        val noteText = when {
            prefs.roomUuid == null -> res.getString(R.string.rooms_no_room)
            !reachable -> res.getString(R.string.rooms_unreachable)
            failedRoom != null -> res.getString(R.string.rooms_change_failed, failedRoom)
            else -> null
        }
        setText(note, noteText)
        val specs = rowSpecs()
        if (specs.map { it.key } != rows.map { it.spec.key }) {
            // Not under a held slider, which would lose its touch: letting go reads the speakers again.
            if (sliding) return
            list.removeAllViews()
            rows.clear()
            for (spec in specs) {
                val row = Row(inflater.inflate(R.layout.room_row, list, false), spec)
                listen(row)
                rows += row
                list.addView(row.view)
                Scaler.apply(row.view, scale())
            }
        }
        // Nor does the group's row go from under a held slider when the group is split.
        if (sliding && rows.zip(specs).any { (row, spec) -> row.spec.visible != spec.visible }) return
        for ((row, spec) in rows.zip(specs)) bind(row, spec)
    }

    /** The rows for what is shown: the group's volume, or its empty place while the room is alone, then each room. */
    private fun rowSpecs(): List<RowSpec> {
        val snapshot = shown ?: return emptyList()
        if (prefs.roomUuid == null) return emptyList()
        val state = snapshot.state
        val specs = ArrayList<RowSpec>()
        val coordinatorIp = state.coordinatorIp
        if (state.members.size > 1 && coordinatorIp != null) {
            specs += RowSpec(
                key = GROUP_KEY,
                name = res.getString(R.string.rooms_group_volume),
                detail = state.members.joinToString(" + ") { it.name },
                tick = R.drawable.ic_volume_up,
                volume = snapshot.groupVolume,
                onTick = null,
                onStartVolume = {
                    slideStart = memberVolumes(shown).orEmpty()
                    send("snapshot") { SonosApi.snapshotGroupVolume(coordinatorIp) }
                },
            ) { volume ->
                send("group") { SonosApi.setGroupVolume(coordinatorIp, volume) }
                shown = shown?.let {
                    it.copy(groupVolume = volume, volumes = it.volumes + GroupVolume.rooms(slideStart, volume))
                }
                showVolumes()
            }
        } else if (state.rooms.size > 1) {
            // Its place is kept, so the rooms do not move when a group is made.
            specs += RowSpec(GROUP_KEY, "", "", R.drawable.ic_volume_up, null, null, {}, visible = false) {}
        }
        for (room in state.rooms) {
            val detail = when {
                room.followed -> res.getString(R.string.rooms_this_frame)
                room.inGroup -> res.getString(R.string.rooms_in_group)
                snapshot.others[room.uuid] == TransportState.PLAYING -> res.getString(R.string.rooms_playing_other)
                else -> res.getString(R.string.rooms_alone)
            }
            specs += RowSpec(
                key = room.uuid,
                name = room.name,
                detail = detail,
                tick = if (room.inGroup) R.drawable.ic_room_in else R.drawable.ic_room_out,
                volume = if (room.inGroup) snapshot.volumes[room.uuid] else null,
                onTick = if (room.followed) null else ({ toggle(room) }),
                onStartVolume = {},
            ) { volume ->
                send("room ${room.uuid}") { SonosApi.setVolume(room.ip, volume) }
                shown = shown?.let { it.copy(volumes = it.volumes + (room.uuid to volume)) }
                    ?.let { it.copy(groupVolume = memberVolumes(it)?.values?.let(GroupVolume::of) ?: it.groupVolume) }
                showVolumes()
            }
        }
        return specs
    }

    /** The volumes of the rooms in the group of [snapshot], or null when one is not known. */
    private fun memberVolumes(snapshot: Snapshot?): Map<String, Int>? {
        val members = snapshot?.state?.members ?: return null
        return members.associate { it.uuid to (snapshot.volumes[it.uuid] ?: return null) }
    }

    /** Moves the other sliders along with the one held, without waiting for the speakers. */
    private fun showVolumes() {
        val snapshot = shown ?: return
        for (row in rows) {
            val volume = if (row.spec.key == GROUP_KEY) snapshot.groupVolume else snapshot.volumes[row.spec.key]
            if (volume != null) setVolume(row, volume)
        }
    }

    /** Shows [volume] in [row], unless its slider is held. */
    private fun setVolume(row: Row, volume: Int) {
        if (row.spec.key == heldKey) return
        row.slider.progress = volume
        row.value.text = volume.toString()
    }

    /** Shows [spec] in [row]; a slider being moved keeps its place. */
    private fun bind(row: Row, spec: RowSpec) {
        row.spec = spec
        row.view.visibility = if (spec.visible) View.VISIBLE else View.INVISIBLE
        row.name.text = spec.name
        row.detail.text = spec.detail
        row.tick.setImageResource(spec.tick)
        row.toggle.isClickable = spec.onTick != null
        val shown = if (spec.volume == null) View.INVISIBLE else View.VISIBLE
        row.slider.visibility = shown
        row.value.visibility = shown
        if (spec.volume != null) setVolume(row, spec.volume)
    }

    /** Answers taps on [row]'s tick and moves of its slider, as its current spec says. */
    private fun listen(row: Row) {
        row.toggle.setOnClickListener { row.spec.onTick?.invoke() }
        row.slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) {
                heldKey = row.spec.key
                row.spec.onStartVolume()
            }

            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                row.value.text = progress.toString()
                row.spec.onVolume(progress)
            }

            override fun onStopTrackingTouch(bar: SeekBar) {
                heldKey = null
                holdUntil = SystemClock.uptimeMillis() + HOLD_MS
                // The other sliders moved along; a moment later all show what the speakers say.
                handler.postDelayed({ if (isShown && !sliding) refresh() }, HOLD_MS)
            }
        })
    }

    /** Brings [room] into the followed room's group, or takes it out; shown at once, then as the speakers have it. */
    private fun toggle(room: PanelRoom) {
        val snapshot = shown ?: return
        val join = !room.inGroup
        generation++
        changing++
        failedRoom = null
        shown = snapshot.copy(state = RoomGroups.expected(snapshot.state, room.uuid, join))
        render()
        val end = busy.begin()
        worker.execute {
            val done = try {
                // Asked again: the group's leader may have changed since the panel was read.
                val groups = speakerIps().firstNotNullOfOrNull { ip -> runCatching { SonosApi.zoneGroups(ip) }.getOrNull() }
                    ?: throw IOException("no speaker answers")
                val now = RoomGroups.state(groups, prefs.roomUuid)
                when (val change = RoomGroups.change(now, room.uuid, join)) {
                    is GroupChange.Join -> SonosApi.joinGroup(change.ip, change.coordinatorUuid)
                    is GroupChange.Leave -> SonosApi.leaveGroup(change.ip)
                    // Nothing to do is fine only when the room already is where asked.
                    null -> if (now.rooms.none { it.uuid == room.uuid && it.inGroup == join } || now.coordinatorUuid == null) {
                        throw IOException("${room.name} cannot be changed")
                    }
                }
                true
            } catch (e: Exception) {
                Log.i(TAG, "group change failed: $e")
                false
            }
            handler.post(end)
            // The speakers take a moment to report the new groups.
            Thread.sleep(SETTLE_MS)
            val after = read()
            handler.post {
                changing--
                onGroupsChanged()
                if (!done) failedRoom = room.name
                if (changing == 0) show(after, keepVolumes = sliding) else render()
            }
        }
    }

    /** Sends the volume change [action], keyed [key]: of changes coming faster than sent, only the latest is. */
    private fun send(key: String, action: () -> Unit) {
        val start = synchronized(pending) {
            val idle = pending.isEmpty()
            // To the back: what was asked for after its last value is sent before it.
            pending.remove(key)
            pending[key] = action
            idle
        }
        if (start) worker.execute { drain() }
    }

    private fun drain() {
        while (true) {
            val next = synchronized(pending) {
                val first = pending.entries.firstOrNull() ?: return
                pending.remove(first.key)
                first.value
            }
            try {
                next()
            } catch (e: Exception) {
                Log.i(TAG, "volume failed: $e")
            }
        }
    }

    private fun onSlider(e: MotionEvent): Boolean =
        (0 until list.childCount).any { hits(list.getChildAt(it).findViewById(R.id.roomVolume), e) }

    private fun hits(view: View, e: MotionEvent): Boolean {
        if (!view.isShown) return false
        val rect = Rect()
        return view.getGlobalVisibleRect(rect) && rect.contains(e.rawX.toInt(), e.rawY.toInt())
    }

    private companion object {
        const val TAG = "RoomsPanel"
        const val GROUP_KEY = "group" // the row of the group's volume
        const val REFRESH_MS = 4_000L // how often the open panel reads the speakers
        const val SHOWN_MS = 30_000L // the panel closes after this without a touch
        const val HOLD_MS = 1_500L // reads do not overwrite a volume just set for this long
        const val SETTLE_MS = 700L // wait for the speakers to report a changed group
        const val SLIDE_MS = 280L // how long the panel takes to slide in or out
        const val CLOSE_FRACTION = 0.2f // share of the height a swipe up must cross to close it
        const val FLICK_PX_PER_SEC = 1000f // a faster swipe up closes it however short
    }
}
