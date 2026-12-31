package com.shounak.localmeshai.services

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.shounak.localmeshai.MainActivity
import com.shounak.localmeshai.ai.RequestTerminalStatus
import com.shounak.localmeshai.utils.ModelOutputSanitizer

/**
 * Tells the user that a chat reply finished (or failed) while Solus was in the background.
 *
 * Generation itself is kept alive in the background by [ModelExecutionService]; this only posts the
 * result. It never posts while the app is open, for stopped replies, or without notification
 * permission, and it uses its own channel so it can be muted independently.
 */
object ResponseReadyNotifier {
    const val CHANNEL_ID = "response_ready_channel"
    const val EXTRA_OPEN_CHAT_SESSION_ID = "extra_open_chat_session_id"
    private const val NOTIFICATION_ID_BASE = 4400
    private const val MAX_BODY_CHARS = 140

    /** First non-blank line of a reply, cleaned of control tokens and capped for a notification body. */
    fun firstLine(reply: String): String {
        val cleaned = ModelOutputSanitizer.clean(reply)
        val line = cleaned.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        return if (line.length <= MAX_BODY_CHARS) line else line.take(MAX_BODY_CHARS - 1).trimEnd() + "…"
    }

    /** What to post for a finished turn, or null when nothing should be posted. */
    internal fun contentFor(status: RequestTerminalStatus, reply: String, error: String?): Pair<String, String>? = when (status) {
        RequestTerminalStatus.Completed -> {
            val body = firstLine(reply)
            if (body.isEmpty()) null else "Response ready" to body
        }
        RequestTerminalStatus.Failed -> "Response failed" to
            firstLine(error.orEmpty()).ifEmpty { "Something went wrong while generating the reply." }
        else -> null
    }

    fun isAppInForeground(): Boolean = runCatching {
        ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    }.getOrDefault(true)

    /** Posts the notification if the app is in the background and the user allowed notifications. */
    fun onTurnFinished(
        context: Context,
        sessionId: String?,
        status: RequestTerminalStatus,
        reply: String,
        error: String?,
        isTemporaryChat: Boolean
    ) {
        // Temporary chats are private and cannot be reopened later, so they never notify.
        if (isTemporaryChat || sessionId.isNullOrBlank() || isAppInForeground()) return
        val (title, body) = contentFor(status, reply, error) ?: return
        if (!canPost(context)) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        ensureChannel(manager)

        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_CHAT_SESSION_ID, sessionId)
        }
        val id = NOTIFICATION_ID_BASE + (sessionId.hashCode() and 0x3FF)
        val pending = PendingIntent.getActivity(
            context, id, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // On the lock screen only the title is shown; the reply text stays private.
        val publicVersion = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(com.shounak.localmeshai.R.drawable.ic_stat_solus)
            .setContentTitle(title)
            .build()
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(com.shounak.localmeshai.R.drawable.ic_stat_solus)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(id, notification) }
    }

    private fun canPost(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun ensureChannel(manager: NotificationManager) {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Replies", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Tells you when a reply finishes while Solus is in the background"
                lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
            }
        )
    }
}
