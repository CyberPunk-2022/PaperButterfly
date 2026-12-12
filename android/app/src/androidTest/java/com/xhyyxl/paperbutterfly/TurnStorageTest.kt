package com.xhyyxl.paperbutterfly

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.xhyyxl.paperbutterfly.data.database.AppDatabase
import com.xhyyxl.paperbutterfly.data.database.verifyMigratedMessages
import com.xhyyxl.paperbutterfly.domain.TurnEventKind
import com.xhyyxl.paperbutterfly.domain.TurnEventPayload
import com.xhyyxl.paperbutterfly.domain.rebuildChatResponseDetails
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import com.xhyyxl.paperbutterfly.data.entity.CharacterProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ConversationEntity
import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.repository.ConversationRepository
import com.xhyyxl.paperbutterfly.domain.asChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.groupIntoTurns
import com.xhyyxl.paperbutterfly.ui.chat.compactMap
import com.xhyyxl.paperbutterfly.domain.ImageAttachmentStore
import com.xhyyxl.paperbutterfly.domain.PersistedMessageImageAttachment
import kotlinx.serialization.json.Json
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class TurnStorageTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "turn-storage-${UUID.randomUUID()}.db"

    private val attachmentFile = File(context.filesDir, "$name-image.jpg")

    @After fun cleanUp() {
        context.deleteDatabase(name)
        attachmentFile.delete()
    }

    @Test fun upgradeFromV1PreservesHistoryAndAttachments() = verifyUpgrade(1)
    @Test fun upgradeFromV2PreservesSubmittedVideoAndAttachments() = verifyUpgrade(2)

    @Test fun rewritingAndDeletingACharacterKeepsOtherChatsAndFiles() = runBlocking {
        val db = AppDatabase.open(context, name)
        val selected = CharacterProfileEntity(name = "馆长", setting = "守夜", greeting = "欢迎。", scene = "")
        val other = CharacterProfileEntity(name = "店长", setting = "卖书", greeting = "你好。", scene = "")
        val selectedFolder = File(context.filesDir, "MessageAttachments/${selected.id}")
        val otherFolder = File(context.filesDir, "MessageAttachments/${other.id}")
        try {
            val repository = ConversationRepository(db)
            for (profile in listOf(selected, other)) {
                repository.insertCharacter(profile)
                repository.openCharacterConversation(profile.id, "model", setOf("model"))
            }
            for (folder in listOf(selectedFolder, otherFolder)) {
                folder.mkdirs()
                File(folder, "fixture.jpg").writeText("fixture")
            }

            val user = MessageEntity(conversationId = selected.id, role = "user", text = "你是谁？")
            val reply = MessageEntity(
                conversationId = selected.id, role = "assistant", text = "我是馆长。",
                parentMessageId = user.id, clientRequestId = UUID.randomUUID().toString(), executionMode = "direct"
            )
            repository.insertTurn(user, reply)
            val later = MessageEntity(conversationId = selected.id, role = "user", text = "请继续。")
            db.eventRepository().insertMessage(later)
            val before = db.eventRepository().getMessagesByConversation(selected.id)

            assertTrue(repository.reserveCharacterActivity(selected.id))
            try {
                repository.deleteCharacter(selected.id, context)
                fail("Should reject deletion during an active turn")
            } catch (_: IllegalStateException) {
                assertTrue(selectedFolder.exists())
            } finally {
                repository.releaseCharacterActivity(selected.id)
            }

            repository.rewriteCharacterReply(selected.id, reply.id, "我是夜间管理员。")
            val after = db.eventRepository().getMessagesByConversation(selected.id)
            assertEquals(before.map { it.id }, after.map { it.id })
            assertEquals("我是夜间管理员。", after.single { it.id == reply.id }.text)
            assertEquals("请继续。", after.single { it.id == later.id }.text)
            repository.deleteCharacter(selected.id, context)
            assertNull(db.conversationDao().getCharacter(selected.id))
            assertNull(db.conversationDao().getConversationById(selected.id))
            assertTrue(db.eventRepository().getMessagesByConversation(selected.id).isEmpty())
            assertFalse(selectedFolder.exists())
            assertNotNull(db.conversationDao().getCharacter(other.id))
            assertEquals("你好。", db.eventRepository().getMessagesByConversation(other.id).single().text)
            assertTrue(File(otherFolder, "fixture.jpg").exists())
        } finally {
            db.close()
            selectedFolder.deleteRecursively()
            otherFolder.deleteRecursively()
        }
    }

    @Test fun characterPreviewFollowsTheLatestMessageAndIgnoresEmptyPlaceholders() = runBlocking {
        val db = AppDatabase.open(context, name)
        try {
            val dao = db.eventRepository()
            val preview = dao.getLatestCharacterMessagePreviewFlow("character")
            assertNull(preview.first())
            dao.insertMessage(MessageEntity(conversationId = "character", role = "assistant", text = "开场白", createdAt = 1))
            assertNull(preview.first())
            val user = MessageEntity(conversationId = "character", role = "user", text = "我进来了。", createdAt = 2)
            val assistant = MessageEntity(
                conversationId = "character", role = "assistant", text = "", createdAt = 3,
                status = MessageEntity.STATUS_STREAMING, parentMessageId = user.id, clientRequestId = UUID.randomUUID().toString()
            )
            dao.insertMessage(user)
            dao.insertMessage(assistant)
            assertEquals("我进来了。", preview.first())
            dao.updateFixture(assistant.copy(text = "  欢迎来图书馆。\n"))
            assertEquals("欢迎来图书馆。", preview.first())
            dao.insertMessage(MessageEntity(conversationId = "another-chat", role = "user", text = "不属于这个角色", createdAt = 4))
            assertEquals("欢迎来图书馆。", preview.first())
            dao.insertMessage(MessageEntity(
                conversationId = "character", role = "user", text = "", createdAt = 5, imageAttachmentsJson = """[{"fileURL":"preview.jpg"}]"""
            ))
            assertEquals("图片消息", preview.first())
        } finally {
            db.close()
        }
    }

    private fun createVersion7(customize: (SQLiteDatabase) -> Unit = {}) {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
            assets.open("pre-api36-room-v3.sql").bufferedReader().useLines { statements ->
                statements.filter(String::isNotBlank).forEach { old.execSQL(it) }
            }
            old.execSQL("ALTER TABLE model_profiles ADD COLUMN contextWindowTokens INTEGER")
            old.execSQL("ALTER TABLE conversations ADD COLUMN characterId TEXT")
            old.execSQL("""CREATE TABLE character_profiles (
                id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, setting TEXT NOT NULL, greeting TEXT NOT NULL,
                scene TEXT NOT NULL, avatar BLOB, background BLOB, createdAt INTEGER NOT NULL,
                modelProfileId TEXT, visionModelProfileId TEXT, behaviorGuidelines TEXT, storyOutline TEXT)""")
            old.execSQL("""INSERT INTO messages (id,conversationId,role,text,status,createdAt,updatedAt,executionMode)
                VALUES ('plan','c','assistant','PLANONLY','completed',3,3,'progressReport')""")
            old.execSQL("UPDATE messages SET text = ? WHERE id = 'a'", arrayOf("旧回复 \"100%_\\ok\""))
            customize(old)
            old.version = 7
        }
    }

    @Test fun upgradesReleasedVersion7AndReopensTheSameHistory() = runBlocking {
        createVersion7()
        repeat(2) {
            val db = AppDatabase.open(context, name)
            try {
                val turns = groupIntoTurns(db.eventRepository().events("c").compactMap())
                val turn = turns.single()
                assertEquals("u", turn.userEvent.id)
                assertEquals("a", turn.finalAnswer?.id)
                assertEquals("existing-job", turn.videoTask?.id)
                assertEquals("plan", turn.progressMessages.single().id)
                val repo = ConversationRepository(db)
                assertEquals("a", repo.searchMessages("旧回复", "c", false).first().single().id)
                assertEquals("a", repo.searchMessages("\"100%_\\ok\"", "c", false).first().single().id)
                assertTrue(repo.searchMessages("PLANONLY", "c", false).first().isEmpty())
                assertEquals("旧回复 \"100%_\\ok\"", db.eventRepository().getLatestCharacterMessagePreviewFlow("c").first())
            } finally { db.close() }
        }
    }

    @Test fun malformedFieldsPreserveMessagesAndRawDataAcrossReopen() = runBlocking {
        val attachments = """[{"id":"broken","private":"HIDDEN_ASSET"}]"""
        val details = """{"sources":["HIDDEN_SOURCE", """
        createVersion7 { old ->
            old.execSQL("UPDATE messages SET imageAttachmentsJson = ? WHERE id = 'u'", arrayOf(attachments))
            old.execSQL("UPDATE messages SET responseDetailsJson = ? WHERE id = 'a'", arrayOf(details))
        }
        repeat(2) {
            val db = AppDatabase.open(context, name)
            try {
                val rows = db.turnEventDao().events("c")
                val turn = groupIntoTurns(rows.compactMap()).single()
                assertEquals("u", turn.userEvent.id)
                assertEquals("a", turn.finalAnswer?.id)
                assertTrue(turn.attachments.isEmpty())
                assertEquals(1, turn.progressMessages.size)
                val backups = rows.filter { it.kindRawValue == TurnEventKind.legacyMetadata.name }
                    .map { Json.parseToJsonElement(it.payloadJson).jsonObject }
                    .associateBy { it.getValue("messageId").jsonPrimitive.content }
                assertEquals(attachments, backups.getValue("u").getValue("imageAttachmentsJson").jsonPrimitive.content)
                assertEquals(details, backups.getValue("a").getValue("responseDetailsJson").jsonPrimitive.content)
                val repo = ConversationRepository(db)
                assertEquals("a", repo.searchMessages("旧回复", "c", false).first().single().id)
                assertTrue(repo.searchMessages("HIDDEN", "c", false).first().isEmpty())
                if (it == 1) {
                    repo.rewind("c", listOf(turn.userEvent.id) + turn.agentEvents.map { event -> event.id })
                    assertTrue(db.turnEventDao().events("c").isEmpty())
                }
            } finally { db.close() }
        }
    }

    @Test fun validSiblingsSurviveBrokenAttachmentsAndSources() = runBlocking {
        val files = """[{"id":"bad"},{"id":"good","fileURL":"good.jpg","visionAnalyses":42},
            {"id":"ok","fileURL":"photo.jpg"}]"""
        val details = """{"sources":[{"title":"no url"},{"url":"https://example.org"}],
            "videoTask":{"id":"existing-job","endpoint":"https://example.org/v1"},"usedWebSearch":true,"reasoning":[]}"""
        createVersion7 { old ->
            old.execSQL("UPDATE messages SET imageAttachmentsJson = ? WHERE id = 'u'", arrayOf(files))
            old.execSQL("UPDATE messages SET responseDetailsJson = ? WHERE id = 'a'", arrayOf(details))
        }
        val db = AppDatabase.open(context, name)
        try {
            val rows = db.turnEventDao().events("c")
            val turn = groupIntoTurns(rows.compactMap()).single()
            assertEquals(listOf("good", "ok"), turn.attachments.map {
                (it.payload as TurnEventPayload.UserAttachment).payload.id
            })
            assertEquals("existing-job", turn.videoTask?.id)
            assertEquals("https://example.org", rebuildChatResponseDetails(turn.agentEvents).sources.single().url)
            assertEquals(2, rows.count { it.kindRawValue == TurnEventKind.legacyMetadata.name })
            assertEquals(rows.size, rows.map { it.seq }.distinct().size)
        } finally { db.close() }
    }

    @Test fun migrationGuardRejectsLostSubstitutedOrMisassignedMessages() {
        val db = AppDatabase.open(context, name)
        try {
            val sql = db.openHelper.writableDatabase
            sql.execSQL("CREATE TABLE messages (id TEXT PRIMARY KEY, conversationId TEXT, role TEXT, createdAt INTEGER)")
            sql.execSQL("INSERT INTO messages VALUES ('u','c','user',1)")
            sql.execSQL("INSERT INTO turn_events VALUES ('u','c',1,'userMessage','{}',1)")
            verifyMigratedMessages(sql)
            for (fault in listOf("DELETE FROM turn_events", "UPDATE turn_events SET id = 'different'",
                    "UPDATE turn_events SET conversationId = 'other'", "UPDATE turn_events SET kindRawValue = 'agentMessage'",
                    "INSERT INTO turn_events VALUES ('extra','c',2,'agentMessage','{}',2)")) {
                sql.beginTransaction()
                try {
                    sql.execSQL(fault)
                    assertTrue(fault, runCatching { verifyMigratedMessages(sql) }.exceptionOrNull() is IllegalStateException)
                } finally { sql.endTransaction() }
                verifyMigratedMessages(sql)
            }
        } finally { db.close() }
    }

    @Test fun opensVersion3DatabaseFromBeforeApi36() = runBlocking {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
            assets.open("pre-api36-room-v3.sql").bufferedReader().useLines { statements ->
                statements.filter(String::isNotBlank).forEach { old.execSQL(it) }
            }
        }

        val db = AppDatabase.open(context, name)
        try {
            assertEquals("旧会话", db.conversationDao().getConversationById("c")?.title)
            val model = checkNotNull(db.modelProfileDao().getModelById("m"))
            assertNull(model.contextWindowTokens)
            assertTrue(model.isDefault)
            db.modelProfileDao().updateModel(model.copy(contextWindowTokens = 131_072))
            val messages = db.eventRepository().getMessagesByConversation("c")
            assertEquals(listOf("旧消息", "旧回复"), messages.map { it.text })
            val assistant = messages.last()
            assertEquals("u", assistant.parentMessageId)
            assertEquals("old-request", assistant.clientRequestId)
            assertEquals("direct", assistant.executionMode)
            assertEquals("existing-job", assistant.responseDetailsJson.asChatResponseDetails()?.videoTask?.id)
        } finally {
            db.close()
        }
        val reopened = AppDatabase.open(context, name)
        try {
            val model = reopened.modelProfileDao().getModelById("m")
            assertEquals(131_072, model?.contextWindowTokens)
        } finally {
            reopened.close()
        }
    }

    private fun verifyUpgrade(version: Int) = runBlocking {
        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        attachmentFile.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
        bitmap.recycle()
        val oldBytes = attachmentFile.readBytes()
        val attachment = PersistedMessageImageAttachment(id = "existing-photo", fileURL = attachmentFile.absolutePath)
        val encodedAttachments = Json.encodeToString(
            kotlinx.serialization.builtins.ListSerializer(PersistedMessageImageAttachment.serializer()), listOf(attachment)
        )
        // These tables use the shipped v1/v2 column definitions, independent of Room's current schema.
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
            createLegacySchema(old, version)
            old.execSQL("INSERT INTO conversations VALUES ('c','旧会话','m',NULL,NULL,1,1)")
            old.execSQL("INSERT INTO messages (id,conversationId,role,text,status,createdAt,updatedAt,imageAttachmentsJson) VALUES ('u','c','user','旧消息','completed',1,1,?)", arrayOf(encodedAttachments))
            old.execSQL("INSERT INTO messages (id,conversationId,parentMessageId,role,text,status,createdAt,updatedAt) VALUES ('a','c','u','assistant','旧回复','completed',2,2)")
            if (version == 2) old.execSQL(
                "UPDATE messages SET responseDetailsJson = ? WHERE id='a'",
                arrayOf("""{"videoTask":{"id":"existing-job","endpoint":"https://example.org/tasks"}}""")
            )
            old.version = version
        }

        val db = AppDatabase.open(context, name)
        try {
            assertEquals("旧会话", db.conversationDao().getConversationById("c")?.title)
            val (user, assistant) = db.eventRepository().getMessagesByConversation("c").also { assertEquals(2, it.size) }
            assertEquals("旧消息", user.text)
            val restored = Json.decodeFromString<List<PersistedMessageImageAttachment>>(checkNotNull(user.imageAttachmentsJson)).single()
            assertEquals(attachment, restored)
            assertArrayEquals(oldBytes, ImageAttachmentStore.loadDraftAttachment(context, restored)?.data)
            assertEquals("u", assistant.parentMessageId)
            assertNull(assistant.executionMode)
            assertNull(assistant.clientRequestId)
            if (version == 2) assertEquals("existing-job", assistant.responseDetailsJson.asChatResponseDetails()?.videoTask?.id)
            else assertNull(assistant.responseDetailsJson)
            assertEquals(8, db.openHelper.readableDatabase.version)
        } finally {
            db.close()
        }
    }

    private fun createLegacySchema(db: SQLiteDatabase, version: Int) {
        db.execSQL("CREATE TABLE provider_profiles (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, providerType TEXT NOT NULL, baseUrl TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE model_profiles (id TEXT NOT NULL PRIMARY KEY, providerId TEXT NOT NULL, displayName TEXT NOT NULL, modelIdentifier TEXT NOT NULL, capabilities INTEGER NOT NULL, temperature REAL, maximumOutputTokens INTEGER, isDefault INTEGER NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE conversations (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, modelProfileId TEXT NOT NULL, visionModelProfileId TEXT, systemPrompt TEXT, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE messages (id TEXT NOT NULL PRIMARY KEY, conversationId TEXT NOT NULL, parentMessageId TEXT, role TEXT NOT NULL, text TEXT NOT NULL, status TEXT NOT NULL, modelIdentifier TEXT, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, errorMessage TEXT, imageAttachmentsJson TEXT)")
        if (version == 2) db.execSQL("ALTER TABLE messages ADD COLUMN responseDetailsJson TEXT")
    }

    @Test fun draftIsSavedOnlyWithItsFirstSuccessfulTurnOrExplicitTitle() = runBlocking {
        val db = AppDatabase.open(context, name)
        try {
            val repository = ConversationRepository(db)
            val draft = ConversationEntity("draft", "新对话", "m")
            val user = MessageEntity(conversationId = draft.id, role = "user", text = "首条消息")
            val assistant = MessageEntity(conversationId = draft.id, role = "assistant", text = "",
                parentMessageId = user.id, clientRequestId = "first-request", executionMode = "direct")
            assertNull(repository.getConversationById(draft.id))
            repository.insertTurn(user, assistant, draft)
            assertEquals("首条消息", repository.getConversationById(draft.id)?.title)
            assertEquals(2, db.eventRepository().getMessagesByConversation(draft.id).size)

            val failed = draft.copy(id = "failed")
            try {
                val nextUser = user.copy(id = "another-user", conversationId = failed.id)
                repository.insertTurn(nextUser, assistant.copy(id = "another-assistant", conversationId = failed.id,
                    parentMessageId = nextUser.id), failed)
                fail("Expected the duplicate request to roll back the new conversation")
            } catch (_: SQLiteConstraintException) {
                assertNull(repository.getConversationById(failed.id))
                assertTrue(db.eventRepository().getMessagesByConversation(failed.id).isEmpty())
            }

            val named = draft.copy(id = "named")
            repository.saveConversationTitle(named.id, "待办记录", named)
            assertEquals("待办记录", repository.getConversationById(named.id)?.title)
        } finally {
            db.close()
        }
    }

    @Test fun duplicateRequestRollsBackUserPlaceholderAndTitleTogether() = runBlocking {
        val db = AppDatabase.open(context, name)
        try {
            val repository = ConversationRepository(db)
            repository.insertConversation(ConversationEntity("c", "新对话", "m"))
            val user = MessageEntity(conversationId = "c", role = "user", text = "第一轮")
            val assistant = MessageEntity(
                conversationId = "c", role = "assistant", text = "", parentMessageId = user.id,
                createdAt = user.createdAt, status = MessageEntity.STATUS_STREAMING, clientRequestId = "same-request", executionMode = "direct"
            )
            repository.insertTurn(user, assistant)
            val later = user.copy(id = "second-user", text = "第二轮")
            try {
                repository.insertTurn(later, assistant.copy(id = "second-assistant", parentMessageId = later.id))
                fail("An already-bound request must keep both original rows")
            } catch (_: SQLiteConstraintException) {
                // Constraint failure happens on the second insert, after the new user row was staged.
            }
            assertEquals(listOf(user.id, assistant.id), db.eventRepository().getMessagesByConversation("c").map { it.id })
            assertEquals("第一轮", db.conversationDao().getConversationById("c")?.title)
            assertEquals("same-request", db.eventRepository().savedMessage(assistant.id)?.clientRequestId)
        } finally {
            db.close()
        }
    }
}
