package com.shounak.localmeshai.utils

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Device-local crash records survive retries; only complete runtime initialization clears them. */
object InitCrashGuard {
    private const val PREFS_NAME = "init_crash_guard"
    private const val KEY_LAST_CRASH_MESSAGE = "last_crash_message"
    internal const val KEY_FALLBACK_NOTICE = "last_fallback_notice"
    private val authorizedRetries = mutableSetOf<String>()
    private val _recoveredModels = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val recoveredModels = _recoveredModels.asSharedFlow()
    private val _npuStateRevision = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val npuStateRevision: kotlinx.coroutines.flow.StateFlow<Long> = _npuStateRevision
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private fun state(context: Context) = InitCrashState(prefs(context), authorizedRetries)

    @Synchronized fun authorizeRetry(context: Context, modelId: String) = state(context).authorizeRetry(modelId)
    @Synchronized fun isRetryAuthorized(context: Context, modelId: String) = state(context).isRetryAuthorized(modelId)
    @Synchronized fun hasSuccessfulRetry(context: Context, modelId: String) = state(context).hasSuccessfulRetry(modelId)
    /** [backend] is [BACKEND_GPU] or [BACKEND_CPU] when the caller knows it; blank means unknown and is treated like GPU. */
    @Synchronized fun markInitStarted(context: Context, modelId: String, backend: String = "") = state(context).markStarted(modelId, backend)
    @Synchronized fun markInitFailed(context: Context, modelId: String) = state(context).markFailed(modelId)
    @Synchronized fun markInitSucceeded(context: Context, modelId: String) {
        if (state(context).markSucceeded(modelId)) _recoveredModels.tryEmit(modelId)
    }
    @Synchronized fun isModelBlocked(context: Context, modelId: String) = state(context).isBlocked(modelId)
    /** NPU blocking crash guard has been removed; NPU remains selectable with an initial/recovery warning. */
    @Synchronized fun isNpuBlocked(context: Context, modelId: String) = false
    @Synchronized fun shouldShowNpuWarning(context: Context, modelId: String) = state(context).shouldShowNpuWarning(modelId)
    @Synchronized fun hadNpuFailure(context: Context, modelId: String) = state(context).hadNpuFailure(modelId)
    @Synchronized fun markNpuInitStarted(context: Context, modelId: String) = state(context).markNpuStarted(modelId)
    @Synchronized fun markNpuInitFailed(context: Context, modelId: String) {
        state(context).markNpuFailed(modelId)
        _npuStateRevision.value++
    }
    @Synchronized fun markNpuInitSucceeded(context: Context, modelId: String) {
        state(context).markNpuSucceeded(modelId)
        _npuStateRevision.value++
    }
    @Synchronized fun clearNpuBlock(context: Context, modelId: String) {
        state(context).clearNpuBlock(modelId)
        _npuStateRevision.value++
    }

    /** Records start of native init on a specific backend ([BACKEND_NPU], [BACKEND_GPU], or [BACKEND_CPU]). */
    @Synchronized fun markBackendInitStarted(context: Context, modelId: String, backend: String) =
        state(context).markBackendStarted(modelId, backend)

    @Synchronized fun markBackendInitFailed(context: Context, modelId: String, backend: String) {
        state(context).markBackendFailed(modelId, backend)
        if (backend.equals(BACKEND_NPU, ignoreCase = true)) _npuStateRevision.value++
    }

    @Synchronized fun markBackendInitSucceeded(context: Context, modelId: String, backend: String) {
        if (state(context).markBackendSucceeded(modelId, backend)) _recoveredModels.tryEmit(modelId)
        if (backend.equals(BACKEND_NPU, ignoreCase = true)) _npuStateRevision.value++
    }

    @Synchronized fun isBackendBlacklisted(context: Context, modelId: String, backend: String): Boolean =
        state(context).isBackendBlacklisted(modelId, backend)

    @Synchronized fun getDemotedBackend(context: Context, modelId: String): String? =
        state(context).getDemotedBackend(modelId)

    @Synchronized fun recordBackendDemotion(
        context: Context,
        modelId: String,
        failedBackend: String,
        gpuSafe: Boolean = runCatching { DeviceUtils.supportsLiteRtLmGpu() }.getOrDefault(false),
        fromNativeCrash: Boolean = false
    ): String = state(context).recordBackendDemotion(modelId, failedBackend, gpuSafe, fromNativeCrash).also {
        if (failedBackend.equals(BACKEND_NPU, ignoreCase = true)) _npuStateRevision.value++
    }

