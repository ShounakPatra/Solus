package com.shounak.localmeshai.ai.tts

import kotlin.math.roundToLong

/**
 * Sample-locked playback timeline entry for one spoken word at 24,000 Hz.
 */
data class WordSampleSpan(
    val word: MappedSpokenWord,
    val sentenceDisplayStart: Int,
    val sentenceDisplayEnd: Int,
    val startSample: Long,
    val endSample: Long,
    val utteranceId: String = ""
) {
    val sentenceRange: IntRange
        get() = if (sentenceDisplayStart >= 0 && sentenceDisplayEnd > sentenceDisplayStart) {
            sentenceDisplayStart until sentenceDisplayEnd
        } else {
            IntRange.EMPTY
        }
}

/**
 * Tracks which queued [utteranceId] owns a contiguous `[startSample, endSample)` slice in `AudioTrack`.
 */
data class PlaybackUtteranceSegment(
    val startSample: Long,
    val endSample: Long,
    val utteranceId: String
)

/**
 * Sample-exact word highlight snapshot emitted only when the active word changes.
 */
data class SpeechHighlightState(
    val messageId: String,
    val activeWordStart: Int,
    val activeWordEnd: Int,
    val activeSentenceRange: IntRange,
    val wordIndex: Int = 0,
    val word: String = ""
)

/**
 * Builds sample timelines from TinyVoca `durations` tensors (`frames * 256` samples at 24 kHz)
 * with proportional phoneme-count fallback, and performs O(log W) binary-search lookup
 * against hardware `AudioTrack.getPlaybackHeadPosition()` sample counts.
 */
object SpeechTimelineBuilder {
    const val HOP_SAMPLES = 256L
    const val SAMPLE_RATE = 24_000

    /**
     * Converts [utterance] word phoneme ranges + ONNX [durations] (`int64 [N]` frame counts)
     * into cumulative sample intervals offset by [cumulativeSampleOffset].
     *
     * When [durations] is null or length-mismatched (e.g., custom checkpoints omitting `durations`),
     * falls back cleanly to proportional phoneme-count spacing over [audioSampleCount].
     */
    fun buildUtteranceSpans(
        utterance: PhonemizedUtterance,
        durations: LongArray?,
        audioSampleCount: Long,
        cumulativeSampleOffset: Long = 0L,
        utteranceId: String = ""
    ): List<WordSampleSpan> {
        val tokenCount = utterance.tokenIds.size
        if (tokenCount == 0 || utterance.wordRanges.isEmpty()) return emptyList()

        val clampedAudioSamples = audioSampleCount.coerceAtLeast(0L)
        val prefixSamples = LongArray(tokenCount + 1)
        if (durations != null && durations.size == tokenCount) {
            var acc = 0L
            for (i in 0 until tokenCount) {
                prefixSamples[i] = acc
                val frames = durations[i].coerceAtLeast(0L)
                acc += frames * HOP_SAMPLES
            }
            prefixSamples[tokenCount] = acc
            if (clampedAudioSamples > 0L && acc > 0L && acc != clampedAudioSamples) {
                val scale = clampedAudioSamples.toDouble() / acc.toDouble()
                for (i in 1 until tokenCount) {
                    val scaled = (prefixSamples[i].toDouble() * scale).roundToLong()
                    prefixSamples[i] = scaled.coerceIn(prefixSamples[i - 1], clampedAudioSamples)
                }
                prefixSamples[tokenCount] = clampedAudioSamples
            }
        } else {
            for (i in 0..tokenCount) {
                prefixSamples[i] = ((i.toDouble() / tokenCount.toDouble()) * clampedAudioSamples).roundToLong()
            }
        }

        val spans = ArrayList<WordSampleSpan>(utterance.wordRanges.size)
        for (range in utterance.wordRanges) {
            val pStart = range.phonemeStart.coerceIn(0, tokenCount)
            val pEnd = range.phonemeEnd.coerceIn(pStart, tokenCount)
            val localStart = prefixSamples[pStart]
            val localEnd = prefixSamples[pEnd]
            if (localEnd > localStart) {
                spans.add(
                    WordSampleSpan(
                        word = range.word,
                        sentenceDisplayStart = utterance.sentenceDisplayStart,
                        sentenceDisplayEnd = utterance.sentenceDisplayEnd,
                        startSample = cumulativeSampleOffset + localStart,
                        endSample = cumulativeSampleOffset + localEnd,
                        utteranceId = utteranceId
                    )
                )
            }
        }
        return spans
    }

    /**
     * Builds the full timeline for a multi-utterance message where each utterance's sample
     * offsets are shifted strictly by the actual cumulative PCM sample count written to AudioTrack.
     */
    fun buildMessageTimeline(
        utterancesWithDurations: List<Triple<PhonemizedUtterance, LongArray?, Long>>
    ): List<WordSampleSpan> {
        val result = ArrayList<WordSampleSpan>()
        var cumulativeSamples = 0L
        for ((utterance, durations, audioSamples) in utterancesWithDurations) {
            val spans = buildUtteranceSpans(
                utterance = utterance,
                durations = durations,
                audioSampleCount = audioSamples,
                cumulativeSampleOffset = cumulativeSamples
            )
            result.addAll(spans)
            cumulativeSamples += audioSamples.coerceAtLeast(0L)
        }
        return result
    }

    /**
     * Binary searches sorted [PlaybackUtteranceSegment]s for the utterance owning [sampleIndex].
     */
    fun findSegmentAtSample(
        segments: List<PlaybackUtteranceSegment>,
        sampleIndex: Long
    ): PlaybackUtteranceSegment? {
        if (segments.isEmpty() || sampleIndex < 0L) return null
        if (sampleIndex < segments.first().startSample || sampleIndex >= segments.last().endSample) {
            return null
        }

        var low = 0
        var high = segments.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val candidate = segments[mid]
            when {
                sampleIndex < candidate.startSample -> high = mid - 1
                sampleIndex >= candidate.endSample -> low = mid + 1
                else -> return candidate
            }
        }
        return null
    }

    /**
     * Binary searches a sorted [WordSampleSpan] timeline for the word active at [sampleIndex].
     * Returns `null` during leading/trailing silence or inter-word pauses (`[endSample, nextStart)`).
     */
    fun findWordAtSample(
        timeline: List<WordSampleSpan>,
        sampleIndex: Long
    ): WordSampleSpan? {
        if (timeline.isEmpty() || sampleIndex < 0L) return null
        if (sampleIndex < timeline.first().startSample || sampleIndex >= timeline.last().endSample) {
            return null
        }

        var low = 0
        var high = timeline.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val candidate = timeline[mid]
            when {
                sampleIndex < candidate.startSample -> high = mid - 1
                sampleIndex >= candidate.endSample -> low = mid + 1
                else -> return candidate
            }
        }
        return null
    }
}
