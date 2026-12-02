package com.shounak.localmeshai.ai.voice

import com.shounak.localmeshai.ai.tts.SpeechHighlightState

/**
 * Snapshot produced by [AudioPacedVoiceCaptionTracker] for [com.shounak.localmeshai.models.state.VoiceModeUiState].
 */
internal data class AudioPacedCaptionSnapshot(
    val spokenDisplayText: String = "",
    val activeSentenceText: String = "",
    val activeWordRange: IntRange = IntRange.EMPTY,
    val activeSpeechChunk: String = ""
)

/**
 * Tracks Hands-Free Voice captions strictly against TinyVoca's hardware playback timeline
 * ([SpeechHighlightState] / `WordSampleSpan` + utterance completion) while keeping raw LLM
 * tokens decoupled from UI state.
 */
internal class AudioPacedVoiceCaptionTracker {

    private data class QueuedCaptionUtterance(
        val utteranceId: String,
        val displayText: String,
        var maxRevealedEnd: Int = 0,
        var completed: Boolean = false
    )

    private val lock = Any()
    private val queuedUtterances = ArrayList<QueuedCaptionUtterance>()
    private val committedSentences = ArrayList<String>()
    private var activeUtteranceId: String? = null
    private var lastSnapshot = AudioPacedCaptionSnapshot()

    fun reset(): AudioPacedCaptionSnapshot = synchronized(lock) {
        queuedUtterances.clear()
        committedSentences.clear()
        activeUtteranceId = null
        lastSnapshot = AudioPacedCaptionSnapshot()
        lastSnapshot
    }

    fun enqueueUtterance(utteranceId: String, displayText: String) {
        if (utteranceId.isBlank() || displayText.isBlank()) return
        synchronized(lock) {
            if (queuedUtterances.any { it.utteranceId == utteranceId }) return
            queuedUtterances.add(
                QueuedCaptionUtterance(
                    utteranceId = utteranceId,
                    displayText = displayText
                )
            )
        }
    }

    /**
     * Advances the visible caption exclusively up to the word reported by TinyVoca's playback sync.
     * Returns `null` if [highlight] does not belong to an utterance registered for the current turn.
     */
    fun onWordHighlight(highlight: SpeechHighlightState): AudioPacedCaptionSnapshot? = synchronized(lock) {
        val targetIdx = queuedUtterances.indexOfFirst { it.utteranceId == highlight.messageId }
        if (targetIdx < 0) return@synchronized null

        // If playback moved cleanly into a later utterance, commit any earlier queued ones first.
        commitPrefixThrough(targetIdx - 1)

        val currentIdx = queuedUtterances.indexOfFirst { it.utteranceId == highlight.messageId }
        if (currentIdx < 0) return@synchronized null
        val entry = queuedUtterances[currentIdx]
        val clampedStart = highlight.activeWordStart.coerceIn(0, entry.displayText.length)
        val clampedEnd = highlight.activeWordEnd.coerceIn(clampedStart, entry.displayText.length)
        if (clampedEnd > entry.maxRevealedEnd) {
            entry.maxRevealedEnd = clampedEnd
        }
        activeUtteranceId = entry.utteranceId

        val committedPrefix = joinCommittedPrefix()
        val revealedTail = entry.displayText.substring(0, entry.maxRevealedEnd.coerceIn(0, entry.displayText.length))
        val spokenDisplay = joinNonBlank(committedPrefix, revealedTail)
        val wordRangeInDisplay = if (clampedEnd > clampedStart) {
            val baseOffset = if (committedPrefix.isEmpty()) 0 else committedPrefix.length + 1
            (baseOffset + clampedStart) until (baseOffset + clampedEnd)
        } else {
            IntRange.EMPTY
        }

        lastSnapshot = AudioPacedCaptionSnapshot(
            spokenDisplayText = spokenDisplay,
            activeSentenceText = entry.displayText,
            activeWordRange = wordRangeInDisplay,
            activeSpeechChunk = entry.displayText
        )
        lastSnapshot
    }

