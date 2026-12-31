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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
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

internal enum class ModelExecutionPhase {
    IDLE,
    PREPARING,
    LOADING,
    GENERATING,
    IMAGE_GEN,
    STOPPING
}

internal data class ModelExecutionNotificationState(
    val active: Boolean,
    val title: String,
    val detail: String,
    val phase: ModelExecutionPhase = ModelExecutionPhase.IDLE,
    val modelName: String = "",
    val chipText: String = "",
    val progressPercent: Int? = null,
    val indeterminate: Boolean = true
) {
    companion object {
        val IDLE = ModelExecutionNotificationState(active = false, title = "", detail = "")
    }
}

private fun phasePriority(phase: ModelExecutionPhase): Int = when (phase) {
    ModelExecutionPhase.IDLE -> 0
    ModelExecutionPhase.PREPARING -> 1
    ModelExecutionPhase.LOADING -> 2
    ModelExecutionPhase.GENERATING -> 3
    ModelExecutionPhase.IMAGE_GEN -> 4
    ModelExecutionPhase.STOPPING -> 5
}

internal fun resolveModelExecutionNotificationState(
    enabled: Boolean,
    modelName: String,
    isInitializing: Boolean,
    isGenerating: Boolean,
    isStopping: Boolean,
    isRuntimeBusy: Boolean,
    modelLoadState: ModelLoadState,
    imageState: ImageGenerationState,
    isPreparingPrompt: Boolean = false
): ModelExecutionNotificationState {
    if (!enabled) {
        return ModelExecutionNotificationState.IDLE
    }
    val safeName = modelName.trim().ifBlank { "Solus model" }
    return when {
        imageState.isActive -> {
            val pct = (imageState as? ImageGenerationState.Generating)
                ?.progressFraction
                ?.let { (it * 100f).toInt().coerceIn(0, 100) }
            val imageModelName = when (imageState) {
                is ImageGenerationState.Generating -> imageState.modelName.trim().ifBlank { safeName }
                is ImageGenerationState.LoadingEngine -> imageState.modelName.trim().ifBlank { safeName }
                else -> safeName
            }
            val detail = imageState.statusText?.takeIf { it.isNotBlank() } ?: "Running image model…"
            ModelExecutionNotificationState(
                active = true,
                title = "Generating image",
                detail = detail,
                phase = ModelExecutionPhase.IMAGE_GEN,
                modelName = imageModelName,
                chipText = if (pct != null) "Img $pct%" else "Image",
                progressPercent = pct,
                indeterminate = pct == null
            )
        }
        isStopping -> ModelExecutionNotificationState(
            active = true,
            title = "Stopping $safeName",
            detail = "Finishing safely…",
            phase = ModelExecutionPhase.STOPPING,
            modelName = safeName,
            chipText = "Stopping"
        )
        isInitializing || modelLoadState is ModelLoadState.Loading -> {
            val detail = when (modelLoadState) {
                is ModelLoadState.Loading -> "Loading $safeName — ${modelLoadState.stage}…"
                else -> "Loading $safeName…"
            }
            ModelExecutionNotificationState(
                active = true,
                title = "Loading model",
                detail = detail,
                phase = ModelExecutionPhase.LOADING,
                modelName = safeName,
                chipText = "Loading"
            )
        }
        isPreparingPrompt -> ModelExecutionNotificationState(
            active = true,
            title = "Preparing response",
            detail = "Preparing answer with $safeName…",
            phase = ModelExecutionPhase.PREPARING,
            modelName = safeName,
            chipText = "Prep"
        )
        isGenerating -> ModelExecutionNotificationState(
            active = true,
            title = "Generating answer",
            detail = "Generating answer with $safeName…",
            phase = ModelExecutionPhase.GENERATING,
            modelName = safeName,
            chipText = "Gen…"
        )
        isRuntimeBusy -> ModelExecutionNotificationState(
            active = true,
            title = "Preparing model",
            detail = "Preparing $safeName…",
            phase = ModelExecutionPhase.PREPARING,
            modelName = safeName,
            chipText = "Prep"
        )
        else -> ModelExecutionNotificationState.IDLE
    }
}

/**
 * Picks the highest-priority active owner state across Chat and Vision so one idle ViewModel
 * (or a Vision model running while Chat is idle) never masks the active model name or phase.
 */
