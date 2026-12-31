package com.shounak.localmeshai.ai

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Detects a reply that stopped making progress so the UI can end it with an error and reset the
 * stop button, instead of showing "generating" forever.
 *
 * Any sign of life ([touch]) resets the clock. Before the first visible output the limit is long,
 * because loading a prompt on a slow phone can legitimately take minutes; once text is streaming
 * the limit is shorter.
 */
class GenerationWatchdog(
    private val clock: () -> Long,
    private val limitBeforeOutputMs: Long = DEFAULT_LIMIT_BEFORE_OUTPUT_MS,
    private val limitAfterOutputMs: Long = DEFAULT_LIMIT_AFTER_OUTPUT_MS
) {
    private val lastActivityAt = AtomicLong(clock())
    private val sawOutput = AtomicBoolean(false)
    private val tripped = AtomicBoolean(false)

    fun touch(isOutput: Boolean = false) {
        if (isOutput) sawOutput.set(true)
        lastActivityAt.set(clock())
    }

    /** True once the generation has been silent for longer than its limit. */
    fun isStalled(): Boolean {
        val limit = if (sawOutput.get()) limitAfterOutputMs else limitBeforeOutputMs
        return clock() - lastActivityAt.get() > limit
    }

    /** Returns true exactly once, the first time a stall is seen. */
    fun tripIfStalled(): Boolean = isStalled() && tripped.compareAndSet(false, true)

    val hasTripped: Boolean get() = tripped.get()

    companion object {
        const val DEFAULT_LIMIT_BEFORE_OUTPUT_MS = 10 * 60_000L
        const val DEFAULT_LIMIT_AFTER_OUTPUT_MS = 3 * 60_000L
        const val STALL_MESSAGE = "The model stopped responding, so this reply was ended. You can retry."
    }
}
