package bg.zumbata.locationchanger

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
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import java.io.File

class MockService : Service() {

    companion object {
        const val EXTRA_INTERVAL_SEC = "interval"
        const val EXTRA_START_INDEX = "start"
        const val ACTION_STOP = "stop"
        private const val CHANNEL = "mock"
        private const val NOTIF_ID = 1

        /** Read by MainActivity to show progress. */
        @Volatile var running = false
        @Volatile var status = ""

        fun pointsFile(ctx: Context) = File(ctx.filesDir, "points.csv")
        fun loadPoints(ctx: Context): List<Point> {
            val f = pointsFile(ctx)
            val text = if (f.exists()) f.readText() else ctx.assets.open("points.csv").bufferedReader().readText()
            return parsePoints(text)
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var lm: LocationManager
    private var wakeLock: PowerManager.WakeLock? = null
    private var tone: ToneGenerator? = null
    private val providers = mutableListOf<String>()
    private var points = emptyList<Point>()
    private var index = 0
    private var intervalMs = 30_000L
    private var nextSwitchAt = 0L

    // Re-push the current fix every second: consumers treat a mock fix that stops updating as stale.
    private val tick = object : Runnable {
        override fun run() {
            if (SystemClock.elapsedRealtime() >= nextSwitchAt) {
                index = (index + 1) % points.size
                switchTo(index)
            }
            push()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        createChannel()
        val notif = buildNotification("Starting…")
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        else startForeground(NOTIF_ID, notif)

        points = loadPoints(this)
        if (points.isEmpty()) { status = "No valid points in CSV"; stopSelf(); return START_NOT_STICKY }
        intervalMs = (intent?.getIntExtra(EXTRA_INTERVAL_SEC, 30) ?: 30) * 1000L
        index = (intent?.getIntExtra(EXTRA_START_INDEX, 0) ?: 0).coerceIn(0, points.size - 1)

        lm = getSystemService(LOCATION_SERVICE) as LocationManager
        cleanup() // restart with new settings without leaking providers or the wake lock
        if (!setupProviders()) {
            status = "Not allowed. Developer options → Select mock location app → Location Changer"
            stopSelf(); return START_NOT_STICKY
        }
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LocationChanger:mock").apply { acquire() }
        tone = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, ToneGenerator.MAX_VOLUME) }.getOrNull()

        running = true
        handler.removeCallbacks(tick)
        switchTo(index)
        handler.post(tick)
        return START_NOT_STICKY
    }

    private fun switchTo(i: Int) {
        val p = points[i]
        nextSwitchAt = SystemClock.elapsedRealtime() + intervalMs
        status = "${i + 1}/${points.size}: ${p.name}\n${p.lat}, ${p.lon}"
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(status))
        // STREAM_ALARM so the beep is heard on silent/vibrate and with the screen off.
        tone?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 1500)
    }

    @Suppress("DEPRECATION")
    private fun setupProviders(): Boolean {
        val names = mutableListOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        if (Build.VERSION.SDK_INT >= 31) names += LocationManager.FUSED_PROVIDER
        for (name in names) {
            try {
                runCatching { lm.removeTestProvider(name) }
                lm.addTestProvider(name, false, false, false, false, true, true, true,
                    Criteria.POWER_LOW, Criteria.ACCURACY_FINE)
                lm.setTestProviderEnabled(name, true)
                providers += name
            } catch (e: SecurityException) {
                return false
            } catch (e: IllegalArgumentException) {
                // provider not supported on this device; skip
            }
        }
        return providers.isNotEmpty()
    }

    private fun push() {
        val p = points[index]
        for (name in providers) {
            val loc = Location(name).apply {
                latitude = p.lat; longitude = p.lon; altitude = 600.0
                accuracy = 3f; speed = 0f; bearing = 0f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                if (Build.VERSION.SDK_INT >= 26) { verticalAccuracyMeters = 3f; speedAccuracyMetersPerSecond = 0.1f; bearingAccuracyDegrees = 1f }
            }
            runCatching { lm.setTestProviderLocation(name, loc) }
        }
    }

    private fun cleanup() {
        handler.removeCallbacks(tick)
        for (name in providers) runCatching { lm.removeTestProvider(name) }
        providers.clear()
        tone?.release(); tone = null
        wakeLock?.takeIf { it.isHeld }?.release(); wakeLock = null
        running = false
    }

    override fun onDestroy() {
        if (::lm.isInitialized) cleanup()
        super.onDestroy()
    }

    private fun createChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Mock location", NotificationManager.IMPORTANCE_LOW))
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, MockService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Location Changer")
            .setContentText(text.substringBefore('\n'))
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }
}
