package com.shounak.localmeshai.services

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.shounak.localmeshai.MainActivity
import com.shounak.localmeshai.R
import com.shounak.localmeshai.ai.ModelLoadState
import com.shounak.localmeshai.ai.image.OnnxImageGenerator
import com.shounak.localmeshai.ai.image.StableDiffusionEngine
import com.shounak.localmeshai.ai.image.bonsai.BonsaiImageGenerator
import com.shounak.localmeshai.models.state.ImageGenerationState
import com.shounak.localmeshai.utils.ModelRuntimeCoordinator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class ModelExecutionNotificationState(
    val active: Boolean,
    val title: String,
    val detail: String
)

internal fun resolveModelExecutionNotificationState(
    enabled: Boolean,
    modelName: String,
    isInitializing: Boolean,
    isGenerating: Boolean,
    isStopping: Boolean,
    isRuntimeBusy: Boolean,
    modelLoadState: ModelLoadState,
    imageState: ImageGenerationState
): ModelExecutionNotificationState {
    if (!enabled) {
        return ModelExecutionNotificationState(active = false, title = "", detail = "")
    }
    val safeName = modelName.trim().ifBlank { "Solus model" }
    return when {
        imageState.isActive -> {
            val detail = imageState.statusText?.takeIf { it.isNotBlank() } ?: "Running image model…"
            ModelExecutionNotificationState(
                active = true,
                title = "Solus running in background",
                detail = detail
            )
        }
        isStopping -> ModelExecutionNotificationState(
            active = true,
            title = "Stopping $safeName",
            detail = "Finishing safely…"
        )
        isInitializing || modelLoadState is ModelLoadState.Loading -> {
            val detail = when (modelLoadState) {
                is ModelLoadState.Loading -> "Loading $safeName — ${modelLoadState.stage}…"
                else -> "Loading $safeName…"
            }
            ModelExecutionNotificationState(
                active = true,
                title = "Solus running in background",
                detail = detail
            )
        }
        isGenerating -> ModelExecutionNotificationState(
            active = true,
            title = "Solus running in background",
            detail = "Generating answer with $safeName…"
        )
        isRuntimeBusy -> ModelExecutionNotificationState(
            active = true,
            title = "Solus running in background",
            detail = "Preparing $safeName…"
        )
        else -> ModelExecutionNotificationState(active = false, title = "", detail = "")
    }
}

/**
 * Coordinates the optional foreground service that keeps model loading, preparing,
 * and answer/image generation alive when the user switches away from Solus.
 *
 * Uses `foregroundServiceType="dataSync"` (already declared in AndroidManifest.xml)
 * with zero extra restricted permissions for full Play Store compliance.
 */
object ModelExecutionController {
    private const val TAG = "ModelExecutionController"
    private val _isServiceRunning = MutableStateFlow(false)
    val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

    @Volatile private var stopHandler: (() -> Unit)? = null
    @Volatile private var lastDispatchedActive = false
    @Volatile private var lastDispatchedTitle = ""
    @Volatile private var lastDispatchedDetail = ""
    @Volatile private var lastUpdateMs = 0L

    fun setStopHandler(handler: (() -> Unit)?) {
        stopHandler = handler
    }

    internal fun invokeStop(context: Context) {
        try {
            stopHandler?.invoke()
        } catch (t: Throwable) {
            Log.w(TAG, "Stop handler threw: ${t.message}")
        }
        try {
            ModelRuntimeCoordinator.requestActiveStop()
        } catch (_: Throwable) {
        }
        try {
            OnnxImageGenerator.getInstance(context.applicationContext).cancelActive()
        } catch (_: Throwable) {
        }
        try {
            BonsaiImageGenerator.getInstance(context.applicationContext).cancelActive()
        } catch (_: Throwable) {
        }
        try {
            StableDiffusionEngine.getInstance(context.applicationContext).cancelGeneration()
        } catch (_: Throwable) {
        }
    }

    internal fun setRunning(running: Boolean) {
        _isServiceRunning.value = running
        if (!running) {
            lastDispatchedActive = false
            lastDispatchedTitle = ""
            lastDispatchedDetail = ""
        }
    }

