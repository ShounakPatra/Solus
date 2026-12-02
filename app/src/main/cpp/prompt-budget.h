#pragma once
#include <algorithm>
#include <cstdint>
#include <string>
#include <vector>

inline constexpr uint32_t kMinOutputTokenReserve = 128u;

inline uint32_t output_token_reserve(uint32_t context, int requested) {
    const uint32_t output = requested > 0 ? static_cast<uint32_t>(requested) : 1024u;
    return std::min(output, std::max(kMinOutputTokenReserve, context / 4));
}

inline uint32_t shrink_output_token_reserve(size_t prompt_tokens, uint32_t context, uint32_t current_reserve, uint32_t min_reserve = kMinOutputTokenReserve) {
    if (prompt_tokens + current_reserve <= static_cast<size_t>(context)) {
        return current_reserve;
    }
    if (prompt_tokens + min_reserve <= static_cast<size_t>(context)) {
        const size_t available = static_cast<size_t>(context) - prompt_tokens;
        return static_cast<uint32_t>(std::min<size_t>(current_reserve, std::max<size_t>(min_reserve, available)));
    }
    return 0u;
}

// Count non-system messages in the oldest complete turn; never include the current user.
inline size_t oldest_history_turn_size(const std::vector<std::string> & roles) {
    size_t latest_user = roles.size();
    for (size_t i = 0; i < roles.size(); ++i) if (roles[i] == "user") latest_user = i;
    size_t first = 0;
    while (first < roles.size() && roles[first] == "system") ++first;
    if (first >= latest_user) return 0;
    size_t end = first + 1;
    while (end < latest_user && roles[end] != "user") ++end;
    size_t count = 0;
    for (size_t i = first; i < end; ++i) if (roles[i] != "system") ++count;
    return count;
}

inline bool trim_lowest_ranked_rag_chunk(std::string & text) {
    const std::string header = "[Relevant Document Context]";
    const std::string footer = "[End of Document Context]";
    const size_t ctx_start = text.find(header);
    if (ctx_start == std::string::npos) return false;
    const size_t ctx_end = text.find(footer, ctx_start);
    if (ctx_end == std::string::npos) return false;

    const std::string chunk_marker = "--- Document:";
    const size_t first_chunk = text.find(chunk_marker, ctx_start);
    if (first_chunk == std::string::npos || first_chunk >= ctx_end) return false;
    const size_t last_chunk = text.rfind(chunk_marker, ctx_end);
    if (last_chunk == std::string::npos || last_chunk < first_chunk) return false;

    if (last_chunk > first_chunk) {
        size_t erase_from = last_chunk;
        while (erase_from > first_chunk && (text[erase_from - 1] == '\n' || text[erase_from - 1] == '\r')) {
            --erase_from;
        }
        text.erase(erase_from, ctx_end - erase_from);
        if (erase_from < text.size() && text[erase_from] != '\n') {
            text.insert(erase_from, "\n");
        }
        return true;
    }

    // Only one chunk left: drop the entire RAG context wrapper + instruction preamble up to user query.
    size_t block_end = ctx_end + footer.size();
    const size_t instr = text.find("Instruction: Use the document context above", block_end);
    if (instr != std::string::npos) {
        const size_t after_instr = text.find("\n\n", instr);
        if (after_instr != std::string::npos) {
            block_end = after_instr + 2;
        }
    } else {
        while (block_end < text.size() && (text[block_end] == '\n' || text[block_end] == '\r')) {
            ++block_end;
        }
    }
    text.erase(ctx_start, block_end - ctx_start);
    return true;
}

inline bool limit_attached_document(std::string & text, size_t limit) {
    const size_t header = text.find("--- ATTACHED DOCUMENT:");
    if (header == std::string::npos) return false;
    const size_t start_line = text.find('\n', header);
    if (start_line == std::string::npos) return false;
    const size_t start = start_line + 1;
    const size_t end = text.find("\n--- END ATTACHED DOCUMENT ---", start);
    if (end == std::string::npos || end - start <= limit) return false;
    size_t cut = start + limit;
    while (cut > start && (static_cast<unsigned char>(text[cut]) & 0xc0) == 0x80) --cut;
    text.replace(cut, end - cut, "\n[Document excerpt limited by context capacity]");
    return true;
}
