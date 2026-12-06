package com.meapet.mobile.chat

internal class UnstoredChatInputException(message: String) : IllegalStateException(message)

internal class RetryTargetUnavailableException(message: String) : IllegalStateException(message)

/** One retry/regenerate target, resolved using message identity rather than UI position. */
internal data class RetryTurnSelection(
    val turnId: String,
    val anchor: ChatMessage?,
    val members: List<ChatMessage>,
) {
    val attachmentMessages: List<ChatMessage> get() = members.filter { it.attachment != null }
}

/** Old unlinked rows must never be guessed into a different turn. */
internal fun List<ChatMessage>.selectRetryTurn(targetId: String): RetryTurnSelection? {
    val target = singleOrNull { it.id == targetId } ?: return null
    if ((!target.isUser && !target.isAssistant) || target.summary || target.isStreaming) return null
    val turnId = when {
        target.isUser && target.attachment == null -> target.id
        else -> target.turnId?.takeIf { it.isNotBlank() } ?: return null
    }
    val members = filter { it.id == turnId || it.turnId == turnId }
    val anchor = members.singleOrNull { it.id == turnId && it.isUser && it.attachment == null }
    // A live attachment or a reply may refer to a deleted anchor. Don't repurpose a different row
    // or any uncertain part of an imported turn in that case.
    if (members.any { it.isUser && it.attachment == null && it.id != turnId }) return null
    if (members.any { it.id == turnId && it != anchor }) return null
    if (members.map { it.id }.toSet().size != members.size) return null
    if (members.any { it.attachment != null && it.id != it.attachment.id }) return null
    if (anchor == null && members.none { it.attachment != null }) return null

    // Legacy rows with no turn id cannot be associated reliably. Detect uncertainty instead of
    // silently resending just the text or deleting an unknown old reply. Position is used only to
    // refuse an ambiguous operation, never to select any row for a retry.
    if (anchor != null) {
        val following = drop(indexOf(anchor) + 1).takeWhile { !it.isUser || it.attachment != null }
        if (following.any { it.turnId.isNullOrBlank() && (it.attachment != null || (it.isAssistant && !it.summary) || it.isTool) }) {
            return null
        }
    }
    return RetryTurnSelection(turnId, anchor, members)
}
