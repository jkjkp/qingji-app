package cn.jkp.qingji.domain.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSnippetTest {
    @Test
    fun snippetCentresOnFirstHitAndMarksIt() {
        val text = "甲".repeat(30) + "午饭" + "乙".repeat(30)
        val snippet = SearchSnippets.snippet(text, listOf("午饭"))
        assertTrue(snippet.text.startsWith("…"))
        assertTrue(snippet.text.endsWith("…"))
        val range = snippet.highlights.single()
        assertEquals("午饭", snippet.text.substring(range.first, range.last + 1))
    }

    @Test
    fun snippetWithoutHitFallsBackToHead() {
        val snippet = SearchSnippets.snippet("短备注", listOf("午饭"))
        assertEquals("短备注", snippet.text)
        assertTrue(snippet.highlights.isEmpty())
        val long = SearchSnippets.snippet("字".repeat(60), listOf("午饭"))
        assertEquals(SearchSnippets.MAX_UNTAGGED + 1, long.text.length)
        assertTrue(long.text.endsWith("…"))
    }

    @Test fun compactSnippetKeepsTheHitNearTheStartAndClipsLastHighlight() {
        val text = "前".repeat(300) + "云南" + "后".repeat(31) + "旅行"
        val snippet = SearchSnippets.snippet(text, listOf("云南", "旅行"), leading = 8)
        assertEquals(9, snippet.highlights.first().first)
        assertEquals("云", snippet.text[9].toString())
        assertEquals("旅", snippet.text.substring(snippet.highlights.last()))
    }

    @Test fun shortPreviewPreservesTheBeginningAndHighlights() {
        val text = "下次买一根长一点的充电线"
        val source = SearchText(text, SearchSnippets.highlightRanges(text, listOf("充电线")))
        assertEquals(source, source.taskPreview())
    }

    @Test fun taskPreviewKeepsUnicodeAndHighlightsWhenFlatteningLines() {
        val source = "前".repeat(30) + "📌甲乙丙丁\n会议\r\n文档"
        val hits = SearchSnippets.highlightRanges(source, listOf("会议", "文档"))
        val preview = SearchText(source, hits).taskPreview()
        assertEquals("…📌甲乙丙丁 会议  文档", preview.text)
        assertEquals(listOf("会议", "文档"), preview.highlights.map { preview.text.substring(it) })
        assertEquals("两 行", SearchText("两\n行").taskPreview().text)
    }

    @Test
    fun highlightsAreCaseInsensitiveAndMerged() {
        val text = "CoffeE and coffee"
        val ranges = SearchSnippets.highlightRanges(text, listOf("coffee"))
        assertEquals(2, ranges.size)
        assertEquals("CoffeE", text.substring(ranges[0].first, ranges[0].last + 1))
        val overlapped = SearchSnippets.highlightRanges("abcdef", listOf("abc", "bcd"))
        assertEquals(1, overlapped.size)
        assertEquals(0..3, overlapped.single())
    }
}
