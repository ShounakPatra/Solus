package com.shounak.localmeshai.utils

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Device-local crash records survive retries; only complete runtime initialization clears them. */
object InitCrashGuard {
    private const val PREFS_NAME = "init_crash_guard"
    private const val KEY_LAST_CRASH_MESSAGE = "last_crash_message"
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
    /** True when [modelId] is blocked and its recorded crash was (or, for pre-backend markers, may have been) a GPU attempt. */
    @Synchronized fun blockedCrashMayHaveUsedGpu(context: Context, modelId: String) = state(context).blockedCrashMayHaveUsedGpu(modelId)
    const val BACKEND_NPU = "NPU"
    const val BACKEND_GPU = "GPU"
    const val BACKEND_CPU = "CPU"
    @Synchronized fun checkAndRecoverCrash(context: Context): String? {
        val npuCrashId = state(context).recoverNpuCrash()
        val id = state(context).recoverCrash() ?: return npuCrashId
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
        prefs.edit()
            .remove(NPU_IN_PROGRESS_ID)
            .remove(BLOCKED_NPU_IDS)
            .putStringSet(NPU_VERIFIED_IDS, nextVerified)
            .putStringSet(NPU_WARNING_IDS, nextWarnings)
            .commit()
    }
    fun clearNpuBlock(id: String) {
        val nextWarnings = warningNpu().apply { remove(id) }
        prefs.edit().remove(NPU_IN_PROGRESS_ID).remove(BLOCKED_NPU_IDS).putStringSet(NPU_WARNING_IDS, nextWarnings).commit()
    }
    fun recoverNpuCrash(): String? {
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
