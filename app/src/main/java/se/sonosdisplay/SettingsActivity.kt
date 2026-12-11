package se.sonosdisplay

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.os.Build
import android.net.wifi.WifiManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import se.sonosdisplay.sonos.SonosApi
import se.sonosdisplay.sonos.SonosDiscovery
import se.sonosdisplay.sonos.TransportState
import java.io.IOException
import java.util.concurrent.Executors
import android.provider.Settings as SystemSettings

class SettingsActivity : AppCompatActivity() {

    private data class RoomRow(val uuid: String, val name: String, val ip: String, val label: String)

    private lateinit var prefs: Prefs
    private val worker = Executors.newSingleThreadExecutor()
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
        setContentView(R.layout.activity_settings)
        prefs = Prefs(this)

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

        bindSeek(R.id.intervalSeek, R.id.intervalLabel, R.string.idle_interval,
            toValue = { it + 1 }, toProgress = { it - 1 }, get = { prefs.idleIntervalMin }) { prefs.idleIntervalMin = it }
        bindSeek(R.id.graceSeek, R.id.graceLabel, R.string.pause_grace,
            toValue = { it * 5 }, toProgress = { it / 5 }, get = { prefs.pauseGraceSec }) { prefs.pauseGraceSec = it }
        bindSeek(R.id.cornerSeek, R.id.cornerLabel, R.string.corner_radius,
            toValue = { it }, toProgress = { it }, get = { prefs.cornerRadiusDp }) {
            prefs.cornerRadiusDp = it
            mask.reload()
        }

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
        super.onDestroy()
    }

    private fun bindSeek(
        seekId: Int, labelId: Int, format: Int,
        toValue: (Int) -> Int, toProgress: (Int) -> Int,
        get: () -> Int, set: (Int) -> Unit,
    ) {
        val seek = findViewById<SeekBar>(seekId)
        val label = findViewById<TextView>(labelId)
        seek.progress = toProgress(get())
        label.text = getString(format, toValue(seek.progress))
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                label.text = getString(format, toValue(progress))
                if (fromUser) set(toValue(progress))
            }
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
    }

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

    /** Blocking: discovers speakers and lists the visible rooms with their group's state. */
    private fun findRooms(): List<RoomRow> {
        val ips = LinkedHashSet<String>()
        prefs.lastSpeakerIp?.let { ips += it }
        ips += SonosDiscovery.discover(this)
        val groups = ips.firstNotNullOfOrNull { ip -> runCatching { SonosApi.zoneGroups(ip) }.getOrNull() }
            ?: return emptyList()
        val result = ArrayList<RoomRow>()
        for (group in groups) {
            val coordinator = group.coordinator ?: continue
            val state = runCatching { SonosApi.transportState(coordinator.ip) }.getOrDefault(TransportState.UNKNOWN)
            val stateText = when (state) {
                TransportState.PLAYING -> getString(R.string.state_playing)
                TransportState.PAUSED -> getString(R.string.state_paused)
                TransportState.STOPPED -> getString(R.string.state_stopped)
                else -> null
            }
            val visible = group.members.filterNot { it.invisible }.distinctBy { it.name }
            for (member in visible) {
                val others = visible.filter { it.name != member.name }.joinToString { it.name }
                val label = buildString {
                    append(member.name)
                    if (others.isNotEmpty()) append(" ").append(getString(R.string.grouped_with, others))
                    if (stateText != null) append("  ·  ").append(stateText)
                }
                result += RoomRow(member.uuid, member.name, member.ip, label)
            }
        }
        return result.sortedBy { it.name }
    }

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

    private fun updateWifiStatus() {
        val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val info = wifi.connectionInfo
        if (info == null || info.networkId == -1) {
            wifiStatus.setText(R.string.wifi_disconnected)
            return
        }
        val ssid = info.ssid.orEmpty().removeSurrounding("\"")
        val level = WifiManager.calculateSignalLevel(info.rssi, 5)
        val ip = info.ipAddress.let { "${it and 0xff}.${it shr 8 and 0xff}.${it shr 16 and 0xff}.${it shr 24 and 0xff}" }
        wifiStatus.text = getString(R.string.wifi_connected, ssid, level, ip)
    }

    /**
     * The frame has no Back or Home key, so while the system Wi-Fi screen is
     * open a floating button over it closes it again.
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

    private fun canDrawOverlays() =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || SystemSettings.canDrawOverlays(this)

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
        @Suppress("DEPRECATION") // TYPE_APPLICATION_OVERLAY needs API 26; the frame runs API 23.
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

    private fun removeBackOverlay() {
        backOverlay?.let { runCatching { windowManager.removeView(it) } }
        backOverlay = null
    }

    private fun saveFolder() {
        val folder = folderEdit.text.toString().trim()
        if (folder.isNotEmpty() && folder != prefs.coverFolder) prefs.coverFolder = folder
        updateFolderStatus()
    }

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
        folderStatus.text = if (count > 0) getString(R.string.folder_count, count) else getString(R.string.folder_empty)
    }

    private companion object {
        const val REQUEST_WIFI = 1
    }
}
