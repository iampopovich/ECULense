package io.github.iampopovich.eculense.core.ai

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.iampopovich.aikit.core.ChatMessage
import io.github.iampopovich.aikit.core.ChatMessage.Role
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Chat history in Room (ai_chat.db) survives a "restart": a new instance on top of the same database. */
@RunWith(AndroidJUnit4::class)
class RoomChatHistoryTest {
    @Test
    fun conversationSurvivesReopen() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        context.deleteDatabase("ai-chat-test.db")
        fun open() = Room.databaseBuilder(context, AiChatDatabase::class.java, "ai-chat-test.db").build()
        fun turn(i: Int) = listOf(ChatMessage(Role.USER, "q$i"), ChatMessage(Role.ASSISTANT, "a$i"))

        val db1 = open()
        val h1 = RoomChatHistory(db1.messages())
        (1..3).forEach { h1.append("c", turn(it)) }
        h1.append("d", turn(9))
        db1.close()

        val db2 = open()
        try {
            val h2 = RoomChatHistory(db2.messages())
            assertEquals((1..3).flatMap(::turn), h2.transcript("c"))
            assertEquals(setOf("c", "d"), h2.conversations().first().map { it.id }.toSet())
            assertEquals(listOf("d"), h2.search("Q9").map { it.id })
            val all = h2.all()
            h2.delete("c")
            assertEquals(emptyList<ChatMessage>(), h2.transcript("c"))
            h2.replaceAll(all)
            assertEquals(all, h2.all())
        } finally {
            db2.close()
            context.deleteDatabase("ai-chat-test.db")
        }
    }
}