internal fun resolveCombinedModelExecutionState(
    chat: ModelExecutionNotificationState,
    vision: ModelExecutionNotificationState
): ModelExecutionNotificationState {
    if (!chat.active && !vision.active) return ModelExecutionNotificationState.IDLE
    if (chat.active && !vision.active) return chat
    if (vision.active && !chat.active) return vision
    return if (phasePriority(vision.phase) >= phasePriority(chat.phase)) vision else chat
}

/**
 * Determines whether a notification update should dispatch immediately.
 * Phase transitions, model name changes, start/stop edges, and 100% completion always bypass
 * the same-phase throttle so "Preparing…" can never get stuck while generating.
 */
internal fun shouldDispatchExecutionUpdate(
    lastActive: Boolean,
    serviceRunning: Boolean,
    lastPhase: ModelExecutionPhase,
    lastModelName: String,
    lastTitle: String,
    lastDetail: String,
    lastChipText: String,
    lastProgressPercent: Int?,
    lastUpdateMs: Long,
    newState: ModelExecutionNotificationState,
    nowMs: Long,
    minSamePhaseIntervalMs: Long = 900L
): Boolean {
    if (!newState.active) return lastActive || serviceRunning
    val unchanged = lastActive &&
        newState.phase == lastPhase &&
        newState.modelName == lastModelName &&
        newState.title == lastTitle &&
        newState.detail == lastDetail &&
        newState.chipText == lastChipText &&
        newState.progressPercent == lastProgressPercent
    if (unchanged) return false
    if (!lastActive || !serviceRunning) return true
    if (newState.phase != lastPhase || newState.modelName != lastModelName) return true
    if (newState.progressPercent == 100 && lastProgressPercent != 100) return true
    return (nowMs - lastUpdateMs) >= minSamePhaseIntervalMs
}

/**
 * Coordinates the optional foreground service that keeps model loading, preparing,
 * and answer/image generation alive when the user switches away from Solus.
 *
 * Uses `foregroundServiceType="dataSync"` plus the normal install-time
 * `POST_PROMOTED_NOTIFICATIONS` permission for Android 16+ Live Updates and
 * compatible OEM Dynamic Island / Fluid Cloud / Dynamic Bar surfaces.
 */
object ModelExecutionController {
    private const val TAG = "ModelExecutionController"
    private const val MIN_SAME_PHASE_INTERVAL_MS = 900L

    private val lock = Any()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private var pendingDispatch: Runnable? = null

    private val _isServiceRunning = MutableStateFlow(false)
    val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

    @Volatile private var chatStopHandler: (() -> Unit)? = null
    @Volatile private var visionStopHandler: (() -> Unit)? = null
    @Volatile private var chatEnabled = false
    @Volatile private var visionEnabled = false
    @Volatile private var chatState = ModelExecutionNotificationState.IDLE
    @Volatile private var visionState = ModelExecutionNotificationState.IDLE

    @Volatile private var lastDispatchedActive = false
    @Volatile private var lastDispatchedPhase = ModelExecutionPhase.IDLE
    @Volatile private var lastDispatchedModelName = ""
    @Volatile private var lastDispatchedTitle = ""
    @Volatile private var lastDispatchedDetail = ""
    @Volatile private var lastDispatchedChipText = ""
    @Volatile private var lastDispatchedProgressPercent: Int? = null
    @Volatile private var lastUpdateMs = 0L
    @Volatile private var activeSessionStartWallMs = 0L

    fun setChatStopHandler(handler: (() -> Unit)?) {
        chatStopHandler = handler
    }

    fun setVisionStopHandler(handler: (() -> Unit)?) {
        visionStopHandler = handler
    }

    internal fun updateChat(
        context: Context,
        enabled: Boolean,
        state: ModelExecutionNotificationState
    ) {
        val appContext = context.applicationContext ?: context
        val combined = synchronized(lock) {
            chatEnabled = enabled
            chatState = if (enabled) state else ModelExecutionNotificationState.IDLE
            resolveCombinedModelExecutionState(chatState, visionState)
        }
        val anyEnabled = synchronized(lock) { chatEnabled || visionEnabled }
        dispatchCombined(appContext, anyEnabled, combined)
    }