    /**
     * Commits a finished utterance in full to the visible Voice transcript once hardware playback drains it.
     */
    fun onUtteranceCompleted(utteranceId: String): AudioPacedCaptionSnapshot? = synchronized(lock) {
        val targetIdx = queuedUtterances.indexOfFirst { it.utteranceId == utteranceId }
        if (targetIdx < 0) return@synchronized null

        commitPrefixThrough(targetIdx)
        if (activeUtteranceId == utteranceId) {
            activeUtteranceId = null
        }

        val committedText = joinCommittedPrefix()
        lastSnapshot = AudioPacedCaptionSnapshot(
            spokenDisplayText = committedText,
            activeSentenceText = "",
            activeWordRange = IntRange.EMPTY,
            activeSpeechChunk = ""
        )
        lastSnapshot
    }

    /**
     * Freezes captions immediately at the last word actually reached by `playbackHeadPosition`,
     * appending `…` if cut off mid-sentence (or while trailing TTS/LLM content remained unspoken).
     */
    fun interruptAndFreeze(hasMorePendingOrStreaming: Boolean = false): AudioPacedCaptionSnapshot = synchronized(lock) {
        val committedPrefix = joinCommittedPrefix()
        val activeEntry = activeUtteranceId?.let { id ->
            queuedUtterances.firstOrNull { it.utteranceId == id }
        } ?: queuedUtterances.firstOrNull { !it.completed && it.maxRevealedEnd > 0 }

        val frozenRaw = if (activeEntry != null && activeEntry.maxRevealedEnd > 0) {
            val revealed = activeEntry.displayText
                .substring(0, activeEntry.maxRevealedEnd.coerceIn(0, activeEntry.displayText.length))
                .trimEnd()
            val combined = joinNonBlank(committedPrefix, revealed)
            val cutMidSentence = activeEntry.maxRevealedEnd < activeEntry.displayText.trimEnd().length
            if ((cutMidSentence || hasMorePendingOrStreaming) && combined.isNotBlank()) {
                appendEllipsisIfNeeded(combined)
            } else {
                combined
            }
        } else if (hasMorePendingOrStreaming && committedPrefix.isNotBlank() && queuedUtterances.any { !it.completed }) {
            appendEllipsisIfNeeded(committedPrefix)
        } else {
            committedPrefix
        }

        queuedUtterances.clear()
        committedSentences.clear()
        if (frozenRaw.isNotBlank()) {
            committedSentences.add(frozenRaw)
        }
        activeUtteranceId = null

        lastSnapshot = AudioPacedCaptionSnapshot(
            spokenDisplayText = frozenRaw,
            activeSentenceText = "",
            activeWordRange = IntRange.EMPTY,
            activeSpeechChunk = ""
        )
        lastSnapshot
    }

    fun hasUncompletedUtterances(): Boolean = synchronized(lock) {
        queuedUtterances.any { !it.completed }
    }

    fun currentSnapshot(): AudioPacedCaptionSnapshot = synchronized(lock) { lastSnapshot }

    private fun commitPrefixThrough(inclusiveIndex: Int) {
        if (inclusiveIndex < 0) return
        val limit = inclusiveIndex.coerceAtMost(queuedUtterances.lastIndex)
        for (i in 0..limit) {
            val item = queuedUtterances[i]
            if (!item.completed) {
                item.completed = true
                if (item.displayText.isNotBlank()) {
                    committedSentences.add(item.displayText)
                }
            }
        }
        queuedUtterances.subList(0, limit + 1).clear()
    }

    private fun joinCommittedPrefix(): String =
        committedSentences.filter { it.isNotBlank() }.joinToString(" ")

    private fun joinNonBlank(prefix: String, tail: String): String = when {
        prefix.isBlank() -> tail
        tail.isBlank() -> prefix
        else -> "$prefix $tail"
    }

    private fun appendEllipsisIfNeeded(text: String): String {
        val trimmed = text.trimEnd()
        if (trimmed.isEmpty()) return ""
        val last = trimmed.last()
        return if (last == '…' || last == '.' || last == '!' || last == '?') {
            trimmed
        } else {
            "$trimmed…"
        }
    }
}
