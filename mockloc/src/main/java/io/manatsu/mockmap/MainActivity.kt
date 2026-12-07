package io.manatsu.mockmap

import android.Manifest
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import io.manatsu.mockmap.databinding.ActivityMainBinding
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    companion object {
        private const val PREFS = "mockmap"

        // 湖北省妇幼保健院街道口院区（武汉市洪山区武珞路745号）WGS-84 坐标
        private const val DEFAULT_LAT = 30.530500
        private const val DEFAULT_LON = 114.346824
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var map: MapView
    private lateinit var marker: Marker

    private val prefs by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())
    private val netExecutor = Executors.newSingleThreadExecutor()

    private var lat = DEFAULT_LAT
    private var lon = DEFAULT_LON
    private var pendingStart = false
    private var shownError: String? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                if (pendingStart) {
                    pendingStart = false
                    startMocking()
                }
            } else {
                pendingStart = false
                toast(getString(R.string.perm_needed))
            }
        }

    private val ticker = object : Runnable {
        override fun run() {
            refreshUi()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lat = prefs.getString("lat", null)?.toDoubleOrNull() ?: DEFAULT_LAT
        lon = prefs.getString("lon", null)?.toDoubleOrNull() ?: DEFAULT_LON

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupMap()
        binding.searchButton.setOnClickListener { showSearchDialog() }
        binding.startButton.setOnClickListener { startMocking() }
        binding.stopButton.setOnClickListener {
            MockService.stop(this)
            toast(getString(R.string.mock_stopped))
            handler.postDelayed({ refreshUi() }, 200L)
        }
        binding.helpButton.setOnClickListener { showHelpDialog() }
        binding.cleanButton.setOnClickListener { cleanAll() }
        binding.myLocationButton.setOnClickListener { useMyLocation() }

        handleIntent(intent)
        refreshUi()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        map.onResume()
        handler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        map.onPause()
        handler.removeCallbacks(ticker)
    }

    override fun onDestroy() {
        super.onDestroy()
        netExecutor.shutdownNow()
    }

    private fun setupMap() {
        Configuration.getInstance().load(this, getSharedPreferences("osmdroid", MODE_PRIVATE))
        map = binding.map
        map.setTileSource(TileSourceFactory.MAPNIK)
        map.setMultiTouchControls(true)
        map.minZoomLevel = 3.0
        map.maxZoomLevel = 19.0
        map.controller.setZoom(16.0)
        map.controller.setCenter(GeoPoint(lat, lon))

        map.overlays.add(CopyrightOverlay(this))
        map.overlays.add(
            MapEventsOverlay(object : MapEventsReceiver {
                override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                    setPoint(p.latitude, p.longitude)
                    return true
                }

                override fun longPressHelper(p: GeoPoint): Boolean {
                    setPoint(p.latitude, p.longitude)
                    return true
                }
            })
        )

        marker = Marker(map).apply {
            icon = ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_pin)?.mutate()?.apply {
                setTint(ContextCompat.getColor(this@MainActivity, R.color.brand))
            }
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            position = GeoPoint(lat, lon)
            title = "模拟位置"
            snippet = formatCoord(lat, lon)
        }
        map.overlays.add(marker)
        binding.coordText.text = formatCoord(lat, lon)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        if (intent.getBooleanExtra("stop", false)) {
            MockService.stop(this)
            handler.postDelayed({ refreshUi() }, 200L)
            return
        }
        val intentLat = doubleExtra(intent, "lat")
        val intentLon = doubleExtra(intent, "lon")
        if (intentLat.isNaN() || intentLon.isNaN()) return
        if (intentLat !in -90.0..90.0 || intentLon !in -180.0..180.0) return
        setPoint(intentLat, intentLon, zoom = true)
        if (intent.getBooleanExtra("start", false)) {
            startMocking()
        }
    }

    /** 同时接受 `am start --ed lat 1.0` 和 `--es lat 1.0`，方便脚本调用。 */
    private fun doubleExtra(intent: Intent, key: String): Double {
        intent.getStringExtra(key)?.trim()?.toDoubleOrNull()?.let { return it }
        return intent.getDoubleExtra(key, Double.NaN)
    }

    private fun setPoint(newLat: Double, newLon: Double, zoom: Boolean = false) {
        if (newLat !in -90.0..90.0 || newLon !in -180.0..180.0) return
        lat = newLat
        lon = newLon
        marker.position = GeoPoint(lat, lon)
        marker.snippet = formatCoord(lat, lon)
        binding.coordText.text = formatCoord(lat, lon)
        prefs.edit()
            .putString("lat", lat.toString())
            .putString("lon", lon.toString())
            .apply()
        if (zoom) {
            map.controller.animateTo(GeoPoint(lat, lon))
            map.controller.setZoom(16.0)
        }
        map.invalidate()
        if (MockService.isRunning) {
            MockService.update(this, lat, lon)
        }
    }

    private fun startMocking() {
        if (!hasLocationPermission()) {
            pendingStart = true
            requestPermissions()
            return
        }
        if (!isMockLocationAllowed()) {
            toast(getString(R.string.not_mock_app))
            showHelpDialog()
            return
        }
        MockService.start(this, lat, lon, 5.0)
        toast(getString(R.string.mock_started))
        handler.postDelayed({ refreshUi() }, 300L)
    }

    private fun refreshUi() {
        val running = MockService.isRunning
        binding.coordText.text = formatCoord(lat, lon)
        binding.startButton.isEnabled = !running
        binding.stopButton.isEnabled = running
        val error = MockService.lastError
        binding.statusText.text = when {
            error != null -> "模拟失败：$error"
            running -> getString(R.string.status_running, MockService.providerCount)
            !isMockLocationAllowed() -> getString(R.string.status_need_auth)
            else -> getString(R.string.status_idle)
        }
        val color = when {
            running -> R.color.ok
            error != null || !isMockLocationAllowed() -> R.color.warn
            else -> R.color.muted
        }
        binding.statusText.setTextColor(ContextCompat.getColor(this, color))
        if (error != null && error != shownError) {
            shownError = error
            toast("模拟失败：$error")
        }
        if (error == null) shownError = null
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

    private fun requestPermissions() {
        val permissions = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions += Manifest.permission.POST_NOTIFICATIONS
        }
        permissionLauncher.launch(permissions.toTypedArray())
    }

    private fun isMockLocationAllowed(): Boolean {
        val appOps = getSystemService(AppOpsManager::class.java) ?: return false
        val op = "android:mock_location"
        val mode = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(op, Process.myUid(), packageName)
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(op, Process.myUid(), packageName)
            }
        } catch (t: Throwable) {
            return false
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun showHelpDialog() {
        val allowed = isMockLocationAllowed()
        val devEnabled = runCatching {
            Settings.Global.getInt(
                contentResolver,
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
                0
            ) == 1
        }.getOrDefault(false)
        val message = buildString {
            append(getString(R.string.dialog_help_body))
            append("\n\n当前状态：模拟位置")
            append(if (allowed) "已授权 ✓" else "未授权 ✗")
            append("；开发者选项")
            append(if (devEnabled) "已开启" else "未开启")
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_help_title)
            .setMessage(message)
            .setPositiveButton(R.string.copy_commands) { _, _ -> copyCommands() }
            .setNeutralButton(R.string.recheck) { _, _ ->
                refreshUi()
                toast(if (isMockLocationAllowed()) "已授权，可以开始模拟" else "仍未授权")
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun copyCommands() {
        val commands = """
            adb shell appops set $packageName android:mock_location allow
            adb shell pm grant $packageName android.permission.ACCESS_FINE_LOCATION
        """.trimIndent()
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("adb", commands))
        toast(getString(R.string.copied))
    }

    private fun showSearchDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_search, null)
        val input = view.findViewById<TextInputEditText>(R.id.queryInput)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.search_title)
            .setView(view)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.search_action, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val query = input.text?.toString()?.trim().orEmpty()
                if (query.isEmpty()) {
                    input.error = getString(R.string.search_empty)
                    return@setOnClickListener
                }
                val direct = parseLatLon(query)
                if (direct != null) {
                    dialog.dismiss()
                    setPoint(direct.first, direct.second, zoom = true)
                } else {
                    searchPlace(query, dialog, input)
                }
            }
        }
        dialog.show()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }

    private fun searchPlace(query: String, dialog: AlertDialog, input: TextInputEditText) {
        if (netExecutor.isShutdown) return
        input.isEnabled = false
        netExecutor.execute {
            val outcome = runCatching { Nominatim.search(query) }
            runOnUiThread {
                input.isEnabled = true
                val places = outcome.getOrNull().orEmpty()
                if (outcome.isFailure || places.isEmpty()) {
                    input.error = getString(
                        if (outcome.isFailure) R.string.search_failed else R.string.search_none
                    )
                    return@runOnUiThread
                }
                dialog.dismiss()
                val labels = places.map { it.name }.toTypedArray()
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.pick_place)
                    .setItems(labels) { _, which ->
                        val place = places[which]
                        setPoint(place.lat, place.lon, zoom = true)
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
        }
    }

    private fun parseLatLon(text: String): Pair<Double, Double>? {
        val match = Regex("""^\s*(-?\d{1,3}(?:\.\d+)?)\s*[,，]\s*(-?\d{1,3}(?:\.\d+)?)\s*$""")
            .find(text) ?: return null
        val first = match.groupValues[1].toDoubleOrNull() ?: return null
        val second = match.groupValues[2].toDoubleOrNull() ?: return null
        if (first !in -90.0..90.0 || second !in -180.0..180.0) return null
        return first to second
    }

    @SuppressLint("MissingPermission")
    private fun useMyLocation() {
        if (!hasLocationPermission()) {
            pendingStart = false
            requestPermissions()
            return
        }
        val manager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val location = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        ).mapNotNull { provider ->
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.time }
        if (location == null) {
            toast(getString(R.string.loc_unavailable))
            return
        }
        setPoint(location.latitude, location.longitude, zoom = true)
    }

    /**
     * 停止注入 + 删掉瓦片缓存和全部 SharedPreferences。
     * 这些都位于 /data/data/<包名>，卸载时系统本来就会删除；这里是让用户能手动立即清干净。
     */
    private fun cleanAll() {
        MockService.stop(this)
        File(filesDir, "osmdroid").deleteRecursively()
        File(cacheDir, "osmdroid").deleteRecursively()
        prefs.edit().clear().commit()
        getSharedPreferences("osmdroid", MODE_PRIVATE).edit().clear().commit()
        runCatching { map.tileProvider.clearTileCache() }
        toast(getString(R.string.cleaned))
        handler.postDelayed({ refreshUi() }, 200L)
    }

    private fun formatCoord(lat: Double, lon: Double): String =
        String.format(Locale.US, "%.5f, %.5f", lat, lon)

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }
}
