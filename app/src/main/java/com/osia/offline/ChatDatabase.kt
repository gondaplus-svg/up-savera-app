package com.osia.offline

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [ChatMessageEntity::class], version = 1, exportSchema = false)
abstract class ChatDatabase : RoomDatabase() {
    abstract fun messages(): ChatMessageDao
    companion object {
        @Volatile private var INSTANCE: ChatDatabase? = null
        fun get(context: Context): ChatDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(context.applicationContext, ChatDatabase::class.java, "osia-chat.db")
                .build().also { INSTANCE = it }
        }
    }
}