    fun sync(context: Context, enabled: Boolean, active: Boolean, title: String, detail: String) {
        val appContext = context.applicationContext ?: context
        if (!enabled || !active) {
            if (lastDispatchedActive || _isServiceRunning.value) {
                stopAll(appContext)
            }
            return
        }

        val now = SystemClock.elapsedRealtime()
        val unchanged = lastDispatchedActive && title == lastDispatchedTitle && detail == lastDispatchedDetail
        if (unchanged) return
        if (lastDispatchedActive && _isServiceRunning.value && (now - lastUpdateMs) < 900L) {
            return
        }

        lastDispatchedActive = true
        lastDispatchedTitle = title
        lastDispatchedDetail = detail
        lastUpdateMs = now

        val intent = Intent(appContext, ModelExecutionService::class.java).apply {
            action = ModelExecutionService.ACTION_START_OR_UPDATE
            putExtra(ModelExecutionService.EXTRA_TITLE, title)
            putExtra(ModelExecutionService.EXTRA_DETAIL, detail)
        }
        try {
            if (_isServiceRunning.value) {
                appContext.startService(intent)
            } else {
                ContextCompat.startForegroundService(appContext, intent)
            }
        } catch (t: Throwable) {
            // Android 12+ may throw ForegroundServiceStartNotAllowedException if the app
            // was toggled on while already restricted in background; fail safely without crashing.
            Log.w(TAG, "Unable to promote ModelExecutionService to foreground: ${t.message}")
            lastDispatchedActive = false
        }
    }

    fun stopAll(context: Context) {
        val appContext = context.applicationContext ?: context
        lastDispatchedActive = false
        lastDispatchedTitle = ""
        lastDispatchedDetail = ""
        try {
            appContext.stopService(Intent(appContext, ModelExecutionService::class.java))
        } catch (_: Throwable) {
        }
        _isServiceRunning.value = false
    }
}

class ModelExecutionService : Service() {
    companion object {
        private const val TAG = "ModelExecutionService"
        const val ACTION_START_OR_UPDATE = "com.shounak.localmeshai.action.MODEL_EXEC_START_OR_UPDATE"
        const val ACTION_STOP = "com.shounak.localmeshai.action.MODEL_EXEC_STOP"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_DETAIL = "extra_detail"
        private const val CHANNEL_ID = "model_execution_channel"
        private const val NOTIFICATION_ID = 4301
        private const val WAKE_LOCK_TIMEOUT_MS = 3L * 60L * 60L * 1000L
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var notificationManager: NotificationManager

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            ModelExecutionController.invokeStop(applicationContext)
            stopForegroundAndRelease()
            stopSelfResult(startId)
            return START_NOT_STICKY
        }

        val title = intent?.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }
            ?: "Solus running in background"
        val detail = intent?.getStringExtra(EXTRA_DETAIL)?.takeIf { it.isNotBlank() }
            ?: "Running on-device model…"
        val notification = buildNotification(title, detail)

        val wasRunning = ModelExecutionController.isServiceRunning.value
        if (!wasRunning) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                ModelExecutionController.setRunning(true)
            } catch (t: Throwable) {
                Log.w(TAG, "startForeground failed: ${t.message}")
                stopForegroundAndRelease()
                stopSelfResult(startId)
                return START_NOT_STICKY
            }
        } else {
            try {
                notificationManager.notify(NOTIFICATION_ID, notification)
            } catch (_: Throwable) {
            }
        }

        acquireWakeLock()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground service dataSync timeout reached; stopping gracefully")
        stopForegroundAndRelease()
        stopSelfResult(startId)
    }

    override fun onDestroy() {
        stopForegroundAndRelease()
        super.onDestroy()
    }

    private fun stopForegroundAndRelease() {
        releaseWakeLock()
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
        }
        try {
            notificationManager.cancel(NOTIFICATION_ID)
        } catch (_: Throwable) {
        }
        ModelExecutionController.setRunning(false)
    }

    private fun acquireWakeLock() {
        try {
            val lock = wakeLock ?: run {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Solus::ModelExecutionWakeLock")
                    ?.apply { setReferenceCounted(false) }
                    ?.also { wakeLock = it }
            }
            if (lock != null && !lock.isHeld) {
                lock.acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        } catch (_: Throwable) {
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let { lock ->
                if (lock.isHeld) lock.release()
            }
        } catch (_: Throwable) {
        }
    }

    private fun ensureNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Background model execution",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps model loading, preparing, and answer generation running in the background."
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(title: String, detail: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ModelExecutionService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPending)
            .addAction(0, "Stop", stopPending)
            .build()
    }
}
