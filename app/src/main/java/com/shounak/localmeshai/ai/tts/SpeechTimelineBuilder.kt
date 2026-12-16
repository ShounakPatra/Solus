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
 * Result of trimming leading/trailing silence from synthesized float PCM while preserving exact
 * leading-sample trim offsets so timeline spans can stay sample-aligned.
 */
data class SilenceTrimResult(
    val samples: FloatArray,
    val leadingTrimmedSamples: Long,
    val untrimmedSampleCount: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SilenceTrimResult) return false
        return samples.contentEquals(other.samples) &&
            leadingTrimmedSamples == other.leadingTrimmedSamples &&
            untrimmedSampleCount == other.untrimmedSampleCount
    }

    override fun hashCode(): Int {
        var result = samples.contentHashCode()
        result = 31 * result + leadingTrimmedSamples.hashCode()
        result = 31 * result + untrimmedSampleCount.hashCode()
        return result
    }
}

/**
 * Builds sample timelines from TinyVoca `durations` tensors (`frames * 256` samples at 24 kHz)
 * with Double-precision cumulative sums, PCM-length normalization, leading-silence trim offset
 * compensation, and proportional phoneme-count fallback, plus O(log W) binary-search lookup
 * against latency-compensated AudioTrack sample positions.
 */
object SpeechTimelineBuilder {
    const val HOP_SAMPLES = 256L
    const val SAMPLE_RATE = 24_000

    /**
     * Converts [utterance] word phoneme ranges + ONNX [durations] (`int64 [N]` frame counts)
     * into cumulative sample intervals offset by [cumulativeSampleOffset].
     */
    fun buildUtteranceSpans(
        utterance: PhonemizedUtterance,
        durations: LongArray?,
        audioSampleCount: Long,
        cumulativeSampleOffset: Long = 0L,
        utteranceId: String = "",
        leadingTrimmedSamples: Long = 0L,
        untrimmedAudioSampleCount: Long = audioSampleCount + leadingTrimmedSamples.coerceAtLeast(0L)
    ): List<WordSampleSpan> {
        val doubleDurations = durations?.let { DoubleArray(it.size) { i -> it[i].toDouble() } }
        return buildUtteranceSpansInternal(
            utterance = utterance,
            durations = doubleDurations,
            audioSampleCount = audioSampleCount,
            cumulativeSampleOffset = cumulativeSampleOffset,
            utteranceId = utteranceId,
            leadingTrimmedSamples = leadingTrimmedSamples,
            untrimmedAudioSampleCount = untrimmedAudioSampleCount
        )
    }

    /**
     * Overload accepting fractional frame [durations] (`DoubleArray`) so cumulative sums are
     * preserved in Double precision prior to boundary rounding.
     */
    fun buildUtteranceSpans(
        utterance: PhonemizedUtterance,
        durations: DoubleArray,
        audioSampleCount: Long,
        cumulativeSampleOffset: Long = 0L,
        utteranceId: String = "",
        leadingTrimmedSamples: Long = 0L,
        untrimmedAudioSampleCount: Long = audioSampleCount + leadingTrimmedSamples.coerceAtLeast(0L)
    ): List<WordSampleSpan> {
        return buildUtteranceSpansInternal(
            utterance = utterance,
            durations = durations,
            audioSampleCount = audioSampleCount,
            cumulativeSampleOffset = cumulativeSampleOffset,
            utteranceId = utteranceId,
            leadingTrimmedSamples = leadingTrimmedSamples,
            untrimmedAudioSampleCount = untrimmedAudioSampleCount
        )
    }

