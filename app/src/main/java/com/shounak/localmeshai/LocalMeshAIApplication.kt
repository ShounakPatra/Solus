package com.shounak.localmeshai

import kotlinx.coroutines.launch
import android.app.Application
import android.content.ComponentCallbacks2
import com.shounak.localmeshai.utils.CacheCleanupCoordinator
import com.shounak.localmeshai.utils.CleanupReason

class LocalMeshAIApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        com.shounak.localmeshai.utils.CrashReportManager.install(this)
        com.shounak.localmeshai.utils.AbandonedModelFiles.initialize()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
            try { com.shounak.localmeshai.utils.AppSettings.getInstance(applicationContext) } catch (_: Throwable) {}
            try { com.shounak.localmeshai.utils.DownloadStateStore.initialize(applicationContext) } catch (_: Throwable) {}
            try {
                com.shounak.localmeshai.ai.tools.ToolReminders.reschedule(applicationContext)
            } catch (t: Throwable) {
                android.util.Log.w("ToolReminders", "Could not recover reminders", t)
            }
        }
        // Ensure update notification channel exists (lightweight framework channel creation, no disk I/O)
        com.shounak.localmeshai.utils.AppUpdateManager.ensureNotificationChannel(this)

        // Eager application-scoped composition root for singletons (no disk reads on main thread)
        com.shounak.localmeshai.data.StartupCoordinator.getInstance(this)
        com.shounak.localmeshai.data.ChatSessionRepository.getInstance(this)
        com.shounak.localmeshai.utils.ModelUsageStore.get(this)

        // Attach process-level lifecycle observer for background/reopen cleanup without rotation churn
        val coordinator = CacheCleanupCoordinator.getInstance(this)
        coordinator.attachProcessLifecycle()

        // Prewarm TinyVoca ONNX TTS a few seconds after startup on a background IO coroutine
        // so cold-start latency is unaffected and failures never crash startup.
        com.shounak.localmeshai.ai.tts.TinyVocaManager.getInstance(applicationContext).scheduleWarmupAfterAppStart()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Note: ComponentCallbacks2 trim levels are two separate scales:
        // running levels (5=MODERATE, 10=LOW, 15=CRITICAL) vs background/LRU levels
        // (20=UI_HIDDEN, 40=BACKGROUND, 60=MODERATE, 80=COMPLETE).
        val isRunningPressure = level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        if (isRunningPressure || level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            CacheCleanupCoordinator.getInstance(this).requestCleanup(CleanupReason.BackgroundClose)
        }
        if (level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN || level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            CacheCleanupCoordinator.getInstance(this).onAppBackgrounded()
        }
        // Release idle text/vision LLM runtimes under severe system memory pressure so backgrounded processes
        // aren't reclaimed by Android LMK while holding large weight allocations.
        if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE) {
            val activelyRunning = com.shounak.localmeshai.utils.ModelRuntimeCoordinator.isRuntimeBusy.value ||
                com.shounak.localmeshai.services.ModelExecutionController.isServiceRunning.value
            if (!activelyRunning) {
                com.shounak.localmeshai.utils.ModelRuntimeCoordinator.shutdownScope.launch {
                    val stillBusy = com.shounak.localmeshai.utils.ModelRuntimeCoordinator.isRuntimeBusy.value ||
                        com.shounak.localmeshai.services.ModelExecutionController.isServiceRunning.value
                    if (!stillBusy) {
                        com.shounak.localmeshai.utils.ModelRuntimeCoordinator.releaseAll()
                    }
                }
            }
        }
        // Keep the active T2I ONNX session loaded across app switches/UI_HIDDEN until the
        // background idle autoUnloadMinutes timer fires, releasing early under critical kernel pressure.
        if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE) {
            if (!com.shounak.localmeshai.services.ModelExecutionController.isServiceRunning.value) {
                com.shounak.localmeshai.ai.image.OnnxImageGenerator.releaseIfInitialized()
                com.shounak.localmeshai.ai.image.StableDiffusionEngine.releaseIfInitialized()
            }
        }
    }
}
