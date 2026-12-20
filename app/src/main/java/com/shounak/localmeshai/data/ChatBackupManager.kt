package com.shounak.localmeshai.data

import android.content.Context
import android.os.Environment
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.shounak.localmeshai.features.WorkspaceBackup
import com.shounak.localmeshai.models.state.ChatBackupState
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.AtomicReadResult
import com.shounak.localmeshai.utils.ModelRuntimeCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Automatic chat backup.
 *
 * A backup is written to `Documents/Solus/solus_auto_backup.zip` every time the app goes to the
 * background (at most once per [MIN_INTERVAL_MS]), plus a copy in the app's own external files dir.
 * On the first launch after an install, if the history is empty, the backup is merged back in.
 *
 * Android 11+ does not let a reinstalled app read files that its previous install created in
 * shared storage. When that happens the state becomes [ChatBackupState.Failed] with
 * operation "restore_blocked", and the Backup screen tells the user to pick the file with
 * "Restore backup".
 */
object ChatBackupManager {
    private const val TAG = "ChatBackupManager"
    const val BACKUP_FILE_NAME = "solus_auto_backup.zip"
    const val OPERATION_RESTORE_BLOCKED = "restore_blocked"
    private const val PREFS = "chat_auto_backup"
    private const val KEY_RESTORE_CHECKED = "restore_checked_this_install"
    private const val KEY_LAST_BACKUP_MS = "last_backup_ms"
    private const val MIN_INTERVAL_MS = 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    private val _backupState = MutableStateFlow<ChatBackupState>(ChatBackupState.Idle)
    val backupState: StateFlow<ChatBackupState> = _backupState.asStateFlow()

    @Volatile
    private var attached = false

