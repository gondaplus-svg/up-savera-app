package com.osia.offline

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatMessageDao {
    @Insert suspend fun insert(message: ChatMessageEntity)
    @Query("SELECT * FROM chat_messages ORDER BY createdAt ASC, id ASC")
    fun observeAll(): Flow<List<ChatMessageEntity>>
    @Query("DELETE FROM chat_messages")
    suspend fun clear()
}
