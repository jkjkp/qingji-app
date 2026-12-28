package cn.jkp.qingji.domain.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTermsTest {
    @Test
    fun splitsOnWhitespaceAndKeepsAtMostSixWords() {
        assertEquals(listOf("a", "b"), SearchTerms.split("  a   b  "))
        assertEquals(SearchTerms.MAX_TERMS, SearchTerms.split("1 2 3 4 5 6 7 8").size)
        assertEquals(emptyList<String>(), SearchTerms.split("   "))
    }

    @Test
    fun expandsOneLevelBothWaysWithoutChaining() {
        assertEquals(listOf("午饭", "午餐"), SearchTerms.expand("午饭").single().variants)
        assertEquals(listOf("午餐", "午饭"), SearchTerms.expand("午餐").single().variants)
        // 水电与电费同组，但吃饭不会被水电展开带出别的词。
        assertEquals(listOf("水电", "水费", "电费"), SearchTerms.expand("水电").single().variants)
        assertEquals(listOf("吃饭", "餐饮"), SearchTerms.expand("吃饭").single().variants)
        assertEquals(listOf("没有同义词"), SearchTerms.expand("没有同义词").single().variants)
    }

    @Test
    fun escapesLikeWildcards() {
        assertEquals("100\\%", SearchTerms.escapeLike("100%"))
        assertEquals("a\\_b", SearchTerms.escapeLike("a_b"))
        assertEquals("c\\\\d", SearchTerms.escapeLike("c\\d"))
        assertEquals("%100\\%%", SearchTerms.likePattern("100%"))
        assertTrue(SynonymDictionary.size >= 20)
    }
}
