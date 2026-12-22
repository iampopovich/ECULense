package io.github.iampopovich.eculense.core.ai

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import io.github.iampopovich.aikit.core.ChatHistoryStore
import io.github.iampopovich.aikit.core.ChatMessage
import io.github.iampopovich.aikit.core.Conversation
import io.github.iampopovich.aikit.core.ConversationRecord
import io.github.iampopovich.aikit.core.SavedMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * AI chat history — its own small database ai_chat.db inside :core:ai: the AI module is removed together with it,
 * and the main database (trips, 1.3M values) knows nothing about the chat. Only question and answer texts.
 */
@Entity(tableName = "chat_messages", indices = [Index(value = ["conversationId", "position"], unique = true)])
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: String,
    val position: Int,
    val role: String,
    val text: String,
    val createdAtMs: Long,
)

@Dao
interface ChatMessageDao {
    @Query("SELECT * FROM chat_messages WHERE conversationId = :conversationId ORDER BY position")
    suspend fun messages(conversationId: String): List<ChatMessageEntity>

    @Query("SELECT * FROM chat_messages ORDER BY conversationId, position")
    fun observeAll(): Flow<List<ChatMessageEntity>>

    @Insert suspend fun insertAll(items: List<ChatMessageEntity>)

    @Query("DELETE FROM chat_messages WHERE conversationId = :conversationId")
    suspend fun delete(conversationId: String)

    @Query("DELETE FROM chat_messages")
    suspend fun deleteAll()

    @Transaction
    suspend fun append(conversationId: String, items: List<ChatMessageEntity>) {
        val next = (messages(conversationId).lastOrNull()?.position ?: -1) + 1
        insertAll(items.mapIndexed { i, m -> m.copy(conversationId = conversationId, position = next + i) })
    }

    @Transaction
    suspend fun replaceAll(items: List<ChatMessageEntity>) {
        deleteAll()
        insertAll(items)
    }
}

@Database(entities = [ChatMessageEntity::class], version = 1)
abstract class AiChatDatabase : RoomDatabase() {
    abstract fun messages(): ChatMessageDao
}

/** Dialogs of the assistant in ai_chat.db: the app backup knows this file, and it holds the chats of older versions. */
internal class RoomChatHistory(private val dao: ChatMessageDao, private val clock: () -> Long = System::currentTimeMillis) : ChatHistoryStore {
    private fun role(e: ChatMessageEntity) = ChatMessage.Role.entries.firstOrNull { it.name == e.role }

    private fun entity(conversationId: String, position: Int, role: ChatMessage.Role, text: String, at: Long) =
        ChatMessageEntity(conversationId = conversationId, position = position, role = role.name, text = text, createdAtMs = at)

    private fun List<ChatMessageEntity>.records(): List<ConversationRecord> = groupBy { it.conversationId }
        .map { (id, list) -> ConversationRecord(id, messages = list.mapNotNull { e -> role(e)?.let { SavedMessage(it, e.text, e.createdAtMs) } }) }

    private fun List<ConversationRecord>.summaries(): List<Conversation> = filter { it.messages.isNotEmpty() }.map { r ->
        val title = r.messages.firstOrNull { it.role == ChatMessage.Role.USER }?.text.orEmpty().trim().lineSequence().first().take(TITLE)
        Conversation(r.id, title, r.messages.first().at, r.messages.last().at, r.messages.size)
    }.sortedByDescending { it.updatedAt }

    override fun conversations(): Flow<List<Conversation>> = dao.observeAll().map { it.records().summaries() }

    override suspend fun transcript(conversationId: String): List<ChatMessage> =
        dao.messages(conversationId).mapNotNull { e -> role(e)?.let { ChatMessage(it, e.text) } }

    override suspend fun append(conversationId: String, messages: List<ChatMessage>) {
        val now = clock()
        dao.append(conversationId, messages.map { entity(conversationId, 0, it.role, it.text, now) })
    }

    override suspend fun delete(conversationId: String) = dao.delete(conversationId)

    /** The app shows one dialog and no list of them, so there is no place for a title. */
    override suspend fun rename(conversationId: String, title: String) = Unit

    override suspend fun search(query: String): List<Conversation> {
        val q = query.trim()
        return all().filter { r -> r.messages.any { it.text.contains(q, ignoreCase = true) } }.summaries()
    }

    override suspend fun deleteAll() = dao.deleteAll()

    override suspend fun all(): List<ConversationRecord> = dao.observeAll().first().records()

    override suspend fun replaceAll(records: List<ConversationRecord>) =
        dao.replaceAll(records.flatMap { r -> r.messages.mapIndexed { i, m -> entity(r.id, i, m.role, m.text, m.at) } })

    private companion object {
        const val TITLE = 60
    }
}
