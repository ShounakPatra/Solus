package com.shounak.localmeshai.utils

import com.shounak.localmeshai.ai.ShutdownResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class RegistrationToken(val id: String = java.util.UUID.randomUUID().toString())

enum class ModelRuntimeOwner { Chat, Vision, Benchmark }

/**
 * Coordinates single active model runtime ownership across Chat and Vision.
 * Protects lifecycle operations through a single admission gate and eliminates competing mutexes.
 */
object ModelRuntimeCoordinator {
    private val lock = Any()
    private val operations = Mutex()
    internal val shutdownScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _isRuntimeBusy = MutableStateFlow(false)
    val isRuntimeBusy: StateFlow<Boolean> = _isRuntimeBusy.asStateFlow()

    private data class Registration(
        val token: RegistrationToken,
        val stop: () -> Unit,
        val release: suspend () -> ShutdownResult,
        val loadedModelIdentity: (() -> String)? = null,
        val stableModelIdProvider: (() -> String)? = null,
        val modelPathProvider: (() -> String)? = null,
        val loadOperationIdProvider: (() -> String)? = null,
        val isInitializingProvider: (() -> Boolean)? = null,
        var onReleased: ((RegistrationToken) -> Unit)?
    )
    private val registrations = mutableMapOf<ModelRuntimeOwner, Registration>()
    private var activeOwner: ModelRuntimeOwner? = null
    private val _activeOwnerFlow = MutableStateFlow<ModelRuntimeOwner?>(null)
    val activeOwnerFlow: StateFlow<ModelRuntimeOwner?> = _activeOwnerFlow.asStateFlow()

    fun getActiveOwner(): ModelRuntimeOwner? = synchronized(lock) { activeOwner }

    private fun setActiveOwnerLocked(owner: ModelRuntimeOwner?) {
        activeOwner = owner
        _activeOwnerFlow.value = owner
    }

    fun register(
        owner: ModelRuntimeOwner,
        onReleased: ((RegistrationToken) -> Unit)? = null,
        loadedModelIdentity: (() -> String)? = null,
        stableModelIdProvider: (() -> String)? = null,
        modelPathProvider: (() -> String)? = null,
        loadOperationIdProvider: (() -> String)? = null,
        isInitializingProvider: (() -> Boolean)? = null,
        requestStop: () -> Unit = {},
        release: suspend () -> ShutdownResult
    ): RegistrationToken {
        val token = RegistrationToken()
        synchronized(lock) {
            registrations[owner] = Registration(
                token = token,
                stop = requestStop,
                release = release,
                loadedModelIdentity = loadedModelIdentity,
                stableModelIdProvider = stableModelIdProvider,
                modelPathProvider = modelPathProvider,
                loadOperationIdProvider = loadOperationIdProvider,
                isInitializingProvider = isInitializingProvider,
                onReleased = onReleased
            )
        }
        return token
    }

    fun getActiveStableModelId(owner: ModelRuntimeOwner): String? = synchronized(lock) {
        if (activeOwner == owner) registrations[owner]?.stableModelIdProvider?.invoke()?.ifBlank { null } else null
    }

    fun getActiveModelPath(owner: ModelRuntimeOwner): String? = synchronized(lock) {
        if (activeOwner == owner) registrations[owner]?.modelPathProvider?.invoke()?.ifBlank { null } else null
    }

    fun getActiveLoadOperationId(owner: ModelRuntimeOwner): String? = synchronized(lock) {
        if (activeOwner == owner) registrations[owner]?.loadOperationIdProvider?.invoke()?.ifBlank { null } else null
    }

    fun getActiveToken(owner: ModelRuntimeOwner): RegistrationToken? = synchronized(lock) {
        if (activeOwner == owner) registrations[owner]?.token else null
    }

    fun getActiveLoadedModelId(owner: ModelRuntimeOwner): String? = synchronized(lock) {
        if (activeOwner == owner) registrations[owner]?.loadedModelIdentity?.invoke() else null
    }

    fun unregister(owner: ModelRuntimeOwner, token: RegistrationToken? = null): Boolean {
        synchronized(lock) {
            val current = registrations[owner]
            if (current != null && (token == null || current.token == token)) {
                registrations.remove(owner)
                if (activeOwner == owner) {
                    setActiveOwnerLocked(null)
                    _isRuntimeBusy.value = false
                }
                return true
            }
            return false
        }
    }

    fun setReleasedCallback(owner: ModelRuntimeOwner, onReleased: ((RegistrationToken) -> Unit)?) {
        synchronized(lock) { registrations[owner]?.onReleased = onReleased }
    }

    /**
     * Non-blocking stop request to the specified owner bypassing the operation gate.
     */
    fun requestStop(owner: ModelRuntimeOwner) {
        val reg = synchronized(lock) { registrations[owner] }
        reg?.stop?.invoke()
    }

