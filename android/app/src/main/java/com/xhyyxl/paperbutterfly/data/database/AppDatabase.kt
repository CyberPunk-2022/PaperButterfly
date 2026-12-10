package com.xhyyxl.paperbutterfly.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.xhyyxl.paperbutterfly.data.dao.ConversationDao
import com.xhyyxl.paperbutterfly.data.dao.ModelProfileDao
import com.xhyyxl.paperbutterfly.data.dao.ProviderProfileDao
import com.xhyyxl.paperbutterfly.data.dao.TurnEventDao
import com.xhyyxl.paperbutterfly.data.entity.CharacterProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ConversationEntity
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity

/**
 * Room 数据库
 * v8: MessageEntity → TurnEventEntity（事件流存储重构）
 */
@Database(
    entities = [
        ProviderProfileEntity::class,
        ModelProfileEntity::class,
        ConversationEntity::class,
        TurnEventEntity::class,       // MessageEntity → TurnEventEntity
        CharacterProfileEntity::class
    ],
    version = 8,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun providerProfileDao(): ProviderProfileDao
    abstract fun modelProfileDao(): ModelProfileDao
    abstract fun conversationDao(): ConversationDao
    abstract fun turnEventDao(): TurnEventDao

    companion object {
        private const val DATABASE_NAME = "paperbutterfly.db"

        private val RESPONSE_DETAILS_MIGRATION = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN responseDetailsJson TEXT")
            }
        }
        private val TURN_BINDING_MIGRATION = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN clientRequestId TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN executionMode TEXT")
                db.execSQL("CREATE UNIQUE INDEX index_messages_clientRequestId ON messages(clientRequestId)")
            }
        }
        private val MODEL_CONTEXT_MIGRATION = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE model_profiles ADD COLUMN contextWindowTokens INTEGER")
            }
        }
        private val CHARACTER_CHATS_MIGRATION = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversations ADD COLUMN characterId TEXT")
                db.execSQL("""
                    CREATE TABLE character_profiles (
                        id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, `setting` TEXT NOT NULL,
                        greeting TEXT NOT NULL, scene TEXT NOT NULL, avatar BLOB, background BLOB,
                        createdAt INTEGER NOT NULL
                    )
                """.trimIndent())
            }
        }
        private val CHARACTER_MODELS_MIGRATION = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE character_profiles ADD COLUMN modelProfileId TEXT")
                db.execSQL("ALTER TABLE character_profiles ADD COLUMN visionModelProfileId TEXT")
                db.execSQL("""
                    UPDATE character_profiles SET
                    modelProfileId = (SELECT modelProfileId FROM conversations WHERE id = character_profiles.id),
                    visionModelProfileId = (SELECT visionModelProfileId FROM conversations WHERE id = character_profiles.id)
                """.trimIndent())
            }
        }
        private val CHARACTER_GUIDANCE_MIGRATION = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE character_profiles ADD COLUMN behaviorGuidelines TEXT")
                db.execSQL("ALTER TABLE character_profiles ADD COLUMN storyOutline TEXT")
            }
        }

        /**
         * v7 → v8：MessageEntity 整体替换为 TurnEventEntity 事件流。
         * 旧数据不迁移（有意为之的破坏性变更）：
         * - 删除 messages 表
         * - 新建 turn_events 表
         * 用户历史记录清空，发版说明注明"历史记录已重置"。
         */
        private val EVENT_STREAM_MIGRATION = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS messages")
                db.execSQL("""
                    CREATE TABLE turn_events (
                        id TEXT NOT NULL PRIMARY KEY,
                        conversationId TEXT NOT NULL,
                        seq INTEGER NOT NULL,
                        kindRawValue TEXT NOT NULL,
                        payloadJson TEXT NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX index_turn_events_conversationId_seq ON turn_events(conversationId, seq)")
            }
        }

        internal fun open(context: Context, name: String): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, name)
                .addMigrations(
                    RESPONSE_DETAILS_MIGRATION, TURN_BINDING_MIGRATION, MODEL_CONTEXT_MIGRATION,
                    CHARACTER_CHATS_MIGRATION, CHARACTER_MODELS_MIGRATION, CHARACTER_GUIDANCE_MIGRATION,
                    EVENT_STREAM_MIGRATION
                )
                .build()

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = open(context, DATABASE_NAME)
                INSTANCE = instance
                instance
            }
        }
    }
}
