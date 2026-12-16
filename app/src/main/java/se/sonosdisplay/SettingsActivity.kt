package se.sonosdisplay

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import se.sonosdisplay.sonos.RoomFinder
import se.sonosdisplay.sonos.TransportState
import se.sonosdisplay.web.WebServer
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.reflect.KMutableProperty0
import android.provider.Settings as SystemSettings

/**
 * Settings: the Sonos room to follow, Wi-Fi, the idle cover source and
 * interval, and display options. Changes are saved as they are made.
 */
class SettingsActivity : AppCompatActivity() {

    /** A room in the room list, with its label text. */
    private data class RoomRow(val uuid: String, val name: String, val ip: String, val label: String)

    private lateinit var prefs: Prefs
    private val worker = Executors.newSingleThreadExecutor()
    /** Checks for and downloads updates, apart from the room search. */
    private val updateWorker = Executors.newSingleThreadExecutor()
    private lateinit var mask: ScreenMaskView
    private lateinit var roomStatus: TextView
    private lateinit var roomGroup: RadioGroup
    private lateinit var searchButton: Button
    private lateinit var wifiStatus: TextView
    private lateinit var folderEdit: EditText
    private lateinit var folderStatus: TextView
    private var rows: List<RoomRow> = emptyList()
    private var backOverlay: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        requestedOrientation = prefs.screenOrientation
        setContentView(R.layout.activity_settings)
        fitColumns()

        mask = findViewById(R.id.mask)
        roomStatus = findViewById(R.id.roomStatus)
        roomGroup = findViewById(R.id.roomGroup)
        searchButton = findViewById(R.id.searchButton)
        wifiStatus = findViewById(R.id.wifiStatus)
        folderEdit = findViewById(R.id.folderEdit)
        folderStatus = findViewById(R.id.folderStatus)

        findViewById<View>(R.id.doneButton).setOnClickListener { finish() }
        searchButton.setOnClickListener { searchRooms() }
        findViewById<View>(R.id.wifiButton).setOnClickListener { openWifiSettings() }
        roomGroup.setOnCheckedChangeListener { group, checkedId ->
            val uuid = group.findViewById<View>(checkedId)?.tag as? String ?: return@setOnCheckedChangeListener
            val row = rows.firstOrNull { it.uuid == uuid } ?: return@setOnCheckedChangeListener
            prefs.roomUuid = row.uuid
            prefs.roomName = row.name
            prefs.lastSpeakerIp = row.ip
        }

        bindCheck(R.id.albumsLibrary, prefs::albumsLibrary)
        bindCheck(R.id.albumsFavorites, prefs::albumsFavorites)
        bindCheck(R.id.albumsPlaylists, prefs::albumsPlaylists)
        bindCheck(R.id.albumsStations, prefs::albumsStations)

        val sourceGroup = findViewById<RadioGroup>(R.id.sourceGroup)
        sourceGroup.check(if (prefs.useCoverFolder) R.id.sourceFolder else R.id.sourceLibrary)
        folderEdit.isEnabled = prefs.useCoverFolder
        sourceGroup.setOnCheckedChangeListener { _, checkedId ->
            prefs.useCoverFolder = checkedId == R.id.sourceFolder
            folderEdit.isEnabled = prefs.useCoverFolder
            updateFolderStatus()
        }