    private fun buildUtteranceSpansInternal(
        utterance: PhonemizedUtterance,
        durations: DoubleArray?,
        audioSampleCount: Long,
        cumulativeSampleOffset: Long,
        utteranceId: String,
        leadingTrimmedSamples: Long,
        untrimmedAudioSampleCount: Long
    ): List<WordSampleSpan> {
        val tokenCount = utterance.tokenIds.size
        if (tokenCount == 0 || utterance.wordRanges.isEmpty()) return emptyList()

        val clampedAudioSamples = audioSampleCount.coerceAtLeast(0L)
        val clampedTrimmedLead = leadingTrimmedSamples.coerceAtLeast(0L)
        val rawTotalSamples = untrimmedAudioSampleCount.coerceAtLeast(clampedAudioSamples)

        val prefixSamples = LongArray(tokenCount + 1)
        if (durations != null && durations.size == tokenCount) {
            val cumulativeRawSamples = DoubleArray(tokenCount + 1)
            var accSamples = 0.0
            for (i in 0 until tokenCount) {
                cumulativeRawSamples[i] = accSamples
                val frames = durations[i].coerceAtLeast(0.0)
                accSamples += frames * HOP_SAMPLES.toDouble()
            }
            cumulativeRawSamples[tokenCount] = accSamples

            val scale = if (rawTotalSamples > 0L && accSamples > 0.0) {
                rawTotalSamples.toDouble() / accSamples
            } else {
                1.0
            }
            prefixSamples[0] = 0L
            for (i in 1..tokenCount) {
                val scaledRaw = (cumulativeRawSamples[i] * scale).roundToLong()
                val shifted = (scaledRaw - clampedTrimmedLead).coerceIn(prefixSamples[i - 1], clampedAudioSamples)
                prefixSamples[i] = shifted
            }
        } else {
            prefixSamples[0] = 0L
            for (i in 1..tokenCount) {
                val scaledRaw = ((i.toDouble() / tokenCount.toDouble()) * rawTotalSamples.toDouble()).roundToLong()
                val shifted = (scaledRaw - clampedTrimmedLead).coerceIn(prefixSamples[i - 1], clampedAudioSamples)
                prefixSamples[i] = shifted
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
     * Trims leading and trailing low-amplitude silence while preserving the exact leading sample
     * trim count so downstream [buildUtteranceSpans] shifts stay sample-exact.
     */
    fun trimSilenceWithOffset(
        samples: FloatArray,
        thresholdAbs: Float = 0.002f,
        preservePaddingSamples: Int = 256
    ): SilenceTrimResult {
        if (samples.isEmpty()) {
            return SilenceTrimResult(samples, 0L, 0L)
        }
        var firstNonSilent = -1
        for (i in samples.indices) {
            if (kotlin.math.abs(samples[i]) > thresholdAbs) {
                firstNonSilent = i
                break
            }
        }
        if (firstNonSilent < 0) {
            return SilenceTrimResult(samples, 0L, samples.size.toLong())
        }
        var lastNonSilent = firstNonSilent
        for (i in samples.lastIndex downTo firstNonSilent) {
            if (kotlin.math.abs(samples[i]) > thresholdAbs) {
                lastNonSilent = i
                break
            }
        }
        val trimStart = (firstNonSilent - preservePaddingSamples).coerceAtLeast(0)
        val trimEndExclusive = (lastNonSilent + 1 + preservePaddingSamples).coerceAtMost(samples.size)
        if (trimStart == 0 && trimEndExclusive == samples.size) {
            return SilenceTrimResult(samples, 0L, samples.size.toLong())
        }
        return SilenceTrimResult(
            samples = samples.copyOfRange(trimStart, trimEndExclusive),
            leadingTrimmedSamples = trimStart.toLong(),
            untrimmedSampleCount = samples.size.toLong()
        )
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
     * Builds the full timeline for a multi-utterance message using fractional Double frame durations.
     */
    fun buildMessageTimelineDoubles(
        utterancesWithDurations: List<Triple<PhonemizedUtterance, DoubleArray?, Long>>
    ): List<WordSampleSpan> {
        val result = ArrayList<WordSampleSpan>()
        var cumulativeSamples = 0L
        for ((utterance, durations, audioSamples) in utterancesWithDurations) {
            val spans = buildUtteranceSpansInternal(
                utterance = utterance,
                durations = durations,
                audioSampleCount = audioSamples,
                cumulativeSampleOffset = cumulativeSamples,
                utteranceId = "",
                leadingTrimmedSamples = 0L,
                untrimmedAudioSampleCount = audioSamples.coerceAtLeast(0L)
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
