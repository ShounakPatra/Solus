package com.shounak.localmeshai.ai

import android.util.Log
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.shounak.localmeshai.utils.ThinkingTextUtils
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Adapter bridging LiteRT-LM's native [MessageCallback] API to structured response accumulation.
 *
 * Guarantees:
 * 1. Appends each [Content.Text] to the primary answer accumulator in order.
 * 2. Accumulates named channels (e.g. thought/reasoning) separately from the primary answer.
 * 3. Never treats an empty message or channel-only message as a reset.
 * 4. Discards late events arriving after completion, cancellation, or attempt superseding.
 * 5. Yields structured snapshots on each new text chunk.
 */
class LiteRtStreamAdapter(
    val requestId: String,
    val attemptId: Int = 1,
    @Suppress("unused")
    private val thinkingMode: Boolean = true,
    private val onFirstToken: (() -> Unit)? = null,
    private val onDelta: ((String) -> Unit)? = null,
    private val onSnapshot: ((StructuredResponseSnapshot) -> Unit)? = null,
    reasoningChannelKeys: Set<String> = emptySet()
) : MessageCallback {

    companion object {
        private const val TAG = "LiteRtStreamAdapter"
        private val REASONING_CHANNEL_KEYS = setOf("thought", "reasoning", "thinking", "analysis")
    }

    private val reasoningKeys = REASONING_CHANNEL_KEYS + reasoningChannelKeys.map { it.lowercase() }
    private val lock = Any()
    private val answerBuffer = StringBuilder()
    private val reasoningBuffer = StringBuilder()
    private val namedChannels = mutableMapOf<String, StringBuilder>()
    /** Channel keys seen this request, logged once each for on-device confirmation. */
    private val seenChannelKeys = linkedSetOf<String>()
    private var hasPossibleTag = false
    private var cachedAnswer = ""
    private var cachedReasoning = ""
    private var channelsDirty = false
    private var cachedChannels: Map<String, String> = emptyMap()
    private var lastSnapshot: StructuredResponseSnapshot = StructuredResponseSnapshot(
        requestId = requestId,
        attemptId = attemptId,
        revision = 0,
        answerText = "",
        reasoningText = "",
        isThinkingActive = false,
        channels = emptyMap()
    )

    private val revisionCounter = AtomicInteger(0)
    private val callbackCounter = AtomicInteger(0)
    val callbackCount: Int get() = callbackCounter.get()
    val tokenCount: Int get() = callbackCounter.get()
    private val isCompleted = AtomicBoolean(false)
    private val isCancelled = AtomicBoolean(false)
    private val completionDeferred = CompletableDeferred<StructuredResponseSnapshot>()
    private val firstTokenReported = AtomicBoolean(false)

    @Volatile private var isThinkingOpen = false
    @Volatile private var hasEmittedThinkingStart = false
    @Volatile private var hasEmittedThinkingEnd = false

    var terminalError: Throwable? = null
        private set

    override fun onMessage(message: Message) {
        if (isCompleted.get() || isCancelled.get()) {
            return
        }

        var newAnswerDelta = ""
        var newReasoningDelta = ""
        var snapshot: StructuredResponseSnapshot? = null
        var emitFirstToken = false

        synchronized(lock) {
            if (isCompleted.get() || isCancelled.get()) return

            val prevAnswer = lastSnapshot.answerText
            val prevReasoning = lastSnapshot.reasoningText
            var rawAnswerAppended = false
            var rawReasoningAppended = false

            // 1. Process regular contents
            val contentsList = message.contents.contents.orEmpty()
            for (content in contentsList) {
                if (content is Content.Text) {
                    val text = content.text
                    if (text.isNotEmpty()) {
                        if (!hasPossibleTag && (text.indexOf('<') >= 0 || text.indexOf('[') >= 0)) hasPossibleTag = true
                        answerBuffer.append(text)
                        newAnswerDelta = if (newAnswerDelta.isEmpty()) text else newAnswerDelta + text
                        rawAnswerAppended = true
                    }
                }
            }

            // 2. Process named channels (e.g. thought/reasoning)
            val channelsMap = message.channels.orEmpty()
            for ((key, value) in channelsMap) {
                if (seenChannelKeys.add(key)) {
                    val isReasoning = reasoningKeys.contains(key.lowercase())
                    Log.d(TAG, "req=$requestId attempt=$attemptId channel key=\"$key\" reasoning=$isReasoning " +
                        "chars=${value.length}")
                }
                if (value.isNotEmpty()) {
                    val buf = namedChannels.getOrPut(key) { StringBuilder() }
                    buf.append(value)
                    channelsDirty = true
                    if (reasoningKeys.contains(key.lowercase())) {
                        reasoningBuffer.append(value)
                        newReasoningDelta = if (newReasoningDelta.isEmpty()) value else newReasoningDelta + value
                        rawReasoningAppended = true
                    }
                }
            }

            val hasContent = rawAnswerAppended || rawReasoningAppended
            if (rawReasoningAppended) isThinkingOpen = true
            val rev = revisionCounter.incrementAndGet()
            val normalized = if (!hasPossibleTag && !isCompleted.get() && !isCancelled.get()) {
                // Fast O(1) path: no '<' tag anywhere in answerBuffer, so skip full-buffer regex parsing.
                if (rawAnswerAppended) cachedAnswer = if (prevAnswer.isEmpty()) newAnswerDelta else prevAnswer + newAnswerDelta
                if (rawReasoningAppended) cachedReasoning = if (prevReasoning.isEmpty()) newReasoningDelta else prevReasoning + newReasoningDelta
                if (rawAnswerAppended && cachedAnswer.isNotEmpty()) isThinkingOpen = false
                if (channelsDirty) {
                    cachedChannels = namedChannels.mapValues { it.value.toString() }
                    channelsDirty = false
                }
                StructuredResponseSnapshot(
                    requestId = requestId,
                    attemptId = attemptId,
                    revision = rev,
                    answerText = cachedAnswer,
                    reasoningText = cachedReasoning,
                    isThinkingActive = isThinkingOpen,
                    channels = cachedChannels
                )
            } else {
                val parsed = snapshotLocked(rev)
                if (rawAnswerAppended && parsed.answerText.isNotEmpty()) isThinkingOpen = false
                newAnswerDelta = if (parsed.answerText.startsWith(prevAnswer)) parsed.answerText.substring(prevAnswer.length) else ""
                newReasoningDelta = if (parsed.reasoningText.startsWith(prevReasoning)) parsed.reasoningText.substring(prevReasoning.length) else ""
                parsed
            }
            lastSnapshot = normalized
            if (hasContent) {
                callbackCounter.incrementAndGet()
                emitFirstToken = firstTokenReported.compareAndSet(false, true)
            }
            if (onSnapshot != null) snapshot = normalized
        }

        if (emitFirstToken) onFirstToken?.invoke()
        publishDeltas(newAnswerDelta, newReasoningDelta)
        snapshot?.let { onSnapshot?.invoke(it) }
    }

    private fun publishDeltas(newAnswerDelta: String, newReasoningDelta: String) {
        if (newReasoningDelta.isNotEmpty()) {
            if (!hasEmittedThinkingStart) {
                hasEmittedThinkingStart = true
                onDelta?.invoke("<think>\n")
            }
            onDelta?.invoke(newReasoningDelta)
        }
        if (newAnswerDelta.isNotEmpty()) {
            if (hasEmittedThinkingStart && !hasEmittedThinkingEnd) {
                hasEmittedThinkingEnd = true
                onDelta?.invoke("\n</think>\n\n")
            }
            onDelta?.invoke(newAnswerDelta)
        }
    }

    override fun onDone() {
        terminate()
    }

    override fun onError(throwable: Throwable) {
        terminate(throwable)
    }

    fun cancel(conversation: Conversation? = null) {
        synchronized(lock) {
            if (isCompleted.get() || !isCancelled.compareAndSet(false, true)) return
        }
        // Native cancellation can synchronously call back. Reject those callbacks without
        // holding the lock, and cancel native work before waking the awaiting owner.
        try { conversation?.cancelProcess() } catch (_: Throwable) {}
        terminate(CancellationException("LiteRT inference cancelled"), cancelled = true)
    }

    private fun terminate(error: Throwable? = null, cancelled: Boolean = false): Boolean = synchronized(lock) {
        if (isCompleted.get() || (isCancelled.get() && !cancelled)) return false
        val previous = lastSnapshot
        isCancelled.set(cancelled)
        isCompleted.set(true)
        if (!cancelled) terminalError = error
        isThinkingOpen = false
        val rev = revisionCounter.incrementAndGet()
        val finalSnapshot = snapshotLocked(rev)
        lastSnapshot = finalSnapshot
        Log.d(TAG, "req=$requestId attempt=$attemptId end=${if (cancelled) "cancelled" else if (error != null) "error" else "done"} " +
            "callbacks=${callbackCounter.get()} channelKeys=$seenChannelKeys thinkingMode=$thinkingMode " +
            "answerChars=${finalSnapshot.answerText.length} reasoningChars=${finalSnapshot.reasoningText.length}")
        try {
            publishDeltas(
                if (finalSnapshot.answerText.startsWith(previous.answerText)) finalSnapshot.answerText.substring(previous.answerText.length) else "",
                if (finalSnapshot.reasoningText.startsWith(previous.reasoningText)) finalSnapshot.reasoningText.substring(previous.reasoningText.length) else ""
            )
            if (hasEmittedThinkingStart && !hasEmittedThinkingEnd) {
                hasEmittedThinkingEnd = true
                onDelta?.invoke("\n</think>")
            }
            onSnapshot?.invoke(finalSnapshot)
        } finally {
            if (error == null) completionDeferred.complete(finalSnapshot)
            else completionDeferred.completeExceptionally(error)
        }
        true
    }

    private fun parseRawLocked(): com.shounak.localmeshai.utils.ParsedThinkingContent {
        val raw = answerBuffer.toString()
        val doneNormally = isCompleted.get() && !isCancelled.get() && terminalError == null
        val text = if (isCompleted.get()) raw else ThinkingTextUtils.holdIncompleteTag(raw)
        return ThinkingTextUtils.parse(
            text = text,
            allowActiveThinking = !doneNormally,
            recoverUnclosedOnCompletion = doneNormally
        )
    }

    private fun snapshotLocked(rev: Int = revisionCounter.get()): StructuredResponseSnapshot {
        if (channelsDirty) {
            cachedChannels = namedChannels.mapValues { it.value.toString() }
            channelsDirty = false
        }
        if (!hasPossibleTag) {
            cachedAnswer = answerBuffer.toString()
            cachedReasoning = reasoningBuffer.toString()
            return StructuredResponseSnapshot(
                requestId = requestId,
                attemptId = attemptId,
                revision = rev,
                answerText = cachedAnswer,
                reasoningText = cachedReasoning,
                isThinkingActive = isThinkingOpen && !isCompleted.get() && !isCancelled.get(),
                channels = cachedChannels
            )
        }
        val parsed = parseRawLocked()
        // Native reasoning channels take precedence over a duplicated tagged envelope.
        val reasoning = reasoningBuffer.toString().ifEmpty { parsed.thinkingText.orEmpty() }
        cachedAnswer = parsed.finalResponseText
        cachedReasoning = reasoning
        return StructuredResponseSnapshot(
            requestId = requestId,
            attemptId = attemptId,
            revision = rev,
            answerText = cachedAnswer,
            reasoningText = cachedReasoning,
            isThinkingActive = (parsed.isThinkingActive || isThinkingOpen) && !isCompleted.get() && !isCancelled.get(),
            channels = cachedChannels
        )
    }

    fun currentSnapshot(): StructuredResponseSnapshot = synchronized(lock) { snapshotLocked() }

    suspend fun awaitDone(): StructuredResponseSnapshot {
        return completionDeferred.await()
    }
}
