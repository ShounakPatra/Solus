package com.shounak.localmeshai.features

import org.json.JSONArray
import org.json.JSONObject

data class RagPassage(
    val documentId: String,
    val documentName: String,
    val chunkIndex: Int,
    val text: String,
    val sectionHeading: String? = null,
    val blockType: String = "text",
    val pageIdx: Int? = null,
    val mediaPath: String? = null
) {
    fun toJson() = JSONObject().apply {
        put("documentId", documentId); put("documentName", documentName)
        put("chunkIndex", chunkIndex); put("text", text)
        sectionHeading?.takeIf { it.isNotBlank() }?.let { put("sectionHeading", it) }
        if (blockType != "text" && blockType.isNotBlank()) put("blockType", blockType)
        pageIdx?.let { put("pageIdx", it) }
        mediaPath?.takeIf { it.isNotBlank() }?.let { put("mediaPath", it) }
    }

    companion object {
        fun encode(items: List<RagPassage>) = JSONArray().apply { items.forEach { put(it.toJson()) } }
        fun decode(array: JSONArray?): List<RagPassage> = if (array == null) emptyList() else
            (0 until array.length()).map { array.getJSONObject(it).let { json ->
                RagPassage(
                    documentId = json.getString("documentId"),
                    documentName = json.getString("documentName"),
                    chunkIndex = json.getInt("chunkIndex"),
                    text = json.getString("text"),
                    sectionHeading = json.optString("sectionHeading").takeIf { s -> s.isNotBlank() },
                    blockType = json.optString("blockType", "text").trim().lowercase().ifBlank { "text" },
                    pageIdx = if (json.has("pageIdx") && !json.isNull("pageIdx")) json.optInt("pageIdx", -1).takeIf { p -> p >= 0 } else null,
                    mediaPath = json.optString("mediaPath").takeIf { m -> m.isNotBlank() }
                )
            } }
    }
}
