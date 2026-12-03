package com.example.audio

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.network.TasmotaApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class MusicSyncService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val apiClient = TasmotaApiClient()
    private val beatDetector = BeatDetector(SAMPLE_RATE_HZ, BeatDetector.MIN_COMMAND_INTERVAL_MS)
    private val requestInFlight = AtomicBoolean(false)

    private var captureJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopCaptureAndSelf()
                return START_NOT_STICKY
            }

            ACTION_START_MIC -> {
                val bulbIp = intent.getStringExtra(EXTRA_BULB_IP).orEmpty()
                if (bulbIp.isBlank()) {
                    stopCaptureAndSelf("Missing bulb IP address.")
                    return START_NOT_STICKY
                }
                if (!hasRecordAudioPermission()) {
                    stopCaptureAndSelf("Microphone permission is required for Music Sync.")
                    return START_NOT_STICKY
                }
                startForegroundForSource(AudioSyncSource.MICROPHONE)
                startMicrophoneCapture(bulbIp)
            }

            ACTION_START_PHONE_AUDIO -> {
                val bulbIp = intent.getStringExtra(EXTRA_BULB_IP).orEmpty()
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }

                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    stopCaptureAndSelf("Phone Audio capture requires Android 10 or newer.")
                    return START_NOT_STICKY
                }
                if (bulbIp.isBlank() || resultCode != Activity.RESULT_OK || resultData == null) {
                    stopCaptureAndSelf("MediaProjection consent was not granted.")
                    return START_NOT_STICKY
                }
                if (!hasRecordAudioPermission()) {
                    stopCaptureAndSelf("Audio permission is required for Phone Audio capture.")
                    return START_NOT_STICKY
                }

                // Android 14/15+ REQUIREMENT: startForeground with FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                // MUST be called BEFORE calling MediaProjectionManager.getMediaProjection().
                startForegroundForSource(AudioSyncSource.PHONE_AUDIO)
                startPhoneAudioCapture(bulbIp, resultCode, resultData)
            }

            else -> {
                stopCaptureAndSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundForSource(source: AudioSyncSource) {
        ensureNotificationChannel()
        val notification = buildNotification(source)
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            when (source) {
                AudioSyncSource.PHONE_AUDIO -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                AudioSyncSource.MICROPHONE -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                } else {
                    0
                }
            }
        } else {
            0
        }

        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
        } catch (e: SecurityException) {
            stopCaptureAndSelf("Unable to start foreground audio service: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun startMicrophoneCapture(bulbIp: String) {
        releaseAudioResources()
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            stopCaptureAndSelf("Device microphone buffer unavailable.")
            return
        }

        val bufferSize = maxOf(minBuf * 2, FRAME_SAMPLES * 4)
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        } catch (e: Exception) {
            stopCaptureAndSelf("Could not open microphone: ${e.message}")
            return
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            stopCaptureAndSelf("Failed to initialize microphone AudioRecord.")
            return
        }

        audioRecord = record
        launchAudioLoop(bulbIp, AudioSyncSource.MICROPHONE, record)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    @SuppressLint("MissingPermission")
    private fun startPhoneAudioCapture(bulbIp: String, resultCode: Int, resultData: Intent) {
        releaseAudioResources()

        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        val projection = try {
            manager?.getMediaProjection(resultCode, resultData)
        } catch (e: SecurityException) {
            stopCaptureAndSelf("MediaProjection denied by system: ${e.message}")
            return
        }

        if (projection == null) {
            stopCaptureAndSelf("Could not acquire MediaProjection session.")
            return
        }

        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                stopCaptureAndSelf()
            }
        }
        projection.registerCallback(callback, Handler(Looper.getMainLooper()))
        mediaProjection = projection
        projectionCallback = callback

        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()

        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE_HZ)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(FRAME_SAMPLES * 2)

        val record = try {
            AudioRecord.Builder()
                .setAudioFormat(audioFormat)
                .setBufferSizeInBytes(maxOf(minBuf * 2, FRAME_SAMPLES * 4))
                .setAudioPlaybackCaptureConfig(captureConfig)
                .build()
        } catch (e: Exception) {
            stopCaptureAndSelf("Could not start Phone Audio capture: ${e.message}")
            return
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            stopCaptureAndSelf("Phone Audio playback capture failed to initialize.")
            return
        }

        audioRecord = record
        launchAudioLoop(bulbIp, AudioSyncSource.PHONE_AUDIO, record)
    }

    private fun launchAudioLoop(bulbIp: String, source: AudioSyncSource, record: AudioRecord) {
        beatDetector.reset()
        requestInFlight.set(false)
        MusicSyncStateHolder.markStarted(source)

        captureJob?.cancel()
        captureJob = serviceScope.launch {
            // Prepare bulb for rapid smooth beat transitions before sending beats
            apiClient.initMusicSyncMode(bulbIp).onFailure { err ->
                MusicSyncStateHolder.reportError(err.message ?: "Bulb unreachable for Music Sync")
            }

            try {
                record.startRecording()
            } catch (e: IllegalStateException) {
                stopCaptureAndSelf("Audio recording failed to start: ${e.message}")
                return@launch
            }

            val pcmBuffer = ShortArray(FRAME_SAMPLES)
            var lastMeterUpdateMs = 0L

            while (isActive) {
                val readCount = record.read(pcmBuffer, 0, pcmBuffer.size)
                if (readCount <= 0) {
                    if (readCount == AudioRecord.ERROR_INVALID_OPERATION || readCount == AudioRecord.ERROR_DEAD_OBJECT) {
                        stopCaptureAndSelf("Audio stream ended unexpectedly.")
                        break
                    }
                    continue
                }

                val nowMs = SystemClock.elapsedRealtime()
                val sensitivity = MusicSyncStateHolder.state.value.sensitivity
                val frame = beatDetector.analyze(
                    samples = pcmBuffer,
                    sampleCount = readCount,
                    sensitivity = sensitivity,
                    nowMs = nowMs
                )

                if (frame.shouldDispatch && frame.colorHex != null && frame.dimmer != null) {
                    MusicSyncStateHolder.updateAudioFrame(
                        level = frame.normalizedLevel,
                        beatHex = frame.colorHex,
                        beatDimmer = frame.dimmer
                    )
                    lastMeterUpdateMs = nowMs

                    // Single-flight guard so slow Wi-Fi responses never queue up on the ESP8266
                    if (requestInFlight.compareAndSet(false, true)) {
                        val hex = frame.colorHex
                        val dimmer = frame.dimmer
                        serviceScope.launch {
                            try {
                                apiClient.sendMusicBeat(bulbIp, hex, dimmer).onFailure { err ->
                                    MusicSyncStateHolder.reportError(err.message ?: "Bulb beat timeout")
                                }
                            } finally {
                                requestInFlight.set(false)
                            }
                        }
                    }
                } else if (nowMs - lastMeterUpdateMs >= 45L) {
                    lastMeterUpdateMs = nowMs
                    MusicSyncStateHolder.updateAudioFrame(
                        level = frame.normalizedLevel,
                        beatHex = null,
                        beatDimmer = null
                    )
                }
            }
        }
    }

    private fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Music Sync",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Active real-time beat sync with your Tasmota bulb"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(source: AudioSyncSource): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, MusicSyncService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val sourceText = when (source) {
            AudioSyncSource.PHONE_AUDIO -> "Listening to Phone Audio"
            AudioSyncSource.MICROPHONE -> "Listening via Microphone"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("TasmotaGlow Music Sync")
            .setContentText(sourceText)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(contentPendingIntent)
            .addAction(0, "Stop", stopPendingIntent)
            .build()
    }

    private fun releaseAudioResources() {
        captureJob?.cancel()
        captureJob = null

        audioRecord?.let { rec ->
            try {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            } catch (_: Exception) {
            }
            try {
                rec.release()
            } catch (_: Exception) {
            }
        }
        audioRecord = null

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
        releaseAudioResources()
        MusicSyncStateHolder.markStopped(errorMessage)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        releaseAudioResources()
        if (MusicSyncStateHolder.state.value.isActive) {
            MusicSyncStateHolder.markStopped()
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "tasmota_music_sync_channel"
        private const val NOTIFICATION_ID = 4102
        private const val SAMPLE_RATE_HZ = 44_100
        private const val FRAME_SAMPLES = 1024

        private const val ACTION_START_MIC = "com.example.audio.ACTION_START_MIC"
        private const val ACTION_START_PHONE_AUDIO = "com.example.audio.ACTION_START_PHONE_AUDIO"
        private const val ACTION_STOP = "com.example.audio.ACTION_STOP"

        private const val EXTRA_BULB_IP = "extra_bulb_ip"
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"

        fun startMicrophone(context: Context, bulbIp: String) {
            val intent = Intent(context, MusicSyncService::class.java).apply {
                action = ACTION_START_MIC
                putExtra(EXTRA_BULB_IP, bulbIp)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startPhoneAudio(context: Context, bulbIp: String, resultCode: Int, resultData: Intent) {
            val intent = Intent(context, MusicSyncService::class.java).apply {
                action = ACTION_START_PHONE_AUDIO
                putExtra(EXTRA_BULB_IP, bulbIp)
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, MusicSyncService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
