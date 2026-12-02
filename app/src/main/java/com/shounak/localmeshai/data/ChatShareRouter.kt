package com.shounak.localmeshai.data

import com.shounak.localmeshai.ui.viewmodels.ChatSession
import com.shounak.localmeshai.ui.viewmodels.VisionChatSession

/**
 * Pure routing decision for incoming shared chats so neither MainActivity nor Compose code
 * duplicates `sid` matching logic.
 */
sealed interface ChatShareRouteDecision {
    data class OpenExisting(val kind: ChatKind, val sessionId: String) : ChatShareRouteDecision
    data class PromptImport(val payload: SharedChatPayload) : ChatShareRouteDecision
}

object ChatShareRouter {
    fun route(
        payload: SharedChatPayload,
        textSessions: List<ChatSession>,
        visionSessions: List<VisionChatSession>
    ): ChatShareRouteDecision {
        val normalizedSid = payload.sid.trim()
        val matchedText = textSessions.firstOrNull {
            it.id == normalizedSid || it.sourceSessionId == normalizedSid
        }
        if (matchedText != null) {
            return ChatShareRouteDecision.OpenExisting(ChatKind.Text, matchedText.id)
        }
        val matchedVision = visionSessions.firstOrNull {
            it.id == normalizedSid || it.sourceSessionId == normalizedSid
        }
        if (matchedVision != null) {
            return ChatShareRouteDecision.OpenExisting(ChatKind.Vision, matchedVision.id)
        }
        return ChatShareRouteDecision.PromptImport(payload)
    }
}
