package cn.jkp.qingji.domain.search

/**
 * 首版同义词：随应用维护的小词典，双向、只展开一层、不连锁。
 * 命中同义词时界面要写明“匹配：xx”，所以词表必须小而可审。
 */
object SynonymDictionary {
    private val groups: List<List<String>> = listOf(
        listOf("午饭", "午餐"),
        listOf("晚饭", "晚餐"),
        listOf("早饭", "早餐"),
        listOf("打车", "出租车"),
        listOf("吃饭", "餐饮"),
        listOf("外卖", "点餐"),
        listOf("房租", "租金"),
        listOf("水电", "水费", "电费"),
        listOf("工资", "薪水"),
        listOf("话费", "手机费"),
        listOf("零食", "小吃"),
        listOf("理发", "剪发"),
        listOf("加油", "油费"),
        listOf("买菜", "菜市场"),
        listOf("开会", "会议"),
        listOf("健身", "锻炼"),
        listOf("读书", "看书"),
        listOf("快递", "取件"),
        listOf("还款", "还钱"),
        listOf("电影", "看电影"),
    )

    private val map: Map<String, List<String>> = buildMap {
        groups.forEach { group ->
            group.forEach { word ->
                put(word, group.filter { it != word })
            }
        }
    }

    fun synonyms(word: String): List<String> = map[word].orEmpty()

    val size: Int get() = groups.size
}