    /**
     * Non-blocking stop request to the currently active runtime owner bypassing the operation gate.
     */
    fun requestActiveStop() {
        val reg = synchronized(lock) { activeOwner?.let { registrations[it] } }
        reg?.stop?.invoke()
    }

    suspend fun <T> withRuntime(owner: ModelRuntimeOwner, block: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            operations.withLock {
                val (previousOwner, previousReg, callbackToFire) = run {
                    val current = synchronized(lock) { activeOwner }
                    if (current != null && current != owner) {
                        val reg = synchronized(lock) { registrations[current] }
                        Triple(current, reg, reg?.onReleased to reg?.token)
                    } else {
                        Triple(null, null, null)
                    }
                }

                if (previousReg != null) {
                    previousReg.stop()
                    val shutdownResult = withTimeoutOrNull(25_000L) {
                        try {
                            previousReg.release()
                        } catch (e: Throwable) {
                            ShutdownResult.Failed(e)
                        }
                    } ?: ShutdownResult.TimedOut

                    when (shutdownResult) {
                        is ShutdownResult.Success, is ShutdownResult.StaleNoOp -> Unit
                        is ShutdownResult.TimedOut -> throw IllegalStateException(
                            "Timed out unloading the previous ${previousOwner ?: "active"} model before switching to $owner. Please wait a moment or restart Solus and try again."
                        )
                        is ShutdownResult.Failed -> {
                            val detail = shutdownResult.error.message?.takeIf { it.isNotBlank() }
                                ?: shutdownResult.error.javaClass.simpleName
                            throw IllegalStateException(
                                "Could not switch from ${previousOwner ?: "previous model"} to $owner: $detail",
                                shutdownResult.error
                            )
                        }
                    }
                }

                synchronized(lock) {
                    setActiveOwnerLocked(owner)
                }

                // Fire release callback strictly outside lock
                callbackToFire?.first?.let { cb ->
                    callbackToFire.second?.let { tok -> cb.invoke(tok) }
                }

                _isRuntimeBusy.value = true
                try {
                    block()
                } finally {
                    _isRuntimeBusy.value = false
                }
            }
        }

    suspend fun activate(owner: ModelRuntimeOwner) = withRuntime(owner) { Unit }

    fun clear(owner: ModelRuntimeOwner) {
        synchronized(lock) {
            if (activeOwner == owner) {
                setActiveOwnerLocked(null)
                _isRuntimeBusy.value = false
            }
        }
    }

    fun isActive(owner: ModelRuntimeOwner): Boolean = synchronized(lock) { activeOwner == owner }

    fun isInitializing(owner: ModelRuntimeOwner): Boolean = synchronized(lock) {
        registrations[owner]?.isInitializingProvider?.invoke() == true
    }

    suspend fun releaseIfActive(
        owner: ModelRuntimeOwner,
        expectedModelId: String = "",
        expectedModelPath: String = "",
        expectedLoadOperationId: String = "",
        expectedToken: RegistrationToken? = null,
        currentLoadedModelIdProvider: (() -> String)? = null
    ): ShutdownResult = withContext(Dispatchers.IO) {
        fun matchesIdentity(reg: Registration): Boolean {
            val regStableId = reg.stableModelIdProvider?.invoke().orEmpty()
            val regPath = reg.modelPathProvider?.invoke().orEmpty()
            val regOpId = reg.loadOperationIdProvider?.invoke().orEmpty()
            val fallbackId = currentLoadedModelIdProvider?.invoke() ?: reg.loadedModelIdentity?.invoke().orEmpty()

            if (expectedLoadOperationId.isNotBlank()) {
                if (regOpId.isBlank() || regOpId != expectedLoadOperationId) return false
            }

            if (expectedModelId.isNotBlank()) {
                val matchesId = (regStableId.isNotBlank() && regStableId == expectedModelId) ||
                    (fallbackId.isNotBlank() && fallbackId == expectedModelId) ||
                    (regPath.isNotBlank() && regPath == expectedModelId)
                if (!matchesId) return false
            }

            if (expectedModelPath.isNotBlank()) {
                val matchesPath = (regPath.isNotBlank() && regPath == expectedModelPath) ||
                    (fallbackId.isNotBlank() && fallbackId == expectedModelPath)
                if (!matchesPath) return false
            }

            return true
        }

        val reg = synchronized(lock) {
            if (activeOwner != owner) return@withContext ShutdownResult.StaleNoOp
            val currentReg = registrations[owner] ?: return@withContext ShutdownResult.StaleNoOp
            if (expectedToken != null && currentReg.token != expectedToken) {
                return@withContext ShutdownResult.StaleNoOp
            }
            if (!matchesIdentity(currentReg)) {
                return@withContext ShutdownResult.StaleNoOp
            }
            currentReg
        }

        reg.stop()
        operations.withLock {
            val isStillOwner = synchronized(lock) { activeOwner == owner }
            if (!isStillOwner) return@withLock ShutdownResult.StaleNoOp

            val currentReg = synchronized(lock) { registrations[owner] }
                ?: return@withLock ShutdownResult.StaleNoOp
            if (expectedToken != null && currentReg.token != expectedToken) {
                return@withLock ShutdownResult.StaleNoOp
            }

            if (!matchesIdentity(currentReg)) {
                return@withLock ShutdownResult.StaleNoOp
            }

            val shutdownResult = withTimeoutOrNull(10_000L) {
                try {
                    reg.release()
                } catch (e: Throwable) {
                    ShutdownResult.Failed(e)
                }
            } ?: ShutdownResult.TimedOut

            if (shutdownResult.isSuccess) {
                synchronized(lock) {
                    if (activeOwner == owner) {
                        setActiveOwnerLocked(null)
                        _isRuntimeBusy.value = false
                    }
                }
                reg.onReleased?.invoke(reg.token)
            }
            shutdownResult
        }
    }

