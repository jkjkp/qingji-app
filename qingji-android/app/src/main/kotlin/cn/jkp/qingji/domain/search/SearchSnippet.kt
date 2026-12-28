package cn.jkp.qingji.domain.search

/** 一段可展示文本加上需要上色的区间（闭区间，下标对应 [text]）。 */
data class SearchText(val text: String, val highlights: List<IntRange> = emptyList())

object SearchSnippets {
    const val SHORT_PREVIEW_LENGTH = 14
    const val RADIUS = 20
    const val MAX_UNTAGGED = 40

    /** 所有词（含同义词）在文本中的全部出现位置，重叠的合并。ASCII 不区分大小写，中文原样。 */
    fun highlightRanges(text: String, needles: List<String>): List<IntRange> {
        if (text.isEmpty()) return emptyList()
        val ranges = mutableListOf<IntRange>()
        needles.filter { it.isNotEmpty() }.distinct().forEach { needle ->
            var index = text.indexOf(needle, 0, ignoreCase = true)
            while (index >= 0) {
                ranges += index..(index + needle.length - 1)
                index = text.indexOf(needle, index + 1, ignoreCase = true)
            }
        }
        if (ranges.isEmpty()) return emptyList()
        ranges.sortBy { it.first }
        val merged = mutableListOf(ranges.first())
        ranges.drop(1).forEach { range ->
            val last = merged.last()
            if (range.first <= last.last + 1) {
                merged[merged.size - 1] = last.first..maxOf(last.last, range.last)
            } else {
                merged += range
            }
        }
        return merged
    }

    /** 围绕首个命中位置取前后各约 [radius] 字，命中为空时退回截断开头。 */
    fun snippet(text: String, needles: List<String>, radius: Int = RADIUS, leading: Int = radius): SearchText {
        val source = text.trim()
        if (source.isEmpty()) return SearchText("")
        val ranges = highlightRanges(source, needles)
        if (ranges.isEmpty()) {
            val trimmed = if (source.length > MAX_UNTAGGED) source.take(MAX_UNTAGGED) + "…" else source
            return SearchText(trimmed)
        }
        val first = ranges.first()
        val start = (first.first - leading).coerceAtLeast(0)
        val end = (first.last + 1 + radius + (radius - leading)).coerceAtMost(source.length)
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < source.length) "…" else ""
        val shifted = ranges
            .filter { it.first < end && it.last >= start }
            .map { (it.first - start + prefix.length)..(minOf(it.last, end - 1) - start + prefix.length) }
        return SearchText(prefix + source.substring(start, end) + suffix, shifted)
    }
}
