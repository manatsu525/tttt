package io.manatsu.mockmap

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * 用系统官方的测试 provider 注入坐标：
 * LocationManager.addTestProvider + setTestProviderEnabled + setTestProviderLocation。
 *
 * 停止时会把 provider 关掉并移除；即使进程被杀，系统也会在 binder 死亡时
 * 清理测试 provider，所以不会留下“假 GPS 一直开着”的残留。
 */
class MockService : Service() {

    companion object {
        const val ACTION_START = "io.manatsu.mockmap.action.START"
        const val ACTION_UPDATE = "io.manatsu.mockmap.action.UPDATE"
        const val ACTION_STOP = "io.manatsu.mockmap.action.STOP"
        const val EXTRA_LAT = "lat"
        const val EXTRA_LON = "lon"
        const val EXTRA_ACCURACY = "accuracy"

        private const val CHANNEL_ID = "mock_location"
        private const val NOTIFICATION_ID = 7301
        private const val REPORT_INTERVAL_MS = 1000L
        private const val TAG = "MockMap"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var providerCount: Int = 0
            private set

        @Volatile
        var lastError: String? = null
            private set

        @Volatile
        var targetLat: Double = 0.0
            private set

        @Volatile
        var targetLon: Double = 0.0
            private set

        @Volatile
        var lastInjectAt: Long = 0L
            private set

        fun start(context: Context, lat: Double, lon: Double, accuracy: Double) {
            val intent = Intent(context, MockService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_LAT, lat)
                putExtra(EXTRA_LON, lon)
                putExtra(EXTRA_ACCURACY, accuracy)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun update(context: Context, lat: Double, lon: Double) {
            if (!isRunning) return
            val intent = Intent(context, MockService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_LAT, lat)
                putExtra(EXTRA_LON, lon)
            }
            runCatching { context.startService(intent) }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, MockService::class.java))
            }
        }
    }

    private lateinit var locationManager: LocationManager
    private var executor: ScheduledExecutorService? = null
    private var tick = 0
    private val providers = listOf(
        LocationManager.GPS_PROVIDER,
        LocationManager.NETWORK_PROVIDER
    )

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val lat = intent.getDoubleExtra(EXTRA_LAT, targetLat)
                val lon = intent.getDoubleExtra(EXTRA_LON, targetLon)
                val accuracy = intent.getDoubleExtra(EXTRA_ACCURACY, 5.0)
                startForegroundCompat(lat, lon)
                begin(lat, lon, accuracy)
            }

            ACTION_UPDATE -> {
                if (!isRunning) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                targetLat = intent.getDoubleExtra(EXTRA_LAT, targetLat)
                targetLon = intent.getDoubleExtra(EXTRA_LON, targetLon)
                startForegroundCompat(targetLat, targetLon)
            }

            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun begin(lat: Double, lon: Double, accuracy: Double) {
        lastError = null
        stopMockInternal(removeNotification = false)
        try {
            providers.forEach { addProvider(it) }
            targetLat = lat
            targetLon = lon
            val exec = Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread(runnable, "mock-injector").apply { isDaemon = true }
            }
            executor = exec
            exec.scheduleWithFixedDelay({ injectOnce() }, 0L, REPORT_INTERVAL_MS, TimeUnit.MILLISECONDS)
            isRunning = true
            providerCount = providers.size
            Log.i(TAG, "mock started lat=$lat lon=$lon providers=$providerCount")
            updateNotification()
        } catch (t: Throwable) {
            lastError = t.message ?: t.javaClass.simpleName
            Log.e(TAG, "mock start failed", t)
            stopMockInternal(removeNotification = true)
            stopSelf()
        }
    }

    private fun addProvider(name: String) {
        try {
            locationManager.addTestProvider(
                name,
                false, false, false, false,
                true, true, true,
                Criteria.POWER_LOW,
                Criteria.ACCURACY_FINE
            )
        } catch (e: IllegalArgumentException) {
            // 上一次异常退出可能留下了同名测试 provider，先清掉再注册
            runCatching { locationManager.removeTestProvider(name) }
            locationManager.addTestProvider(
                name,
                false, false, false, false,
                true, true, true,
                Criteria.POWER_LOW,
                Criteria.ACCURACY_FINE
            )
        }
        locationManager.setTestProviderEnabled(name, true)
    }

    private fun injectOnce() {
        val lat = targetLat
        val lon = targetLon
        var injected = 0
        for (provider in providers) {
            try {
                val location = Location(provider).apply {
                    latitude = lat
                    longitude = lon
                    accuracy = 5f
                    altitude = 50.0
                    time = System.currentTimeMillis()
                    elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                    speed = 0f
                    bearing = 0f
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        verticalAccuracyMeters = 1f
                        speedAccuracyMetersPerSecond = 0.5f
                        bearingAccuracyDegrees = 1f
                    }
                }
                locationManager.setTestProviderLocation(provider, location)
                injected++
            } catch (t: Throwable) {
                val message = t.message ?: t.javaClass.simpleName
                if (lastError != message) {
                    Log.e(TAG, "inject into $provider failed", t)
                }
                lastError = message
            }
        }
        providerCount = injected
        if (injected > 0) {
            if (tick == 0) Log.i(TAG, "first fix injected into $injected provider(s)")
            lastInjectAt = System.currentTimeMillis()
            tick++
            if (tick % 15 == 0) updateNotification()
        }
    }

    private fun stopMockInternal(removeNotification: Boolean) {
        executor?.shutdownNow()
        executor = null
        for (provider in providers) {
            runCatching { locationManager.setTestProviderEnabled(provider, false) }
            runCatching { locationManager.removeTestProvider(provider) }
        }
        if (isRunning) Log.i(TAG, "mock stopped, providers removed")
        isRunning = false
        providerCount = 0
        if (removeNotification) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
    }

    override fun onDestroy() {
        stopMockInternal(removeNotification = false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundCompat(lat: Double, lon: Double) {
        val notification = buildNotification(lat, lon)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(lat: Double, lon: Double): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, MockService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_pin)
            .setContentTitle(getString(R.string.service_title))
            .setContentText(getString(R.string.service_text, lat, lon))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.service_stop), stop)
            .build()
    }

    private fun updateNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching {
            manager.notify(NOTIFICATION_ID, buildNotification(targetLat, targetLon))
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.service_channel),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
            enableVibration(false)
            description = getString(R.string.service_title)
        }
        manager.createNotificationChannel(channel)
    }
}