    internal fun updateVision(
        context: Context,
        enabled: Boolean,
        state: ModelExecutionNotificationState
    ) {
        val appContext = context.applicationContext ?: context
        val combined = synchronized(lock) {
            visionEnabled = enabled
            visionState = if (enabled) state else ModelExecutionNotificationState.IDLE
            resolveCombinedModelExecutionState(chatState, visionState)
        }
        val anyEnabled = synchronized(lock) { chatEnabled || visionEnabled }
        dispatchCombined(appContext, anyEnabled, combined)
    }

    fun clearChat(context: Context) {
        chatStopHandler = null
        updateChat(context, enabled = false, state = ModelExecutionNotificationState.IDLE)
    }

    fun clearVision(context: Context) {
        visionStopHandler = null
        updateVision(context, enabled = false, state = ModelExecutionNotificationState.IDLE)
    }

    internal fun invokeStop(context: Context) {
        val stopChat = chatState.active || (!visionState.active && chatStopHandler != null)
        val stopVision = visionState.active || (!chatState.active && visionStopHandler != null)
        if (stopChat) {
            try {
                chatStopHandler?.invoke()
            } catch (t: Throwable) {
                Log.w(TAG, "Chat stop handler threw: ${t.message}")
            }
        }
        if (stopVision) {
            try {
                visionStopHandler?.invoke()
            } catch (t: Throwable) {
                Log.w(TAG, "Vision stop handler threw: ${t.message}")
            }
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
            synchronized(lock) {
                resetDispatchedLocked()
            }
        }
    }

    private fun resetDispatchedLocked() {
        pendingDispatch?.let { mainHandler.removeCallbacks(it) }
        pendingDispatch = null
        lastDispatchedActive = false
        lastDispatchedPhase = ModelExecutionPhase.IDLE
        lastDispatchedModelName = ""
        lastDispatchedTitle = ""
        lastDispatchedDetail = ""
        lastDispatchedChipText = ""
        lastDispatchedProgressPercent = null
        activeSessionStartWallMs = 0L
    }

    private fun dispatchCombined(
        appContext: Context,
        enabled: Boolean,
        state: ModelExecutionNotificationState
    ) {
        if (!enabled || !state.active) {
            if (lastDispatchedActive || _isServiceRunning.value || pendingDispatch != null) {
                stopAll(appContext)
            }
            return
        }

        val now = SystemClock.elapsedRealtime()
        val shouldDispatch = shouldDispatchExecutionUpdate(
            lastActive = lastDispatchedActive,
            serviceRunning = _isServiceRunning.value,
            lastPhase = lastDispatchedPhase,
            lastModelName = lastDispatchedModelName,
            lastTitle = lastDispatchedTitle,
            lastDetail = lastDispatchedDetail,
            lastChipText = lastDispatchedChipText,
            lastProgressPercent = lastDispatchedProgressPercent,
            lastUpdateMs = lastUpdateMs,
            newState = state,
            nowMs = now,
            minSamePhaseIntervalMs = MIN_SAME_PHASE_INTERVAL_MS
        )
        if (!shouldDispatch) {
            // Schedule one trailing dispatch for throttled same-phase updates so the latest
            // progress/detail always lands instead of being silently dropped.
            synchronized(lock) {
                val unchanged = lastDispatchedActive &&
                    state.phase == lastDispatchedPhase &&
                    state.modelName == lastDispatchedModelName &&
                    state.title == lastDispatchedTitle &&
                    state.detail == lastDispatchedDetail &&
                    state.chipText == lastDispatchedChipText &&
                    state.progressPercent == lastDispatchedProgressPercent
                if (!unchanged && lastDispatchedActive) {
                    pendingDispatch?.let { mainHandler.removeCallbacks(it) }
                    val delayMs = (MIN_SAME_PHASE_INTERVAL_MS - (now - lastUpdateMs)).coerceAtLeast(50L)
                    val runnable = Runnable {
                        val latest = synchronized(lock) {
                            pendingDispatch = null
                            resolveCombinedModelExecutionState(chatState, visionState)
                        }
                        val latestEnabled = synchronized(lock) { chatEnabled || visionEnabled }
                        dispatchCombined(appContext, latestEnabled, latest)
                    }
                    pendingDispatch = runnable
                    mainHandler.postDelayed(runnable, delayMs)
                }
            }
            return
        }

        val startWallMs = synchronized(lock) {
            pendingDispatch?.let { mainHandler.removeCallbacks(it) }
            pendingDispatch = null
            if (!lastDispatchedActive || activeSessionStartWallMs == 0L) {
                activeSessionStartWallMs = System.currentTimeMillis()
            }
            lastDispatchedActive = true
            lastDispatchedPhase = state.phase
            lastDispatchedModelName = state.modelName
            lastDispatchedTitle = state.title
            lastDispatchedDetail = state.detail
            lastDispatchedChipText = state.chipText
            lastDispatchedProgressPercent = state.progressPercent
            lastUpdateMs = now
            activeSessionStartWallMs
        }

        val intent = Intent(appContext, ModelExecutionService::class.java).apply {
            action = ModelExecutionService.ACTION_START_OR_UPDATE
            putExtra(ModelExecutionService.EXTRA_TITLE, state.title)
            putExtra(ModelExecutionService.EXTRA_DETAIL, state.detail)
            putExtra(ModelExecutionService.EXTRA_MODEL_NAME, state.modelName)
            putExtra(ModelExecutionService.EXTRA_CHIP_TEXT, state.chipText)
            putExtra(ModelExecutionService.EXTRA_PROGRESS_PERCENT, state.progressPercent ?: -1)
            putExtra(ModelExecutionService.EXTRA_START_TIME_MS, startWallMs)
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
            synchronized(lock) { lastDispatchedActive = false }
        }
    }

