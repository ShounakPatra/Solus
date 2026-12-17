package com.shounak.localmeshai.rag.embedding

import com.shounak.localmeshai.ai.CandleBridge
import java.io.File

/** Turns document or query text into token ids for an embedding graph. */
interface EmbeddingTokenizer {
    /**
     * Returns at most the tokenizer's token budget. With [addSpecialTokens], the ids are wrapped
     * in the model's own special tokens (for example [CLS] and [SEP] for BERT).
     */
    fun encode(text: String, addSpecialTokens: Boolean): IntArray

    /** Frees native resources. Safe to call more than once. */
    fun close() {}
}

/** Vocabulary format of a model's tokenizer file, derived from the file name. */
enum class TokenizerFormat {
    /** BERT WordPiece `vocab.txt`, used by potion-base-2M. */
    WORDPIECE_VOCAB,

    /** Hugging Face `tokenizer.json` (SentencePiece/Unigram or BPE), run by the Rust `tokenizers` crate. */
    TOKENIZER_JSON;

    companion object {
        fun fromFileName(name: String): TokenizerFormat =
            if (name.endsWith(".json", ignoreCase = true)) TOKENIZER_JSON else WORDPIECE_VOCAB
    }
}

/** Pure-Kotlin WordPiece path. Behaviour is identical to calling [WordPieceTokenizer] directly. */
internal class WordPieceEmbeddingTokenizer(private val tokenizer: WordPieceTokenizer) : EmbeddingTokenizer {
    override fun encode(text: String, addSpecialTokens: Boolean): IntArray =
        tokenizer.encode(text, addSpecialTokens)
}

/**
 * Hugging Face `tokenizer.json`, loaded through the app's native Candle bridge. The native handle
 * is freed by [close]; the owning engine closes it whenever it releases its ORT session.
 */
internal class TokenizerJsonEmbeddingTokenizer private constructor(
    private var handle: Long,
    private val maxTokens: Int
) : EmbeddingTokenizer {

    override fun encode(text: String, addSpecialTokens: Boolean): IntArray {
        val current = handle
        check(current != 0L) { "Embedding tokenizer is closed" }
        val ids = if (addSpecialTokens) {
            CandleBridge.encode(current, text)
        } else {
            CandleBridge.encodeRendered(current, text)
        }
        return truncate(ids, keepSpecialSuffix = addSpecialTokens)
    }

    override fun close() {
        val current = handle
        handle = 0L
        if (current != 0L) CandleBridge.close(current)
    }

    /** Keeps the first [maxTokens] ids; with special tokens the final [SEP]-style id is kept as the last one. */
    private fun truncate(ids: IntArray, keepSpecialSuffix: Boolean): IntArray {
        if (ids.size <= maxTokens) return ids
        if (!keepSpecialSuffix) return ids.copyOf(maxTokens)
        return IntArray(maxTokens).also { out ->
            System.arraycopy(ids, 0, out, 0, maxTokens - 1)
            out[maxTokens - 1] = ids[ids.size - 1]
        }
    }

    companion object {
        /**
         * Opens [tokenizerFile], which must be named `tokenizer.json`. The Rust loader reads that file
         * from its parent directory, so the folder must hold only this model's files.
         */
        fun open(tokenizerFile: File, maxTokens: Int): TokenizerJsonEmbeddingTokenizer {
            require(tokenizerFile.name == "tokenizer.json") { "Expected tokenizer.json, found ${tokenizerFile.name}" }
            require(tokenizerFile.isFile) { "Embedding tokenizer is missing: ${tokenizerFile.name}" }
            require(maxTokens >= 2) { "maxTokens must leave room for special tokens" }
            val directory = requireNotNull(tokenizerFile.parentFile) { "tokenizer.json has no parent folder" }
            val handle = CandleBridge.create(directory.absolutePath, emptyArray(), maxTokens)
            check(handle != 0L) { "Could not load tokenizer.json" }
            return TokenizerJsonEmbeddingTokenizer(handle, maxTokens)
        }
    }
}
