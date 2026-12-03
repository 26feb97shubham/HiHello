package com.app.hihlo.ui.chat.view_model

import com.app.hihlo.model.chat.MessageStatus
import com.app.hihlo.model.chat.Messages
import org.junit.Assert.assertEquals
import org.junit.Test

/** Guards HH-010: only the other person's unseen messages are marked SEEN, each once. */
class MessagesToMarkSeenTest {

    private val me = "1"
    private val friend = "2"

    private fun msg(id: String?, sender: String, status: MessageStatus = MessageStatus.SENT) =
        Messages(sender = sender, receiver = if (sender == me) friend else me, messageId = id, statusSent = status.name)

    @Test
    fun selectsOnlyFriendsUnseenMessages() {
        val messages = listOf(
            msg("a", friend),
            msg("b", friend, MessageStatus.DELIVERED),
            msg("c", friend, MessageStatus.SEEN),
            msg("d", me),
        )
        val result = messagesToMarkSeen(messages, me, emptySet())
        assertEquals(listOf("a", "b"), result.map { it.messageId })
    }

    @Test
    fun skipsMessagesAlreadyMarkedInThisSession() {
        val messages = listOf(msg("a", friend), msg("b", friend))
        val result = messagesToMarkSeen(messages, me, setOf("a"))
        assertEquals(listOf("b"), result.map { it.messageId })
    }

    @Test
    fun skipsMessagesWithoutAnId() {
        val messages = listOf(msg(null, friend), msg("", friend))
        assertEquals(0, messagesToMarkSeen(messages, me, emptySet()).size)
    }
}