    fun isModelOrPathActive(
        modelId: String?,
        candidatePaths: Collection<String> = emptyList()
    ): Boolean {
        val registeredActive = synchronized(lock) {
            val activeReg = activeOwner?.let { registrations[it] }
            val toInspect = buildList {
                if (activeReg != null) add(activeReg)
                registrations.values.forEach { if (it !== activeReg) add(it) }
            }
            toInspect.any { reg -> matchesTarget(reg, modelId, candidatePaths) }
        }
        return registeredActive || com.shounak.localmeshai.ai.SharedRequestCoordinator.isFallbackModelOrPathActive(modelId, candidatePaths)
    }

    private fun pathsOverlap(pathA: String, pathB: String): Boolean {
        if (pathA.isBlank() || pathB.isBlank()) return false
        return runCatching {
            val pA = java.io.File(pathA).canonicalFile.toPath().normalize()
            val pB = java.io.File(pathB).canonicalFile.toPath().normalize()
            pA == pB || pA.startsWith(pB) || pB.startsWith(pA)
        }.getOrElse {
            val normA = pathA.replace('\\', '/').trimEnd('/')
            val normB = pathB.replace('\\', '/').trimEnd('/')
            normA == normB || normA.startsWith("$normB/") || normB.startsWith("$normA/")
        }
    }

    private fun matchesTarget(
        reg: Registration,
        modelId: String?,
        candidatePaths: Collection<String>
    ): Boolean {
        val stableId = reg.stableModelIdProvider?.invoke().orEmpty()
        val regPath = reg.modelPathProvider?.invoke().orEmpty()
        val legacyIdentity = reg.loadedModelIdentity?.invoke().orEmpty()

        if (!modelId.isNullOrBlank()) {
            if (stableId == modelId || regPath == modelId || legacyIdentity == modelId) {
                return true
            }
        }
        return candidatePaths.any { candidate ->
            candidate.isNotBlank() && (
                (regPath.isNotBlank() && pathsOverlap(regPath, candidate)) ||
                    (legacyIdentity.isNotBlank() && pathsOverlap(legacyIdentity, candidate))
                )
        }
    }

