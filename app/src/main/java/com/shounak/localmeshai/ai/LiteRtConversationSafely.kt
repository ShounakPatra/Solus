package com.shounak.localmeshai.ai

import android.util.Log
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.shounak.localmeshai.utils.ThinkingModeConfig
import kotlin.coroutines.cancellation.CancellationException

internal fun buildLiteRtConversationCandidates(config: ConversationConfig): List<ConversationConfig> = buildList {
    add(config)
    if (config.speculativeDecodingConfig != null) {
        add(config.copy(speculativeDecodingConfig = null))
    }
    if (config.thinkingConfig != null) {
        // Keep extraContext intact first: dropping both at once can cause Jinja undefined-value template errors.
        add(config.copy(thinkingConfig = null))
    }
    if (config.prefillPrefaceOnInit) {
        add(config.copy(prefillPrefaceOnInit = false, thinkingConfig = null))
    }
    if (config.extraContext.isEmpty()) {
        add(
            config.copy(
                thinkingConfig = null,
                prefillPrefaceOnInit = false,
                extraContext = ThinkingModeConfig.liteRtExtraContext(false)
            )
        )
    } else {
        add(
            config.copy(
                thinkingConfig = null,
                prefillPrefaceOnInit = false,
                extraContext = emptyMap()
            )
        )
    }
    if (config.tools.isNotEmpty()) {
        add(
            ConversationConfig(
                systemInstruction = config.systemInstruction,
                initialMessages = config.initialMessages,
                maxOutputToken = config.maxOutputToken,
                extraContext = ThinkingModeConfig.liteRtExtraContext(false)
            )
        )
        add(
            ConversationConfig(
                systemInstruction = config.systemInstruction,
                initialMessages = config.initialMessages,
                maxOutputToken = config.maxOutputToken
            )
        )
    }
    add(ConversationConfig(maxOutputToken = config.maxOutputToken, extraContext = ThinkingModeConfig.liteRtExtraContext(false)))
    add(ConversationConfig(maxOutputToken = config.maxOutputToken))
    add(ConversationConfig())
}.distinct()

internal inline fun <T> createLiteRtConversationWithRetries(
    config: ConversationConfig,
    tag: String,
    noinline shouldCancel: () -> Boolean = { false },
    crossinline onFallbackAttempt: (Int, ConversationConfig) -> Unit = { index, candidate ->
        runCatching {
            Log.w(
                tag,
                "Retrying LiteRT createConversation fallback #$index " +
                    "(thinking=${candidate.thinkingConfig != null}, " +
                    "extraKeys=${candidate.extraContext.keys}, " +
                    "tools=${candidate.tools.size}, " +
                    "prefill=${candidate.prefillPrefaceOnInit})"
            )
        }
    },
    crossinline create: (ConversationConfig) -> T
): T {
    val candidates = buildLiteRtConversationCandidates(config)
    var lastFailure: Exception? = null
    for ((index, candidate) in candidates.withIndex()) {
        try {
            if (index > 0) onFallbackAttempt(index, candidate)
            return create(candidate)
        } catch (failure: Exception) {
            if (failure is CancellationException || shouldCancel()) throw failure
            lastFailure = failure
        }
    }
    throw requireNotNull(lastFailure)
}

internal fun createLiteRtConversationSafely(
    engine: Engine,
    config: ConversationConfig,
    tag: String,
    shouldCancel: () -> Boolean = { false }
): Conversation = createLiteRtConversationWithRetries(
    config = config,
    tag = tag,
    shouldCancel = shouldCancel,
    create = { candidate -> engine.createConversation(candidate) }
)

internal data class LiteRtConversationInitResult(
    val conversation: Conversation,
    val prefacePrefilled: Boolean
)

/**
 * Attempts to prefill the conversation preface (system turn + tool schemas) during load when [prefill] is true,
 * tracking whether the winning candidate actually had [ConversationConfig.prefillPrefaceOnInit] enabled.
 * Falls back cleanly to lazy prefill if the backend rejects prefill-on-init.
 */
internal fun createLiteRtConversationWithOptionalPrefill(
    engine: Engine,
    config: ConversationConfig,
    prefill: Boolean,
    thinkingFallback: Boolean? = null,
    tag: String,
    shouldCancel: () -> Boolean = { false }
): LiteRtConversationInitResult {
    if (!prefill) {
        return LiteRtConversationInitResult(
            conversation = createLiteRtConversationSafely(engine, config, tag, shouldCancel),
            prefacePrefilled = false
        )
    }
    val effectiveThinking = config.thinkingConfig
        ?: thinkingFallback?.let { com.google.ai.edge.litertlm.ThinkingConfig(enableThinking = it) }
    val prefillConfig = config.copy(prefillPrefaceOnInit = true, thinkingConfig = effectiveThinking)
    return createLiteRtConversationWithRetries(
        config = prefillConfig,
        tag = tag,
        shouldCancel = shouldCancel,
        create = { candidate ->
            LiteRtConversationInitResult(
                conversation = engine.createConversation(candidate),
                prefacePrefilled = candidate.prefillPrefaceOnInit
            )
        }
    )
}
