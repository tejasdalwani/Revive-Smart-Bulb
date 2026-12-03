package com.example.ambilight

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.network.TasmotaApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class ScreenAmbilightService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val apiClient = TasmotaApiClient()
    private val requestInFlight = AtomicBoolean(false)

    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var readerThread: HandlerThread? = null

    @Volatile
    private var lastDispatchMs: Long = 0L

    @Volatile
    private var lastSentHex: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopCaptureAndSelf()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val bulbIp = intent.getStringExtra(EXTRA_BULB_IP).orEmpty()
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }

                if (bulbIp.isBlank() || resultCode != Activity.RESULT_OK || resultData == null) {
                    stopCaptureAndSelf("Screen Ambilight consent was not granted.")
                    return START_NOT_STICKY
                }

                // Android 14/15+ REQUIREMENT: startForeground with FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                // MUST execute BEFORE MediaProjectionManager.getMediaProjection().
                if (!startAmbilightForeground()) {
                    return START_NOT_STICKY
                }

                startScreenCapture(bulbIp, resultCode, resultData)
            }

            else -> stopCaptureAndSelf()
        }
        return START_NOT_STICKY
    }

    private fun startAmbilightForeground(): Boolean {
        ensureNotificationChannel()
        val notification = buildNotification()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            0
        }
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            true
        } catch (e: SecurityException) {
            stopCaptureAndSelf("Unable to start Ambilight foreground service: ${e.message}")
            false
        }
    }

    private fun startScreenCapture(bulbIp: String, resultCode: Int, resultData: Intent) {
        releaseCaptureResources()
        lastDispatchMs = 0L
        lastSentHex = null
        requestInFlight.set(false)

        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        val projection = try {
            manager?.getMediaProjection(resultCode, resultData)
        } catch (e: SecurityException) {
            stopCaptureAndSelf("MediaProjection denied: ${e.message}")
            return
        }

        if (projection == null) {
            stopCaptureAndSelf("Could not start Screen Ambilight session.")
            return
        }

        // Android 14+ REQUIREMENT: Register callback BEFORE createVirtualDisplay()
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                stopCaptureAndSelf()
            }
        }
        projection.registerCallback(callback, Handler(Looper.getMainLooper()))
        mediaProjection = projection
        projectionCallback = callback

        val thread = HandlerThread("AmbilightFrameReader").apply { start() }
        readerThread = thread
        val readerHandler = Handler(thread.looper)

        val reader = ImageReader.newInstance(
            CAPTURE_WIDTH,
            CAPTURE_HEIGHT,
            PixelFormat.RGBA_8888,
            2
        )
        imageReader = reader

        AmbilightStateHolder.markStarted()
        serviceScope.launch {
            apiClient.initAmbilightMode(bulbIp).onFailure { err ->
                AmbilightStateHolder.reportError(err.message ?: "Bulb unreachable for Ambilight")
            }
        }

        reader.setOnImageAvailableListener({ r ->
            val image = try {
                r.acquireLatestImage()
            } catch (_: Exception) {
                null
            } ?: return@setOnImageAvailableListener

            try {
                val nowMs = SystemClock.elapsedRealtime()
                if (nowMs - lastDispatchMs < THROTTLE_INTERVAL_MS) {
                    return@setOnImageAvailableListener
                }

                val plane = image.planes.firstOrNull() ?: return@setOnImageAvailableListener
                val hex = ScreenColorExtractor.extractDominantVividHex(
                    rgbaBuffer = plane.buffer,
                    width = image.width,
                    height = image.height,
                    pixelStride = plane.pixelStride,
                    rowStride = plane.rowStride
                ) ?: return@setOnImageAvailableListener

                lastDispatchMs = nowMs
                AmbilightStateHolder.updateCapturedColor(hex)

                if (hex == lastSentHex) return@setOnImageAvailableListener

                if (requestInFlight.compareAndSet(false, true)) {
                    lastSentHex = hex
                    serviceScope.launch {
                        try {
                            apiClient.sendAmbilightColor(bulbIp, hex).onFailure { err ->
                                AmbilightStateHolder.reportError(err.message ?: "Ambilight sync timeout")
                            }
                        } finally {
                            requestInFlight.set(false)
                        }
                    }
                }
            } finally {
                image.close()
            }
        }, readerHandler)

        val densityDpi = resources.displayMetrics.densityDpi.coerceAtLeast(160)
        try {
            virtualDisplay = projection.createVirtualDisplay(
                "TasmotaAmbilight",
                CAPTURE_WIDTH,
                CAPTURE_HEIGHT,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                readerHandler
            )
        } catch (e: Exception) {
            stopCaptureAndSelf("Failed to create VirtualDisplay: ${e.message}")
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Screen Ambilight",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Mirrors live screen colors to your Tasmota smart bulb"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            10,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ScreenAmbilightService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            11,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("TasmotaGlow Screen Ambilight")
            .setContentText("Syncing live screen colors to your bulb")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(contentPendingIntent)
            .addAction(0, "Stop", stopPendingIntent)
            .build()
    }

    private fun releaseCaptureResources() {
        virtualDisplay?.let { vd ->
            try {
                vd.release()
            } catch (_: Exception) {
            }
        }
        virtualDisplay = null

        imageReader?.let { reader ->
            try {
                reader.setOnImageAvailableListener(null, null)
                reader.close()
            } catch (_: Exception) {
            }
        }
        imageReader = null

        readerThread?.quitSafely()
        readerThread = null

        mediaProjection?.let { proj ->
            projectionCallback?.let { cb ->
                try {
                    proj.unregisterCallback(cb)
                } catch (_: Exception) {
                }
            }
            try {
                proj.stop()
            } catch (_: Exception) {
            }
        }
        mediaProjection = null
        projectionCallback = null
    }

    private fun stopCaptureAndSelf(errorMessage: String? = null) {
        releaseCaptureResources()
        AmbilightStateHolder.markStopped(errorMessage)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        releaseCaptureResources()
        if (AmbilightStateHolder.state.value.isActive) {
            AmbilightStateHolder.markStopped()
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "tasmota_ambilight_channel"
        private const val NOTIFICATION_ID = 4103
        private const val CAPTURE_WIDTH = 64
        private const val CAPTURE_HEIGHT = 36
        const val THROTTLE_INTERVAL_MS = 275L

        private const val ACTION_START = "com.example.ambilight.ACTION_START"
        private const val ACTION_STOP = "com.example.ambilight.ACTION_STOP"
        private const val EXTRA_BULB_IP = "extra_bulb_ip"
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"

        fun start(context: Context, bulbIp: String, resultCode: Int, resultData: Intent) {
            val intent = Intent(context, ScreenAmbilightService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_BULB_IP, bulbIp)
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, ScreenAmbilightService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