    @Synchronized fun clearBackendFallback(context: Context, modelId: String, backend: String? = null) {
        state(context).clearBackendFallback(modelId, backend)
        _npuStateRevision.value++
    }

    /** True when [modelId] is blocked and its recorded crash was (or, for pre-backend markers, may have been) a GPU attempt. */
    @Synchronized fun blockedCrashMayHaveUsedGpu(context: Context, modelId: String) = state(context).blockedCrashMayHaveUsedGpu(modelId)
    const val BACKEND_NPU = "NPU"
    const val BACKEND_GPU = "GPU"
    const val BACKEND_CPU = "CPU"
    @Synchronized fun checkAndRecoverCrash(context: Context): String? {
        val exitKind = CrashReportManager.classifyLatestProcessExit(context)
        if (exitKind == CrashReportManager.ProcessExitKind.NON_CRASH_USER_OR_SYSTEM_EXIT) {
            state(context).clearInterruptedNonCrashInit()
            return null
        }
        val gpuSafe = runCatching { DeviceUtils.supportsLiteRtLmGpu() }.getOrDefault(false)
        val npuCrashId = state(context).recoverNpuCrash(gpuSafe = gpuSafe)
        val backendCrashId = state(context).recoverBackendCrash(gpuSafe = gpuSafe)
        val id = state(context).recoverCrash() ?: return (backendCrashId ?: npuCrashId)
        val displayId = id.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(128)
        prefs(context).edit().putString(KEY_LAST_CRASH_MESSAGE,
            "The model $displayId crashed during native initialization. It is blocked on this device. You can explicitly choose Try Anyway to retry; successful initialization clears the block.").commit()
        return id
    }
    @Synchronized fun consumeLastCrashMessage(context: Context): String? {
        val value = prefs(context).getString(KEY_LAST_CRASH_MESSAGE, null)
        if (value != null) prefs(context).edit().remove(KEY_LAST_CRASH_MESSAGE).apply()
        return value
    }
    @Synchronized fun consumeFallbackNotice(context: Context): String? {
        val value = prefs(context).getString(KEY_FALLBACK_NOTICE, null)
        if (value != null) prefs(context).edit().remove(KEY_FALLBACK_NOTICE).apply()
        return value
    }
    fun blockedModelMessage(): String {
        val chip = runCatching { DeviceUtils.currentDeviceChipLabel() }.getOrNull()?.takeIf { it.isNotBlank() } ?: "this device"
        return "This model previously crashed during native initialization on $chip. Try Anyway retries initialization; a successful retry clears the device block."
    }
}

