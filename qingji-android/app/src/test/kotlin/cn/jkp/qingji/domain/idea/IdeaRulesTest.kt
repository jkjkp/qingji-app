package cn.jkp.qingji.domain.idea

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

class IdeaRulesTest {
    private val zone = ZoneId.of("Asia/Shanghai")

    @Test fun contentMustHaveVisibleTextAndKeepsOriginal() {
        validateContent(" 今天很好 ")
        try { validateContent(" \n\t "); throw AssertionError("blank content accepted") } catch (_: IllegalArgumentException) { }
    }

    @Test fun titleIsOptionalTrimmedAndBlankBecomesNull() {
        assertEquals("标题", normalizeIdeaTitle("  标题 "))
        assertEquals(null, normalizeIdeaTitle("   "))
        assertEquals(null, normalizeIdeaTitle(null))
    }

    @Test fun tagNamesTrimAndRejectBlank() {
        assertEquals("生活", normalizeTagName(" 生活 "))
        try { normalizeTagName("   "); throw AssertionError("blank tag accepted") } catch (_: IllegalArgumentException) { }
    }

    @Test fun minuteLevelOccurrenceRoundTrips() {
        val millis = occurredMillis("2026-12-10", "21:04", zone)
        val local = localDateTime(millis, zone)
        assertEquals("2026-12-10T21:04", local.toString())
        try { occurredMillis("2026-12-10", "", zone); throw AssertionError("date without time accepted") } catch (_: IllegalArgumentException) { }
    }

    @Test fun timeLabelUsesShortDateWithinCurrentYear() {
        val now = occurredMillis("2026-12-10", "09:00", zone)
        assertEquals("12月8日 21:04", ideaTimeLabel(occurredMillis("2026-12-08", "21:04", zone), now, zone))
        assertEquals("2025年12月8日 21:04", ideaTimeLabel(occurredMillis("2025-12-08", "21:04", zone), now, zone))
    }
}
