package cn.jkp.qingji.domain.search

/** 一个输入词及其同义词展开，原词始终排在第一并优先。 */
data class SearchTerm(val word: String, val variants: List<String>)

object SearchTerms {
    const val MAX_TERMS = 6

    fun split(text: String): List<String> =
        text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(MAX_TERMS)

    fun expand(
        text: String,
        synonyms: (String) -> List<String> = SynonymDictionary::synonyms,
    ): List<SearchTerm> = split(text).map { word ->
        SearchTerm(word, listOf(word) + synonyms(word).filter { it != word && it.isNotBlank() })
    }

    /** 用户输入里的 % _ \ 当普通字符：转义后再包上百分号。 */
    fun likePattern(value: String): String = "%" + escapeLike(value) + "%"

    fun escapeLike(value: String): String = buildString {
        value.forEach { char ->
            if (char == '\\' || char == '%' || char == '_') append('\\')
            append(char)
        }
    }
}
