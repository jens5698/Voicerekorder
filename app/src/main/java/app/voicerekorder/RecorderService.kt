package app.voicerekorder

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class Phase { IDLE, RECORDING, PAUSED }

data class RecorderState(
    val phase: Phase = Phase.IDLE,
    val elapsedMs: Long = 0,
    /** Lautstärkeverlauf der letzten Sekunden, je Wert 0..1. */
    val levels: List<Float> = emptyList(),
)

/** Vordergrunddienst, damit die Aufnahme bei ausgeschaltetem Bildschirm weiterläuft. */
class RecorderService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var recorder: MediaRecorder? = null
    private var ticker: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var accumulatedMs = 0L
    private var segmentStart = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start()
            ACTION_PAUSE -> pause()
            ACTION_RESUME -> resume()
            ACTION_STOP -> stopAndSave()
        }
        if (recorder == null) stopSelf()
        return START_NOT_STICKY
    }

    private fun start() {
        if (recorder != null) return
        val store = RecordingStore(this)
        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else 0
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(Phase.RECORDING), type)

            store.tempFile.delete()
            @Suppress("DEPRECATION")
            val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(this) else MediaRecorder()
            recorder = r
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(44_100)
            r.setAudioEncodingBitRate(128_000)
            r.setOutputFile(store.tempFile.path)
            r.setOnErrorListener { _, _, _ -> stopAndSave() }
            r.prepare()
            r.start()
        } catch (e: Exception) {
            Log.e(TAG, "Aufnahme konnte nicht gestartet werden", e)
            recorder?.release()
            recorder = null
            store.tempFile.delete()
            _messages.trySend(R.string.error_start)
            finish()
            return
        }
        accumulatedMs = 0
        segmentStart = SystemClock.elapsedRealtime()
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "voicerekorder:aufnahme")
            .apply { acquire(MAX_WAKE_MS) }
        _state.value = RecorderState(Phase.RECORDING)
        startTicker()
    }

    private fun pause() {
        val r = recorder ?: return
        if (_state.value.phase != Phase.RECORDING) return
        try {
            r.pause()
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Pause fehlgeschlagen", e)
            return
        }
        accumulatedMs = elapsed()
        ticker?.cancel()
        _state.update { it.copy(phase = Phase.PAUSED, elapsedMs = accumulatedMs) }
        updateNotification(Phase.PAUSED)
    }

    private fun resume() {
        val r = recorder ?: return
        if (_state.value.phase != Phase.PAUSED) return
        try {
            r.resume()
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Fortsetzen fehlgeschlagen", e)
            return
        }
        segmentStart = SystemClock.elapsedRealtime()
        _state.update { it.copy(phase = Phase.RECORDING) }
        startTicker()
        updateNotification(Phase.RECORDING)
    }

    private fun stopAndSave() {
        val r = recorder ?: return
        recorder = null
        val store = RecordingStore(this)
        val saved = try {
            r.stop()
            store.commit() != null
        } catch (e: RuntimeException) {
            // MediaRecorder.stop() wirft, wenn noch keine Audiodaten angekommen sind.
            Log.w(TAG, "Aufnahme ohne Daten beendet", e)
            false
        } finally {
            r.release()
        }
        if (!saved) {
            store.tempFile.delete()
            _messages.trySend(R.string.error_save)
        }
        finish()
    }

    private fun finish() {
        ticker?.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        _state.value = RecorderState()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopAndSave()
        scope.cancel()
        super.onDestroy()
    }

    private fun elapsed() = accumulatedMs + SystemClock.elapsedRealtime() - segmentStart

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (true) {
                delay(TICK_MS)
                val amplitude = try {
                    recorder?.maxAmplitude ?: 0
                } catch (_: RuntimeException) {
                    0
                }
                val level = kotlin.math.sqrt(amplitude / 32767f).coerceIn(0f, 1f)
                _state.update { it.copy(elapsedMs = elapsed(), levels = (it.levels + level).takeLast(MAX_LEVELS)) }
            }
        }
    }

    private fun updateNotification(phase: Phase) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(phase))
    }

    private fun notification(phase: Phase): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.channel), NotificationManager.IMPORTANCE_LOW)
        )
        val paused = phase == Phase.PAUSED
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(getString(if (paused) R.string.paused else R.string.recording))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setUsesChronometer(!paused)
            .setShowWhen(!paused)
            .setWhen(System.currentTimeMillis() - _state.value.elapsedMs)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(
                if (paused) action(R.drawable.ic_mic, R.string.resume, ACTION_RESUME)
                else action(R.drawable.ic_pause, R.string.pause, ACTION_PAUSE)
            )
            .addAction(action(R.drawable.ic_stop, R.string.stop, ACTION_STOP))
            .build()
    }

    private fun action(icon: Int, label: Int, action: String) = NotificationCompat.Action(
        icon, getString(label),
        PendingIntent.getService(this, 0, intent(this, action), PendingIntent.FLAG_IMMUTABLE)
    )

    companion object {
        private const val TAG = "RecorderService"
        private const val CHANNEL_ID = "recording"
        private const val NOTIFICATION_ID = 1
        private const val TICK_MS = 80L
        private const val MAX_LEVELS = 80
        private const val MAX_WAKE_MS = 12 * 60 * 60 * 1000L

        private const val ACTION_START = "app.voicerekorder.START"
        const val ACTION_PAUSE = "app.voicerekorder.PAUSE"
        const val ACTION_RESUME = "app.voicerekorder.RESUME"
        const val ACTION_STOP = "app.voicerekorder.STOP"

        private val _state = MutableStateFlow(RecorderState())
        val state: StateFlow<RecorderState> = _state.asStateFlow()

        private val _messages = Channel<Int>(Channel.BUFFERED)

        /** String-Ressourcen für Fehlermeldungen. */
        val messages = _messages.receiveAsFlow()

        private fun intent(context: Context, action: String) =
            Intent(context, RecorderService::class.java).setAction(action)

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, intent(context, ACTION_START))

        fun send(context: Context, action: String) {
            if (state.value.phase != Phase.IDLE) context.startService(intent(context, action))
        }
    }
}