/** The same persisted state machine is used by native initialization and host regression tests. */
internal class InitCrashState(private val prefs: SharedPreferences, private val authorized: MutableSet<String> = mutableSetOf()) {
    private companion object {
        const val IN_PROGRESS_BACKEND = "init_in_progress_backend"
        const val NPU_IN_PROGRESS_ID = "npu_init_in_progress_model_id"
        const val BLOCKED_NPU_IDS = "blocked_npu_model_ids"
        const val NPU_VERIFIED_IDS = "npu_verified_model_ids"
        const val NPU_WARNING_IDS = "npu_warning_model_ids"
        const val BACKEND_IN_PROGRESS_ID = "backend_init_in_progress_model_id"
        const val BACKEND_IN_PROGRESS_TYPE = "backend_init_in_progress_backend"
        const val BACKEND_BLACKLIST_PREFIX = "backend_blacklist_"
        const val DEMOTED_BACKEND_PREFIX = "demoted_backend_"
    }
    private fun blacklistKey(id: String) = "$BACKEND_BLACKLIST_PREFIX$id"
    private fun demotedKey(id: String) = "$DEMOTED_BACKEND_PREFIX$id"
    private fun blacklistedBackends(id: String): MutableSet<String> =
        if (id.isBlank()) mutableSetOf() else prefs.getStringSet(blacklistKey(id), emptySet()).orEmpty().toMutableSet()
    fun isBackendBlacklisted(id: String, backend: String): Boolean =
        id.isNotBlank() && backend.trim().uppercase() in blacklistedBackends(id)
    fun getDemotedBackend(id: String): String? =
        if (id.isBlank()) null else prefs.getString(demotedKey(id), null)?.takeIf { it.isNotBlank() }
    fun consumeFallbackNotice(): String? {
        val value = prefs.getString(InitCrashGuard.KEY_FALLBACK_NOTICE, null)
        if (value != null) prefs.edit().remove(InitCrashGuard.KEY_FALLBACK_NOTICE).apply()
        return value
    }
    private fun verifiedNpu() = prefs.getStringSet(NPU_VERIFIED_IDS, emptySet()).orEmpty().toMutableSet()
    private fun warningNpu() = prefs.getStringSet(NPU_WARNING_IDS, emptySet()).orEmpty().toMutableSet()
    /** NPU blocking crash guard was removed; NPU is never permanently disabled. */
    fun isNpuBlocked(id: String) = false
    fun isNpuVerified(id: String) = id.isNotBlank() && id in verifiedNpu()
    fun hadNpuFailure(id: String) = id.isNotBlank() && id in warningNpu()
    fun shouldShowNpuWarning(id: String) = id.isNotBlank() && (!isNpuVerified(id) || hadNpuFailure(id))
    fun markNpuStarted(id: String) {
        require(id.isNotBlank())
        check(prefs.edit().putString(NPU_IN_PROGRESS_ID, id).commit()) { "Could not record NPU initialization" }
    }
    fun markNpuFailed(id: String) {
        if (prefs.getString(NPU_IN_PROGRESS_ID, null) == id || id.isNotBlank()) {
            val nextVerified = verifiedNpu().apply { remove(id) }
            val nextWarnings = warningNpu().apply { if (id.isNotBlank()) add(id) }
            prefs.edit()
                .remove(NPU_IN_PROGRESS_ID)
                .remove(BLOCKED_NPU_IDS)
                .putStringSet(NPU_VERIFIED_IDS, nextVerified)
                .putStringSet(NPU_WARNING_IDS, nextWarnings)
                .commit()
        }
    }
    fun markNpuSucceeded(id: String) {
        if (id.isBlank()) return
        val nextVerified = verifiedNpu().apply { add(id) }
        val nextWarnings = warningNpu().apply { remove(id) }
        val nextBlacklist = blacklistedBackends(id).apply { remove(InitCrashGuard.BACKEND_NPU) }
        val editor = prefs.edit()
            .remove(NPU_IN_PROGRESS_ID)
            .remove(BLOCKED_NPU_IDS)
            .putStringSet(NPU_VERIFIED_IDS, nextVerified)
            .putStringSet(NPU_WARNING_IDS, nextWarnings)
            .putStringSet(blacklistKey(id), nextBlacklist)
        if (getDemotedBackend(id) != null) {
            editor.remove(demotedKey(id))
        }
        editor.commit()
    }
    fun clearNpuBlock(id: String) {
        val nextWarnings = warningNpu().apply { remove(id) }
        val nextBlacklist = blacklistedBackends(id).apply { remove(InitCrashGuard.BACKEND_NPU) }
        prefs.edit()
            .remove(NPU_IN_PROGRESS_ID)
            .remove(BLOCKED_NPU_IDS)
            .putStringSet(NPU_WARNING_IDS, nextWarnings)
            .putStringSet(blacklistKey(id), nextBlacklist)
            .apply()
        if (getDemotedBackend(id) != null && InitCrashGuard.BACKEND_GPU !in nextBlacklist) {
            prefs.edit().remove(demotedKey(id)).commit()
        }
    }
    fun recordBackendDemotion(
        id: String,
        failedBackend: String,
        gpuSafe: Boolean,
        fromNativeCrash: Boolean = false
    ): String {
        require(id.isNotBlank())
        val normalized = failedBackend.trim().uppercase()
        val blacklist = blacklistedBackends(id)
        if (normalized == InitCrashGuard.BACKEND_NPU || normalized == InitCrashGuard.BACKEND_GPU) {
            blacklist.add(normalized)
        }
        val demotedTarget = when (normalized) {
            InitCrashGuard.BACKEND_NPU -> if (gpuSafe && InitCrashGuard.BACKEND_GPU !in blacklist) {
                InitCrashGuard.BACKEND_GPU
            } else {
                InitCrashGuard.BACKEND_CPU
            }
            InitCrashGuard.BACKEND_GPU -> InitCrashGuard.BACKEND_CPU
            else -> InitCrashGuard.BACKEND_CPU
        }
        val editor = prefs.edit()
            .putStringSet(blacklistKey(id), blacklist)
            .putString(demotedKey(id), demotedTarget)
        if (fromNativeCrash && (normalized == InitCrashGuard.BACKEND_NPU || normalized == InitCrashGuard.BACKEND_GPU)) {
            editor.putString(
                InitCrashGuard.KEY_FALLBACK_NOTICE,
                "Switched to $demotedTarget backend after previous $normalized initialization crash"
            )
        }
        check(editor.commit()) { "Could not record backend fallback state" }
        return demotedTarget
    }
    fun markBackendStarted(id: String, backend: String) {
        require(id.isNotBlank())
        val normalized = backend.trim().uppercase()
        when (normalized) {
            InitCrashGuard.BACKEND_NPU -> markNpuStarted(id)
            InitCrashGuard.BACKEND_GPU -> {
                check(
                    prefs.edit()
                        .putString(BACKEND_IN_PROGRESS_ID, id)
                        .putString(BACKEND_IN_PROGRESS_TYPE, InitCrashGuard.BACKEND_GPU)
                        .commit()
                ) { "Could not record GPU initialization" }
            }
            else -> markStarted(id, InitCrashGuard.BACKEND_CPU)
        }
    }
    fun markBackendFailed(id: String, backend: String) {
        val normalized = backend.trim().uppercase()
        when (normalized) {
            InitCrashGuard.BACKEND_NPU -> markNpuFailed(id)
            InitCrashGuard.BACKEND_GPU -> {
                if (prefs.getString(BACKEND_IN_PROGRESS_ID, null) == id) {
                    prefs.edit().remove(BACKEND_IN_PROGRESS_ID).remove(BACKEND_IN_PROGRESS_TYPE).commit()
                }
            }
            else -> markFailed(id)
        }
    }
    fun markBackendSucceeded(id: String, backend: String): Boolean {
        val normalized = backend.trim().uppercase()
        return when (normalized) {
            InitCrashGuard.BACKEND_NPU -> {
                markNpuSucceeded(id)
                false
            }
            InitCrashGuard.BACKEND_GPU -> {
                if (prefs.getString(BACKEND_IN_PROGRESS_ID, null) == id) {
                    val blacklist = blacklistedBackends(id).apply { remove(InitCrashGuard.BACKEND_GPU) }
                    val editor = prefs.edit()
                        .remove(BACKEND_IN_PROGRESS_ID)
                        .remove(BACKEND_IN_PROGRESS_TYPE)
                        .putStringSet(blacklistKey(id), blacklist)
                    if (getDemotedBackend(id) == InitCrashGuard.BACKEND_CPU && InitCrashGuard.BACKEND_NPU !in blacklist) {
                        editor.remove(demotedKey(id))
                    } else if (getDemotedBackend(id) == InitCrashGuard.BACKEND_CPU) {
                        editor.putString(demotedKey(id), InitCrashGuard.BACKEND_GPU)
                    }
                    editor.commit()
                }
                false
            }
            else -> markSucceeded(id)
        }
    }
    fun clearBackendFallback(id: String, backend: String? = null) {
        if (id.isBlank()) return
        val editor = prefs.edit()
        if (backend == null) {
            editor.remove(blacklistKey(id)).remove(demotedKey(id))
        } else {
            val normalized = backend.trim().uppercase()
            val nextBlacklist = blacklistedBackends(id).apply { remove(normalized) }
            editor.putStringSet(blacklistKey(id), nextBlacklist)
            val currentDemoted = getDemotedBackend(id)
            if (nextBlacklist.isEmpty()) {
                editor.remove(demotedKey(id))
            } else if (normalized == InitCrashGuard.BACKEND_GPU && currentDemoted == InitCrashGuard.BACKEND_CPU) {
                editor.putString(demotedKey(id), InitCrashGuard.BACKEND_GPU)
            } else if (normalized == InitCrashGuard.BACKEND_NPU && InitCrashGuard.BACKEND_GPU !in nextBlacklist) {
                editor.remove(demotedKey(id))
            }
        }
        editor.commit()
    }
    fun recoverNpuCrash(gpuSafe: Boolean = true): String? {
        val id = prefs.getString(NPU_IN_PROGRESS_ID, null) ?: return null
        val nextVerified = verifiedNpu().apply { remove(id) }
        val nextWarnings = warningNpu().apply { add(id) }
        check(
            prefs.edit()
                .remove(NPU_IN_PROGRESS_ID)
                .remove(BLOCKED_NPU_IDS)
                .putStringSet(NPU_VERIFIED_IDS, nextVerified)
                .putStringSet(NPU_WARNING_IDS, nextWarnings)
                .commit()
        ) {
            "Could not record NPU initialization recovery"
        }
        recordBackendDemotion(id, InitCrashGuard.BACKEND_NPU, gpuSafe = gpuSafe, fromNativeCrash = true)
        return id
    }
    fun recoverBackendCrash(gpuSafe: Boolean = true): String? {
        val id = prefs.getString(BACKEND_IN_PROGRESS_ID, null) ?: return null
        val backend = prefs.getString(BACKEND_IN_PROGRESS_TYPE, null) ?: InitCrashGuard.BACKEND_GPU
        check(
            prefs.edit()
                .remove(BACKEND_IN_PROGRESS_ID)
                .remove(BACKEND_IN_PROGRESS_TYPE)
                .commit()
        ) {
            "Could not clear backend initialization marker"
        }
        recordBackendDemotion(id, backend, gpuSafe = gpuSafe, fromNativeCrash = true)
        return id
    }
    private fun blocked() = prefs.getStringSet("blocked_model_ids", emptySet()).orEmpty().toMutableSet()
    private fun verified() = prefs.getStringSet("successful_retry_model_ids", emptySet()).orEmpty().toMutableSet()
    /** Blocked ids whose crash marker proved a CPU-only attempt; absent ids (including legacy blocks) are treated as possible GPU crashes. */
    private fun nonGpuCrashes() = prefs.getStringSet("non_gpu_crash_model_ids", emptySet()).orEmpty().toMutableSet()
    private fun legacyId(id: String) = id.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(128)
    fun isBlocked(id: String) = id.isNotBlank() && blocked().let { id in it || legacyId(id) in it }
    fun hasSuccessfulRetry(id: String) = !isBlocked(id) && id in verified()
    fun isRetryAuthorized(id: String) = id in authorized
    fun blockedCrashMayHaveUsedGpu(id: String) = isBlocked(id) && id !in nonGpuCrashes()
    fun authorizeRetry(id: String) { require(isBlocked(id)); authorized.add(id) }
    fun markStarted(id: String, backend: String = "") {
        require(id.isNotBlank())
        check(!isBlocked(id) || authorized.remove(id)) { "Choose Try Anyway before retrying a crashed model" }
        check(prefs.edit().putString("init_in_progress_model_id", id).putString(IN_PROGRESS_BACKEND, backend).commit()) {
            "Could not record model initialization"
        }
    }
    fun markFailed(id: String) {
        authorized.remove(id)
        if (prefs.getString("init_in_progress_model_id", null) == id) {
            prefs.edit().remove("init_in_progress_model_id").remove(IN_PROGRESS_BACKEND).commit() // A failed write leaves a conservative crash marker; cleanup must still run.
        }
    }
    fun markSucceeded(id: String): Boolean {
        if (prefs.getString("init_in_progress_model_id", null) != id) return false
        val wasBlocked = isBlocked(id)
        val blocked = blocked().apply { remove(id); remove(legacyId(id)) }
        val verified = verified().apply { if (wasBlocked) add(id) }
        val nonGpu = nonGpuCrashes().apply { remove(id) }
        check(prefs.edit().remove("init_in_progress_model_id").remove(IN_PROGRESS_BACKEND).putStringSet("blocked_model_ids", blocked)
            .putStringSet("successful_retry_model_ids", verified).putStringSet("non_gpu_crash_model_ids", nonGpu).commit()) {
            "Could not persist successful initialization"
        }
        authorized.remove(id)
        return wasBlocked
    }
    fun clearInterruptedNonCrashInit() {
        authorized.clear()
        prefs.edit()
            .remove("init_in_progress_model_id")
            .remove(IN_PROGRESS_BACKEND)
            .remove(NPU_IN_PROGRESS_ID)
            .remove(BACKEND_IN_PROGRESS_ID)
            .remove(BACKEND_IN_PROGRESS_TYPE)
            .commit()
    }
    fun recoverCrash(): String? {
        val id = prefs.getString("init_in_progress_model_id", null) ?: return null
        // Only an explicit CPU marker clears the GPU suspicion; blank (not recorded) and pre-upgrade markers stay conservative.
        val backend = prefs.getString(IN_PROGRESS_BACKEND, null)
        val blocked = blocked().apply { add(id) }
        val verified = verified().apply { remove(id) }
        val nonGpu = nonGpuCrashes().apply { if (backend == InitCrashGuard.BACKEND_CPU) add(id) else remove(id) }
        check(prefs.edit().remove("init_in_progress_model_id").remove(IN_PROGRESS_BACKEND).putStringSet("blocked_model_ids", blocked)
            .putStringSet("successful_retry_model_ids", verified).putStringSet("non_gpu_crash_model_ids", nonGpu).commit()) {
            "Could not record initialization crash"
        }
        authorized.remove(id)
        return id
    }
}
