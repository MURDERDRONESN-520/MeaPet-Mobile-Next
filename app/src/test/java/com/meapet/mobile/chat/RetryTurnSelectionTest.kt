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

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RetryTurnSelectionTest {
    private val question = ChatMessage(ChatRole.user, "describe both", id = "question", failed = true)
    private val images = listOf("first", "second").map { id ->
        ChatMessage(
            role = ChatRole.user, content = "$id.jpg", id = id, failed = true, turnId = question.id,
            attachment = AttachmentRef(id, AttachmentKind.IMAGE, "$id.jpg", "image/jpeg"),
        )
    }
    private val reply = ChatMessage(ChatRole.assistant, "reply", id = "reply", turnId = question.id)
    private val later = ChatMessage(ChatRole.user, "another turn", id = "later")

    @Test
    fun retryFromLastAttachmentOrReplyResolvesEntireTurn() {
        val history = listOf(question) + images + listOf(reply, later)
        for (target in listOf(question.id, images.last().id, reply.id)) {
            val turn = checkNotNull(history.selectRetryTurn(target))
            assertEquals(question, turn.anchor)
            assertEquals(listOf(question) + images + reply, turn.members)
            assertEquals(images, turn.attachmentMessages)
        }
    }

    @Test
    fun missingQuestionDoesNotBorrowTextFromAnotherTurn() {
        val turn = checkNotNull((listOf(later) + images).selectRetryTurn(images.last().id))
        assertEquals(question.id, turn.turnId)
        assertNull(turn.anchor)
        assertEquals(images, turn.members)
    }

    @Test
    fun cannotMistakeUnlinkedLegacyAttachmentForQuestionOrSendItAsAnotherUser() {
        val orphan = images.first().copy(turnId = null, failed = false)
        val legacy = listOf(question, orphan, reply.copy(turnId = null))
        assertNull(legacy.selectRetryTurn(orphan.id))
        assertNull(legacy.selectRetryTurn(question.id))
        assertNull(legacy.selectRetryTurn(reply.id))

        val manager = ConversationManager()
        manager.addMessages(legacy + later)
        assertTrue(manager.getMessages().any { it.id == orphan.id })
        assertFalse(manager.buildApiMessages("test").any { it.id == orphan.id })
    }

    @Test
    fun successfulRetryReplacesOnlyItsTurnEvenWithLaterMessages() {
        val before = listOf(question) + images + reply
        val manager = ConversationManager()
        manager.addMessages(before + later)
        val replacement = listOf(question.copy(failed = false)) + images.map { it.copy(failed = false) } +
            reply.copy(id = "new-reply", content = "new reply")
        assertTrue(manager.commitRetry(before, replacement, manager.snapshotRevision.value, manager.displayAnchorId))
        assertEquals(listOf(later) + replacement, manager.getMessages())
        assertEquals(replacement.size + 1, manager.getMessages().map { it.id }.distinct().size)
    }

    @Test
    fun concurrentEditClearOrDuplicateIdsCannotCommitStaleTurn() {
        val before = listOf(question) + images + reply
        val manager = ConversationManager()
        manager.addMessages(before + later)
        val revision = manager.snapshotRevision.value
        assertFalse(manager.commitRetry(before, before + later, revision, null))
        manager.replaceContent(question.id, "edited")
        assertFalse(manager.commitRetry(before, before, revision, null))
        assertEquals("edited", manager.getMessages().first().content)

        val current = manager.getMessages().filter { it.id != later.id }
        manager.clear()
        assertFalse(manager.commitRetry(current, before, revision, null))
        assertTrue(manager.contextWindow().isEmpty())
        assertTrue(manager.displayWindow().isEmpty())
    }
}
