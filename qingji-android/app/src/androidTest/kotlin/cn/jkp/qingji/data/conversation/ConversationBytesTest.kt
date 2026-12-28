package cn.jkp.qingji.data.conversation

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.jkp.qingji.data.database.QingjiDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConversationBytesTest {
    @Test
    fun countsWholeFilesAndClearsToZero() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            QingjiDatabase::class.java,
        ).build()
        try {
            val repo = TurnRepository(db)
            val turn = repo.start("包含正文和中文", "test", "https://example.invalid", "{}")
            repo.checkpoint(turn, "terminal", snapshot = org.json.JSONObject().put("note", "午饭"))
            val expected = db.sessions.files.file(turn.conversationId).length()
            org.junit.Assert.assertTrue(expected > 0)
            assertEquals(expected, repo.bytes())
            repo.clear()
            assertEquals(0L, repo.bytes())
        } finally {
            db.close()
        }
    }
}
