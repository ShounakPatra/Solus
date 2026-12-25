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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.shounak.localmeshai.MainActivity
import com.shounak.localmeshai.R
import com.shounak.localmeshai.ai.SharedRequestCoordinator
import com.shounak.localmeshai.models.state.LocalApiServerState
import com.shounak.localmeshai.utils.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

object LocalApiServerController {
    private val _state = MutableStateFlow(LocalApiServerState())
    val state: StateFlow<LocalApiServerState> = _state.asStateFlow()

    fun syncFromSettings(context: Context) {
        val settings = AppSettings.getInstance(context).settings.value
        _state.update { current ->
            if (current.isRunning) current
            else current.copy(
                bindHost = if (settings.localApiAllowLan) "0.0.0.0" else "127.0.0.1",
                lanEnabled = settings.localApiAllowLan,
                port = settings.localApiPort,
                bearerToken = settings.localApiBearerToken
            )
        }
    }

    internal fun updateRunning(
        isRunning: Boolean,
        bindHost: String,
        lanEnabled: Boolean,
        port: Int,
        bearerToken: String,
        lastError: String? = null
    ) {
        _state.update { current ->
            current.copy(
                isRunning = isRunning,
                bindHost = bindHost,
                lanEnabled = lanEnabled,
                port = port,
                bearerToken = bearerToken,
                lastError = lastError
            )
        }
    }

    internal fun updateMetrics(metrics: HttpServerMetrics) {
        _state.update { current ->
            current.copy(
                activeRequests = metrics.activeRequests,
                totalRequests = metrics.totalRequests,
                lastLatencyMs = metrics.lastLatencyMs
            )
        }
    }

    fun startServer(context: Context) {
        val appContext = context.applicationContext
        AppSettings.getInstance(appContext).updateSettings { it.copy(localApiEnabled = true) }
        val intent = Intent(appContext, LocalOpenAiServerService::class.java).apply {
            action = LocalOpenAiServerService.ACTION_START
        }
        ContextCompat.startForegroundService(appContext, intent)
    }

    fun stopServer(context: Context) {
        val appContext = context.applicationContext
        AppSettings.getInstance(appContext).updateSettings { it.copy(localApiEnabled = false) }
        val intent = Intent(appContext, LocalOpenAiServerService::class.java).apply {
            action = LocalOpenAiServerService.ACTION_STOP
        }
        appContext.stopService(intent)
        syncFromSettings(appContext)
    }

    fun restartIfRunning(context: Context) {
        if (_state.value.isRunning) {
            stopServer(context)
            startServer(context)
        } else {
            syncFromSettings(context)
        }
    }
}

class LocalOpenAiServerService : Service() {
    companion object {
        const val ACTION_START = "com.shounak.localmeshai.action.START_LOCAL_API"
        const val ACTION_STOP = "com.shounak.localmeshai.action.STOP_LOCAL_API"
        private const val CHANNEL_ID = "local_api_server_channel"
        private const val NOTIFICATION_ID = 4201
    }

    private var server: LocalOpenAiHttpServer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            AppSettings.getInstance(applicationContext).updateSettings { it.copy(localApiEnabled = false) }
            stopHttpServer()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        SharedRequestCoordinator.initApplicationContext(applicationContext)
        val settings = AppSettings.getInstance(applicationContext).settings.value
        val bindHost = if (settings.localApiAllowLan) "0.0.0.0" else "127.0.0.1"
        val notification = buildNotification(
            bindHost = bindHost,
            port = settings.localApiPort,
            lanEnabled = settings.localApiAllowLan
        )
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            AppSettings.getInstance(applicationContext).updateSettings { it.copy(localApiEnabled = false) }
            LocalApiServerController.syncFromSettings(applicationContext)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        startHttpServer(
            bindHost = bindHost,
            lanEnabled = settings.localApiAllowLan,
            port = settings.localApiPort,
            bearerToken = settings.localApiBearerToken
        )
        return START_NOT_STICKY
    }

    private fun startHttpServer(
        bindHost: String,
        lanEnabled: Boolean,
        port: Int,
        bearerToken: String
    ) {
        stopHttpServer()
        val candidate = LocalOpenAiHttpServer(
            bindHost = bindHost,
            requestedPort = port,
            bearerToken = bearerToken,
            requireAuth = true,
            delegate = SharedRequestCoordinator
        ) { metrics ->
            LocalApiServerController.updateMetrics(metrics)
        }
        try {
            val actualPort = candidate.start()
            server = candidate
            LocalApiServerController.updateRunning(
                isRunning = true,
                bindHost = bindHost,
                lanEnabled = lanEnabled,
                port = actualPort,
                bearerToken = bearerToken,
                lastError = null
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(
                NOTIFICATION_ID,
                buildNotification(bindHost = bindHost, port = actualPort, lanEnabled = lanEnabled)
            )
        } catch (failure: Exception) {
            candidate.stop()
            AppSettings.getInstance(applicationContext).updateSettings { it.copy(localApiEnabled = false) }
            LocalApiServerController.updateRunning(
                isRunning = false,
                bindHost = bindHost,
                lanEnabled = lanEnabled,
                port = port,
                bearerToken = bearerToken,
                lastError = failure.message ?: "Failed to bind port $port"
            )
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun stopHttpServer() {
        server?.stop()
        server = null
        val settings = AppSettings.getInstance(applicationContext).settings.value
        val previous = LocalApiServerController.state.value
        LocalApiServerController.updateRunning(
            isRunning = false,
            bindHost = if (settings.localApiAllowLan) "0.0.0.0" else "127.0.0.1",
            lanEnabled = settings.localApiAllowLan,
            port = settings.localApiPort,
            bearerToken = settings.localApiBearerToken,
            lastError = previous.lastError
        )
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        AppSettings.getInstance(applicationContext).updateSettings { it.copy(localApiEnabled = false) }
        stopHttpServer()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelfResult(startId)
    }

    override fun onDestroy() {
        stopHttpServer()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Local OpenAI API Server",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Status and quick stop control for Solus local API endpoint"
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(bindHost: String, port: Int, lanEnabled: Boolean): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, LocalOpenAiServerService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val scopeLabel = if (lanEnabled) "LAN 0.0.0.0:$port (Bearer Auth)" else "$bindHost:$port (Localhost)"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Solus Local API Active")
            .setContentText("Listening on http://$scopeLabel/v1")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop Server", stopPending)
            .build()
    }
}