        folderEdit.setText(prefs.coverFolder)
        folderEdit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) saveFolder()
            false
        }

        val orientationGroup = findViewById<RadioGroup>(R.id.orientationGroup)
        orientationGroup.check(if (prefs.portrait) R.id.orientationPortrait else R.id.orientationLandscape)
        orientationGroup.setOnCheckedChangeListener { _, checkedId ->
            prefs.portrait = checkedId == R.id.orientationPortrait
            requestedOrientation = prefs.screenOrientation
        }
        val upsideDown = findViewById<CheckBox>(R.id.upsideDown)
        upsideDown.isChecked = prefs.upsideDown
        upsideDown.setOnCheckedChangeListener { _, checked ->
            prefs.upsideDown = checked
            requestedOrientation = prefs.screenOrientation
        }

        bindSeek(R.id.intervalSeek, R.id.intervalLabel, { getString(R.string.idle_interval, it) },
            toValue = { it + 1 }, toProgress = { it - 1 }, get = { prefs.idleIntervalMin }) { prefs.idleIntervalMin = it }
        bindSeek(R.id.darkenSeek, R.id.darkenLabel, { getString(R.string.idle_darken, "$it %") },
            toValue = { it * 5 }, toProgress = { it / 5 }, get = { prefs.idleDarkenPct }) { prefs.idleDarkenPct = it }
        bindCheck(R.id.showClock, prefs::showClock)
        bindCheck(R.id.clockWhilePlaying, prefs::clockWhilePlaying)
        val sizeGroup = findViewById<RadioGroup>(R.id.clockSizeGroup)
        sizeGroup.check(if (prefs.clockInCorner) R.id.clockCorner else R.id.clockLarge)
        sizeGroup.setOnCheckedChangeListener { _, checkedId -> prefs.clockInCorner = checkedId == R.id.clockCorner }
        // In the order of the Prefs.CLOCK_* values.
        val styleIds = listOf(R.id.clockNixie, R.id.clockThin, R.id.clockLed, R.id.clockFlip, R.id.clockPlain)
        val styleGroup = findViewById<RadioGroup>(R.id.clockStyleGroup)
        styleGroup.check(styleIds[prefs.clockStyle.coerceIn(styleIds.indices)])
        styleGroup.setOnCheckedChangeListener { _, checkedId -> prefs.clockStyle = styleIds.indexOf(checkedId) }
        bindSeek(R.id.brightnessSeek, R.id.brightnessLabel,
            { if (it == 0) getString(R.string.brightness_system) else getString(R.string.brightness, "$it %") },
            toValue = { it * 5 }, toProgress = { it / 5 }, get = { prefs.brightnessPct }) {
            prefs.brightnessPct = it
            applyBrightness()
        }
        applyBrightness()
        bindSeek(R.id.graceSeek, R.id.graceLabel, { getString(R.string.pause_grace, it) },
            toValue = { it * 5 }, toProgress = { it / 5 }, get = { prefs.pauseGraceSec }) { prefs.pauseGraceSec = it }
        val controlsIds = listOf(R.id.controlsOff, R.id.controlsTap, R.id.controlsAlways)
        val controlsGroup = findViewById<RadioGroup>(R.id.controlsGroup)
        controlsGroup.check(controlsIds[prefs.playControls.coerceIn(controlsIds.indices)])
        controlsGroup.setOnCheckedChangeListener { _, checkedId -> prefs.playControls = controlsIds.indexOf(checkedId) }
        bindSeek(R.id.cornerSeek, R.id.cornerLabel, { getString(R.string.corner_radius, it) },
            toValue = { it }, toProgress = { it }, get = { prefs.cornerRadiusDp }) {
            prefs.cornerRadiusDp = it
            mask.reload()
        }
        bindOffHours()
        val web = findViewById<CheckBox>(R.id.webSettings)
        web.isChecked = prefs.webSettings
        web.setOnCheckedChangeListener { _, checked ->
            prefs.webSettings = checked
            updateWebStatus(WifiStatus.read(this))
        }
        bindUpdates()

        bindReboot()
        searchRooms()
    }

    override fun onResume() {
        super.onResume()
        removeBackOverlay()
        updateWifiStatus()
        updateFolderStatus()
    }

    override fun onPause() {
        saveFolder()
        super.onPause()
    }

    override fun onDestroy() {
        removeBackOverlay()
        worker.shutdownNow()
        updateWorker.shutdownNow()
        super.onDestroy()
    }

    /** Side by side on wide screens, one column below the other on narrow ones. */
    private fun fitColumns() {
        val widthDp = resources.configuration.screenWidthDp
        val wide = widthDp >= WIDE_DP
        val density = resources.displayMetrics.density
        val start = ((if (wide) 96 else 32) * density).toInt()
        val end = ((if (wide) 48 else 32) * density).toInt()
        val header = findViewById<View>(R.id.header)
        header.setPaddingRelative(start, header.paddingTop, end, header.paddingBottom)
        val columns = findViewById<LinearLayout>(R.id.columns)
        columns.setPaddingRelative(start, columns.paddingTop, end, columns.paddingBottom)
        if (wide) return
        columns.orientation = LinearLayout.VERTICAL
        for (id in intArrayOf(R.id.leftColumn, R.id.rightColumn)) {
            val column = findViewById<View>(id)
            column.layoutParams = (column.layoutParams as LinearLayout.LayoutParams).apply {
                width = LinearLayout.LayoutParams.MATCH_PARENT
                weight = 0f
                marginEnd = 0
            }
        }
    }

    /**
     * The restart button: restarts the frame as root at once, without the
     * confirmation of the power button's menu. Frames that give apps no
     * root access say so.
     */
    private fun bindReboot() {
        val button = findViewById<Button>(R.id.rebootButton)
        val status = findViewById<TextView>(R.id.rebootStatus)
        button.setOnClickListener {
            button.isEnabled = false
            status.setText(R.string.rebooting)
            worker.execute {
                val ok = Reboot.now()
                runOnUiThread {
                    if (isDestroyed || ok) return@runOnUiThread
                    button.isEnabled = true
                    status.setText(R.string.reboot_failed)
                }
            }
        }
    }

    /** Shows the settings screen at the chosen brightness. */
    private fun applyBrightness() {
        window.attributes = window.attributes.apply { screenBrightness = prefs.windowBrightness }
    }

    /**
     * The update button: checks GitHub for a newer release, then downloads
     * and checks it, and opens Android's installer, which asks to confirm.
     */
    private fun bindUpdates() {
        val updater = Updater(this)
        val status = findViewById<TextView>(R.id.updateStatus)
        val button = findViewById<Button>(R.id.updateButton)
        status.text = getString(R.string.update_version, updater.currentVersion)
        findViewById<TextView>(R.id.versionLabel).text = getString(R.string.update_version, updater.currentVersion)
        updateWorker.execute { updater.cleanUp() }
        var found: Release? = null
        fun later(action: () -> Unit) = runOnUiThread { if (!isDestroyed) action() }
        fun failed(e: Exception) = later {
            status.text = getString(R.string.update_failed, e.message ?: e.javaClass.simpleName)
            button.isEnabled = true
        }
        button.setOnClickListener {
            button.isEnabled = false
            val release = found
            if (release == null) {
                status.setText(R.string.update_checking)
                updateWorker.execute {
                    try {
                        val latest = updater.latest()
                        later {
                            button.isEnabled = true
                            if (Updater.isNewer(latest.version, updater.currentVersion)) {
                                found = latest
                                status.text = getString(R.string.update_available, latest.version, updater.currentVersion)
                                button.text = getString(R.string.update_install, latest.version)
                            } else {
                                status.text = getString(R.string.update_latest, updater.currentVersion)
                            }
                        }
                    } catch (e: Exception) {
                        failed(e)
                    }
                }
            } else {
                updateWorker.execute {
                    try {
                        val apk = updater.download(release) { percent ->
                            later { status.text = getString(R.string.update_downloading, release.version, percent) }
                        }
                        later {
                            button.isEnabled = true
                            try {
                                updater.install(apk)
                                status.setText(R.string.update_confirm)
                            } catch (e: Exception) {
                                // E.g. no installer, or not allowed to open it.
                                status.text = getString(R.string.update_failed, e.message ?: e.javaClass.simpleName)
                            }
                        }
                    } catch (e: Exception) {
                        failed(e)
                    }
                }
            }
        }
    }

    /** Off hours switch and its start and end times, in quarter hours. */
    private fun bindOffHours() {
        val box = findViewById<CheckBox>(R.id.offHours)
        val seeks = listOf(findViewById<SeekBar>(R.id.offStartSeek), findViewById<SeekBar>(R.id.offEndSeek))
        box.isChecked = prefs.offHours
        seeks.forEach { it.isEnabled = prefs.offHours }
        box.setOnCheckedChangeListener { _, checked ->
            prefs.offHours = checked
            seeks.forEach { it.isEnabled = checked }
        }
        fun clock(min: Int) = String.format(Locale.ROOT, "%02d:%02d", min / 60, min % 60)
        bindSeek(R.id.offStartSeek, R.id.offStartLabel, { getString(R.string.off_from, clock(it)) },
            toValue = { it * 15 }, toProgress = { it / 15 }, get = { prefs.offStartMin }) { prefs.offStartMin = it }
        bindSeek(R.id.offEndSeek, R.id.offEndLabel, { getString(R.string.off_until, clock(it)) },
            toValue = { it * 15 }, toProgress = { it / 15 }, get = { prefs.offEndMin }) { prefs.offEndMin = it }
    }

    /** Binds a seek bar and its [label] text to a setting; [toValue] and [toProgress] convert between them. */
    private fun bindSeek(
        seekId: Int, labelId: Int, label: (Int) -> String,
        toValue: (Int) -> Int, toProgress: (Int) -> Int,
        get: () -> Int, set: (Int) -> Unit,
    ) {
        val seek = findViewById<SeekBar>(seekId)
        val labelView = findViewById<TextView>(labelId)
        seek.progress = toProgress(get())
        labelView.text = label(toValue(seek.progress))
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                labelView.text = label(toValue(progress))
                if (fromUser) set(toValue(progress))
            }
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
    }

    /** Searches for rooms in the background and lists them. */
    private fun searchRooms() {
        roomStatus.setText(R.string.searching)
        searchButton.isEnabled = false
        worker.execute {
            val found = try {
                findRooms()
            } catch (e: IOException) {
                emptyList()
            }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                searchButton.isEnabled = true
                showRooms(found)
            }
        }
    }

    /** Blocking: lists the visible rooms, labelled with their group and its state. */
    private fun findRooms(): List<RoomRow> = RoomFinder.find(this, prefs.lastSpeakerIp).map { room ->
        val stateText = when (room.state) {
            TransportState.PLAYING -> getString(R.string.state_playing)
            TransportState.PAUSED -> getString(R.string.state_paused)
            TransportState.STOPPED -> getString(R.string.state_stopped)
            else -> null
        }
        val label = buildString {
            append(room.name)
            if (room.groupedWith.isNotEmpty()) append(" ").append(getString(R.string.grouped_with, room.groupedWith.joinToString()))
            if (stateText != null) append("  ·  ").append(stateText)
        }
        RoomRow(room.uuid, room.name, room.ip, label)
    }

    /** Fills the room list and checks the selected room. */
    private fun showRooms(found: List<RoomRow>) {
        rows = found
        roomGroup.removeAllViews()
        if (found.isEmpty()) {
            roomStatus.setText(R.string.no_speakers)
            return
        }
        roomStatus.setText(R.string.select_room)
        val selected = prefs.roomUuid
        for (row in found) {
            val button = RadioButton(this).apply {
                id = View.generateViewId()
                tag = row.uuid
                text = row.label
                textSize = 20f
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                setPadding(paddingLeft + 8, 14, 0, 14)
            }
            roomGroup.addView(button)
            if (row.uuid == selected) roomGroup.check(button.id)
        }
    }

    /** Shows the network name, signal level and IP address. */
    private fun updateWifiStatus() {
        val wifi = WifiStatus.read(this)
        wifiStatus.text = if (wifi == null) {
            getString(R.string.wifi_disconnected)
        } else {
            getString(R.string.wifi_connected, wifi.ssid, wifi.level, wifi.ip)
        }
        updateWebStatus(wifi)
    }

    /** Shows the web settings address, or why there is none. */
    private fun updateWebStatus(wifi: WifiStatus?) {
        findViewById<TextView>(R.id.webStatus).text = when {
            !prefs.webSettings -> getString(R.string.web_off)
            wifi == null -> getString(R.string.web_no_wifi)
            else -> getString(R.string.web_on, "http://${wifi.ip}:${WebServer.PORT}")
        }
    }

    /**
     * Opens the system Wi-Fi settings with a floating button over them that
     * closes them again. Needs the "display over other apps" permission.
     */
    private fun openWifiSettings() {
        if (!canDrawOverlays()) {
            wifiStatus.setText(R.string.wifi_no_overlay)
            return
        }
        try {
            startActivityForResult(Intent(SystemSettings.ACTION_WIFI_SETTINGS), REQUEST_WIFI)
        } catch (e: ActivityNotFoundException) {
            wifiStatus.text = e.message
            return
        }
        showBackOverlay()
    }

    /** True when the app may show windows over other apps. */
    private fun canDrawOverlays() = SystemSettings.canDrawOverlays(this)

    /** Adds the floating "Back to Sonos Display" button in the bottom-right corner. */
    private fun showBackOverlay() {
        removeBackOverlay()
        val button = Button(this).apply {
            setText(R.string.back_to_app)
            textSize = 20f
            setTextColor(ContextCompat.getColor(context, android.R.color.black))
            setBackgroundColor(ContextCompat.getColor(context, R.color.nixie_orange))
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad * 2, pad, pad * 2, pad)
            setOnClickListener {
                removeBackOverlay()
                finishActivity(REQUEST_WIFI)
            }
        }
        @Suppress("DEPRECATION") // TYPE_PHONE: the overlay window type before API 26
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val margin = (32 * resources.displayMetrics.density).toInt()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            x = margin
            y = margin
        }
        windowManager.addView(button, params)
        backOverlay = button
    }

    /** Removes the floating back button, if shown. */
    private fun removeBackOverlay() {
        backOverlay?.let { runCatching { windowManager.removeView(it) } }
        backOverlay = null
    }

    /** Saves the entered cover folder. */
    private fun saveFolder() {
        val folder = folderEdit.text.toString().trim()
        if (folder.isNotEmpty() && folder != prefs.coverFolder) prefs.coverFolder = folder
        updateFolderStatus()
    }

    /** Shows whether the cover folder is used, readable and how many images it has. */
    private fun updateFolderStatus() {
        if (!prefs.useCoverFolder) {
            folderStatus.setText(R.string.folder_unused)
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            folderStatus.setText(R.string.folder_no_permission)
            return
        }
        val count = IdleCovers(prefs) { emptyList() }.folderImages().size
        folderStatus.text = if (count > 0) resources.getQuantityString(R.plurals.folder_count, count, count) else getString(R.string.folder_empty)
    }

    private companion object {
        const val REQUEST_WIFI = 1 // request code of the system Wi-Fi screen
        const val WIDE_DP = 900 // minimum width for two columns
    }

    /** Shows the setting [pref] in the checkbox [id] and saves it when changed. */
    private fun bindCheck(id: Int, pref: KMutableProperty0<Boolean>) {
        val box = findViewById<CheckBox>(id)
        box.isChecked = pref.get()
        box.setOnCheckedChangeListener { _, checked -> pref.set(checked) }
    }
}