    /** Hooks the backup to app backgrounding and runs the one-time restore check. */
    fun attach(context: Context) {
        val app = context.applicationContext
        if (attached) return
        attached = true
        try {
            ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onStop(owner: LifecycleOwner) {
                    triggerAutoBackup(app)
                }
            })
        } catch (t: Throwable) {
            Log.w(TAG, "Could not attach lifecycle observer: ${t.message}")
        }
        scope.launch { checkAndPerformAutoRestore(app) }
    }

    fun lastBackupMs(context: Context): Long =
        prefs(context).getLong(KEY_LAST_BACKUP_MS, 0L)

    fun getBackupFile(context: Context): File {
        return try {
            @Suppress("DEPRECATION")
            val docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
            val dir = File(docs, "Solus")
            if (!dir.exists()) dir.mkdirs()
            File(dir, BACKUP_FILE_NAME)
        } catch (_: Exception) {
            getFallbackBackupFile(context)
        }
    }

    private fun getFallbackBackupFile(context: Context): File {
        return File(context.getExternalFilesDir(null) ?: context.filesDir, BACKUP_FILE_NAME)
    }

    fun triggerAutoBackup(context: Context) {
        val app = context.applicationContext
        if (!AppSettings.getInstance(app).settings.value.enableAutoChatBackup) return
        if (ModelRuntimeCoordinator.isRuntimeBusy.value) return
        if (System.currentTimeMillis() - lastBackupMs(app) < MIN_INTERVAL_MS) return
        scope.launch {
            try {
                performAutoBackup(app)
            } catch (e: Exception) {
                Log.w(TAG, "Auto-backup failed: ${e.message}")
            }
        }
    }

    suspend fun performAutoBackup(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (!AppSettings.getInstance(context).settings.value.enableAutoChatBackup) return@withContext false
        if (!mutex.tryLock()) return@withContext false
        try {
            val repository = ChatSessionRepository.getInstance(context)
            val text = repository.loadChatSessionsAsync()
            val vision = repository.loadVisionSessionsAsync()
            if (text !is AtomicReadResult.Success || vision !is AtomicReadResult.Success) {
                return@withContext false
            }
            // Never replace a good backup with an empty one (for example right after a reinstall,
            // before the restore has run).
            if (text.data.isEmpty() && vision.data.isEmpty()) return@withContext false

            val primaryFile = getBackupFile(context)
            _backupState.value = ChatBackupState.BackingUp(primaryFile)

            // Build the archive in private storage first, then copy it out.
            val staged = File(context.cacheDir, "$BACKUP_FILE_NAME.tmp")
            FileOutputStream(staged).use { output ->
                WorkspaceBackup(context).exportTo(output, includeAttachments = false)
            }
            check(staged.length() > 0) { "Backup archive is empty" }

            var written: File? = null
            var primaryError: String? = null
            try {
                writeOver(staged, primaryFile)
                written = primaryFile
            } catch (e: Exception) {
                primaryError = e.message ?: e.javaClass.simpleName
                Log.w(TAG, "Could not write ${primaryFile.absolutePath}: $primaryError")
            }
            val fallback = getFallbackBackupFile(context)
            if (fallback != primaryFile) {
                try {
                    writeOver(staged, fallback)
                    if (written == null) written = fallback
                } catch (e: Exception) {
                    Log.w(TAG, "Could not write fallback backup: ${e.message}")
                }
            }
            staged.delete()

            if (written == null) {
                _backupState.value = ChatBackupState.Failed("backup", primaryError ?: "Could not write the backup")
                return@withContext false
            }
            val now = System.currentTimeMillis()
            prefs(context).edit().putLong(KEY_LAST_BACKUP_MS, now).apply()
            _backupState.value = ChatBackupState.BackupSuccess(written, now)
            Log.i(TAG, "Auto-backup written to ${written.absolutePath} (${written.length()} bytes)")
            true
        } catch (e: Exception) {
            Log.e(TAG, "performAutoBackup error", e)
            _backupState.value = ChatBackupState.Failed("backup", e.message ?: "Backup failed")
            false
        } finally {
            mutex.unlock()
        }
    }

    /**
     * Runs once per install. Merges the auto-backup back in when both histories are empty.
     */
    suspend fun checkAndPerformAutoRestore(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (!AppSettings.getInstance(context).settings.value.enableAutoChatBackup) return@withContext false
        val prefs = prefs(context)
        if (prefs.getBoolean(KEY_RESTORE_CHECKED, false)) return@withContext false
        mutex.withLock {
            try {
                val repository = ChatSessionRepository.getInstance(context)
                val text = repository.loadChatSessionsAsync()
                val vision = repository.loadVisionSessionsAsync()
                // Only restore into a history that loaded cleanly and is empty. A read error is not "empty".
                if (text !is AtomicReadResult.Success || vision !is AtomicReadResult.Success) return@withLock false
                if (text.data.isNotEmpty() || vision.data.isNotEmpty()) {
                    prefs.edit().putBoolean(KEY_RESTORE_CHECKED, true).apply()
                    return@withLock false
                }
                val candidates = listOf(getBackupFile(context), getFallbackBackupFile(context))
                    .distinct()
                    .filter { it.exists() && it.length() > 0 }
                if (candidates.isEmpty()) {
                    prefs.edit().putBoolean(KEY_RESTORE_CHECKED, true).apply()
                    return@withLock false
                }
                var blocked: File? = null
                for (file in candidates) {
                    _backupState.value = ChatBackupState.Restoring(file)
                    try {
                        FileInputStream(file).use { input -> WorkspaceBackup(context).restoreFrom(input) }
                        prefs.edit().putBoolean(KEY_RESTORE_CHECKED, true).apply()
                        _backupState.value = ChatBackupState.RestoreSuccess(System.currentTimeMillis())
                        Log.i(TAG, "Auto-backup restored from ${file.absolutePath}")
                        return@withLock true
                    } catch (e: SecurityException) {
                        blocked = file
                    } catch (e: java.io.IOException) {
                        // EACCES from shared storage after a reinstall surfaces as FileNotFoundException.
                        blocked = file
                        Log.w(TAG, "Cannot read ${file.absolutePath}: ${e.message}")
                    }
                }
                prefs.edit().putBoolean(KEY_RESTORE_CHECKED, true).apply()
                _backupState.value = ChatBackupState.Failed(
                    OPERATION_RESTORE_BLOCKED,
                    "Found ${blocked?.absolutePath ?: BACKUP_FILE_NAME}, but Android does not let a reinstalled app read it. " +
                        "Tap Restore backup and pick Documents/Solus/$BACKUP_FILE_NAME."
                )
                false
            } catch (e: Exception) {
                Log.e(TAG, "checkAndPerformAutoRestore error", e)
                _backupState.value = ChatBackupState.Failed("restore", e.message ?: "Restore failed")
                false
            }
        }
    }

    /** Copies [source] over [target], replacing it in place so ownership of an existing file is kept. */
    private fun writeOver(source: File, target: File) {
        target.parentFile?.mkdirs()
        FileInputStream(source).use { input ->
            FileOutputStream(target, false).use { output -> input.copyTo(output) }
        }
        check(target.length() == source.length()) { "Backup copy is incomplete" }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