    fun stopAll(context: Context) {
        val appContext = context.applicationContext ?: context
        synchronized(lock) {
            chatState = ModelExecutionNotificationState.IDLE
            visionState = ModelExecutionNotificationState.IDLE
            resetDispatchedLocked()
        }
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
        const val EXTRA_MODEL_NAME = "extra_model_name"
        const val EXTRA_CHIP_TEXT = "extra_chip_text"
        const val EXTRA_PROGRESS_PERCENT = "extra_progress_percent"
        const val EXTRA_START_TIME_MS = "extra_start_time_ms"
        private const val LEGACY_CHANNEL_ID = "model_execution_channel"
        private const val CHANNEL_ID = "model_execution_live_channel"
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
        val modelName = intent?.getStringExtra(EXTRA_MODEL_NAME).orEmpty()
        val chipText = intent?.getStringExtra(EXTRA_CHIP_TEXT).orEmpty()
        val rawProgress = intent?.getIntExtra(EXTRA_PROGRESS_PERCENT, -1) ?: -1
        val progressPercent = rawProgress.takeIf { it in 0..100 }
        val startTimeMs = intent?.getLongExtra(EXTRA_START_TIME_MS, 0L)
            ?.takeIf { it > 0L } ?: System.currentTimeMillis()
        val notification = buildNotification(
            title = title,
            detail = detail,
            modelName = modelName,
            chipText = chipText,
            progressPercent = progressPercent,
            startTimeMs = startTimeMs
        )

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
        try {
            notificationManager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        } catch (_: Throwable) {
        }
        // IMPORTANCE_DEFAULT with null sound and disabled vibration keeps alerts completely silent
        // while staying eligible for Android 16+ Live Updates & OEM Dynamic Island / Fluid Cloud /
        // Dynamic Bar promotion (IMPORTANCE_LOW / Silent is never promoted by the OS).
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Live model activity",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Shows live model loading, preparing, and generation status (and Dynamic Island / Live Updates when supported)."
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(
        title: String,
        detail: String,
        modelName: String,
        chipText: String,
        progressPercent: Int?,
        startTimeMs: Long
    ): Notification {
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

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_solus)
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setWhen(startTimeMs)
            .setContentIntent(openPending)
            .addAction(0, "Stop", stopPending)

        if (modelName.isNotBlank()) {
            builder.setSubText(modelName)
        }
        if (progressPercent != null) {
            builder.setProgress(100, progressPercent.coerceIn(0, 100), false)
        } else {
            builder.setProgress(100, 0, true)
        }

        // Request Android 16+ Live Update / promoted ongoing pill (also respected by compatible
        // OEM Dynamic Island / Fluid Cloud / Dynamic Bar / Now Bar shells).
        try {
            builder.setRequestPromotedOngoing(true)
            if (chipText.isNotBlank()) {
                builder.setShortCriticalText(chipText)
            }
        } catch (_: Throwable) {
        }

        return builder.build()
    }
}
