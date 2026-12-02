// Copyright 2026 Daisuke Majima. All Rights Reserved.
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.
// =============================================================================

package com.shounak.localmeshai.ai.image.bonsai

/**
 * Prompt token counting and refusal rules enforcing the 244-token prompt window
 * (256-token encoder sequence minus template tokens).
 */
object PromptRules {
    const val EMPTY_TEXT = "Type a prompt first."

    val MAX_BODY_TOKENS = QwenTokenizer.SEQ_LEN - 1 - QwenTokenizer.SUFFIX_IDS.size

    private const val USER_PREFIX = "user\n"

    class Count(val tokens: Int, val max: Int) {
        val fits: Boolean get() = tokens <= max
    }

    /** Counts the trimmed prompt, matching what the pipeline run sees. */
    fun count(prompt: String, tokenizer: QwenTokenizer): Count {
        val text = prompt.trim()
        val prefix = tokenizer.encode(USER_PREFIX).size
        val body = if (text.isEmpty()) prefix else tokenizer.encode(USER_PREFIX + text).size
        return Count(body - prefix, MAX_BODY_TOKENS - prefix)
    }

    /** Why generation cannot start with [prompt], or null when valid. */
    fun refusal(prompt: String, tokenizer: QwenTokenizer): String? {
        if (prompt.isBlank()) return EMPTY_TEXT
        val c = count(prompt, tokenizer)
        return if (c.fits) null else tooLongText(c)
    }

    fun counterText(c: Count): String = if (c.fits) "${c.tokens} / ${c.max} tokens" else tooLongText(c)

    fun tooLongText(c: Count): String = "${c.tokens} / ${c.max} tokens: too long, shorten the prompt"
}
