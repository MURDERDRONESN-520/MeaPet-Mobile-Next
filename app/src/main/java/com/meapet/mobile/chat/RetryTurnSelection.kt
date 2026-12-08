/*
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 MuXue
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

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