    /**
     * Synchronously stops and releases any runtime owner whose loaded model ID or path overlaps
     * [modelId] or [candidatePaths] before deleting or overwriting files on disk.
     */
    suspend fun releaseMatchingModel(
        modelId: String?,
        candidatePaths: Collection<String> = emptyList()
    ): ShutdownResult = withContext(Dispatchers.IO) {
        val matchingBeforeLock = synchronized(lock) {
            registrations.entries
                .filter { (_, reg) -> matchesTarget(reg, modelId, candidatePaths) }
                .map { it.key to it.value }
        }
        val fallbackActiveBefore = com.shounak.localmeshai.ai.SharedRequestCoordinator.isFallbackModelOrPathActive(modelId, candidatePaths)
        if (matchingBeforeLock.isEmpty() && !fallbackActiveBefore) {
            return@withContext ShutdownResult.Success
        }

        matchingBeforeLock.forEach { (_, reg) -> reg.stop() }

        operations.withLock {
            val targets = synchronized(lock) {
                registrations.entries
                    .filter { (_, reg) -> matchesTarget(reg, modelId, candidatePaths) }
                    .map { it.key to it.value }
            }
            val callbacksToFire = mutableListOf<Pair<((RegistrationToken) -> Unit), RegistrationToken>>()
            var aggregateResult: ShutdownResult = ShutdownResult.Success

            for ((owner, target) in targets) {
                val res = withTimeoutOrNull(25_000L) {
                    try {
                        target.release()
                    } catch (e: Throwable) {
                        ShutdownResult.Failed(e)
                    }
                } ?: ShutdownResult.TimedOut

                if (res !is ShutdownResult.Success && res !is ShutdownResult.StaleNoOp) {
                    if (aggregateResult is ShutdownResult.Success) {
                        aggregateResult = res
                    }
                } else {
                    synchronized(lock) {
                        if (activeOwner == owner) {
                            setActiveOwnerLocked(null)
                            _isRuntimeBusy.value = false
                        }
                    }
                    target.onReleased?.let { cb -> callbacksToFire.add(cb to target.token) }
                }
            }

            if (com.shounak.localmeshai.ai.SharedRequestCoordinator.isFallbackModelOrPathActive(modelId, candidatePaths)) {
                val fallbackRes = withTimeoutOrNull(25_000L) {
                    com.shounak.localmeshai.ai.SharedRequestCoordinator.releaseFallbackChatRuntime(modelId, candidatePaths)
                } ?: ShutdownResult.TimedOut
                if (fallbackRes !is ShutdownResult.Success && fallbackRes !is ShutdownResult.StaleNoOp && aggregateResult is ShutdownResult.Success) {
                    aggregateResult = fallbackRes
                }
            }

            callbacksToFire.forEach { (cb, tok) -> cb.invoke(tok) }
            aggregateResult
        }
    }

    suspend fun releaseAll(
        excludingOwner: ModelRuntimeOwner? = null
    ): ShutdownResult = withContext(Dispatchers.IO) {
        // 1. Signal stop to registered runtimes outside operationGate
        val targets = synchronized(lock) {
            registrations.entries
                .filter { (owner, _) -> excludingOwner == null || owner != excludingOwner }
                .map { it.value }
        }
        val shouldReleaseFallback = excludingOwner == null || excludingOwner != ModelRuntimeOwner.Chat
        val fallbackActiveBefore = shouldReleaseFallback && com.shounak.localmeshai.ai.SharedRequestCoordinator.isFallbackModelOrPathActive(null)
        if (targets.isEmpty() && !fallbackActiveBefore) {
            return@withContext ShutdownResult.Success
        }
        targets.forEach { it.stop() }

        // 2. Acquire single operation gate
        operations.withLock {
            val callbacksToFire = mutableListOf<Pair<((RegistrationToken) -> Unit), RegistrationToken>>()
            var aggregateResult: ShutdownResult = ShutdownResult.Success

            for (target in targets) {
                val res = withTimeoutOrNull(25_000L) {
                    try {
                        target.release()
                    } catch (e: Throwable) {
                        ShutdownResult.Failed(e)
                    }
                } ?: ShutdownResult.TimedOut

                if (res !is ShutdownResult.Success && res !is ShutdownResult.StaleNoOp) {
                    if (aggregateResult is ShutdownResult.Success) {
                        aggregateResult = res
                    }
                } else {
                    target.onReleased?.let { cb -> callbacksToFire.add(cb to target.token) }
                }
            }

            if (shouldReleaseFallback && com.shounak.localmeshai.ai.SharedRequestCoordinator.isFallbackModelOrPathActive(null)) {
                val fallbackRes = withTimeoutOrNull(25_000L) {
                    com.shounak.localmeshai.ai.SharedRequestCoordinator.releaseFallbackChatRuntime()
                } ?: ShutdownResult.TimedOut
                if (fallbackRes !is ShutdownResult.Success && fallbackRes !is ShutdownResult.StaleNoOp && aggregateResult is ShutdownResult.Success) {
                    aggregateResult = fallbackRes
                }
            }

            if (aggregateResult is ShutdownResult.Success) {
                synchronized(lock) {
                    if (excludingOwner == null || activeOwner != excludingOwner) {
                        setActiveOwnerLocked(null)
                        _isRuntimeBusy.value = false
                    }
                }
            }

            // Fire release callbacks outside lock
            callbacksToFire.forEach { (cb, tok) -> cb.invoke(tok) }

            aggregateResult
        }
    }

    /**
     * Awaits a pending runtime [releaseJob] up to [timeoutMs].
     * Re-throws outer coroutine cancellation ([kotlinx.coroutines.CancellationException]) instead
     * of misclassifying caller cancellation as a shutdown timeout.
     */
    suspend fun awaitReleaseJob(releaseJob: Job?, timeoutMs: Long = 30_000L): Boolean {
        if (releaseJob == null || releaseJob.isCompleted) return true
        return withTimeoutOrNull(timeoutMs) {
            releaseJob.join()
            true
        } ?: false
    }
}
