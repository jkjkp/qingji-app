package cn.jkp.qingji.data.search

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.idea.IdeaEntity
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.domain.search.SearchQuery
import cn.jkp.qingji.domain.time.TimeProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class IdeaTitleSearchTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = LocalDateTime.parse("2026-12-10T10:00").atZone(zone).toInstant().toEpochMilli()
    private lateinit var db: QingjiDatabase
    private lateinit var repo: SearchRepository

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        repo = SearchRepository(db, TimeProvider { now }, { zone })
    }

    @After fun tearDown() = db.close()

    private fun idea(content: String, title: String?): Long = db.ideas().insert(
        IdeaEntity(content = content, title = title, occurredTime = now - 3_600_000, createTime = 1, updateTime = 1_000),
    )

    @Test fun ideaTitleIsSearchedHighlightedAndShownWithContent() = runBlocking {
        val titled = idea("正文谈到了旅行", "年度书单")
        val untitled = idea("只有正文的书单想法", null)
        val items = repo.search(SearchQuery(text = "书单", kinds = setOf(SearchKind.IDEA)))
        assertEquals(setOf(titled, untitled), items.map { it.id }.toSet())
        val hit = items.single { it.id == titled }
        assertEquals("年度书单", hit.title)
        assertEquals(listOf(2..3), hit.titleHighlights)
        assertEquals("正文谈到了旅行", hit.snippet?.text)
        assertEquals(0, hit.tier)
        assertNull(hit.matchedVia)
        val plain = items.single { it.id == untitled }
        assertEquals("", plain.title)
        assertEquals("只有正文的书单想法", plain.snippet?.text)
        assertEquals(0, plain.tier)
        // 仅标题命中也能找到；多个词可分别落在标题和正文。
        assertEquals(listOf(titled), repo.search(SearchQuery(text = "年度", kinds = setOf(SearchKind.IDEA))).map { it.id })
        assertEquals(listOf(titled), repo.search(SearchQuery(text = "年度 旅行", kinds = setOf(SearchKind.IDEA))).map { it.id })
    }
}
