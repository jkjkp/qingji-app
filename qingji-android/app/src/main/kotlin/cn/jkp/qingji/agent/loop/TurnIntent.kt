package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.domain.interaction.isVerification

internal enum class Purpose { CREATE, QUERY, CHANGE, VERIFY, QUESTION, SUGGEST, RESTORE, PARK, CANCEL, OTHER }

/** 一次判定供会话入口、本地修改和工具收窄共用。没有动作证据的时间短语才可承接旧对象。 */
internal data class TurnIntent(val purpose: Purpose, val evidence: String, val errand: Boolean = false) {
    val standalone get() = purpose in setOf(Purpose.CREATE,Purpose.QUERY)
    val dependent get() = purpose !in setOf(Purpose.CREATE,Purpose.OTHER)
    companion object {
        private val newItem = Regex("^(请|再|帮我|麻烦|另外|给我)*(新增|新建|创建|添加|再加|记一|记账|记下|提醒我|保存想法)|(?:花了?|消费|支付|付了|支出|收入)\\s*[0-9]+")
        private val activity = Regex("去.{0,24}(?:取|拿|领|办|带|交|买|还|送|接|见|看|接|修|开)|去[一-鿿a-zA-Z]{2,}|买[一-鿿]|开会|还书|交[^通]|取件|取快递|跑步|打球|送孩子|看医生")
        private val date = Regex("今天|明天|后天|今晚|今早|明晚|明早|下周|周[一二三四五六日天]|下午|早上|晚上|每天|每月|每周|[0-9一二三四五六七八九十两]+(?:点|时|[:：]\\d)")
        private val modify = Regex("改[为成到下]|修改|更改|调整|推迟|提前|清空|删[掉除]|提醒时间|的时间|的截止|改主意|把.+(?:设[成为置]|定在|改到|改成|截止|开始)")
        private val query = Regex("查一下|查询|帮我查|有哪些|有没有|多少[钱条项笔个]|几[笔条项个]|统计|列出|一共花|复盘|明细|找一[找下]|帮我找|支出情况|搜索")
        private val change = Regex("^(请|帮我|把|再|那就|要|从)*(改|不是|设置|设为|标题|分类|备注|标签|金额|开始|起始|截止|到期|内容|去掉|取消提醒|关[掉闭]|开启|清除|时间|确定|确认|好的?$|就这样|延后|调到|提前|推迟)")
        fun of(raw: String): TurnIntent {
            val text = raw.trim().trimEnd('。','！','!')
            fun result(kind: Purpose, match: MatchResult? = null, errand: Boolean=false) =
                TurnIntent(kind,match?.value ?: kind.name,errand)
            if (Regex("[?？]+|什么意思[？?]?|怎么回事[？?]?|为什么(是|会是|变成)?.{0,24}[？?]?|这不对|不对[啊吧]?").matches(text))
                return result(Purpose.QUESTION)
            if (Regex("(你|请你)?(看着[办来]|定吧|来安排|来决定|决定吧|帮我选|推荐一下|建议一下)|随便|都行").matches(text))
                return result(Purpose.SUGGEST)
            if (Regex("^(暂存|稍后处理|先放着|先搁置|先不处理|搁置)").containsMatchIn(text)) return result(Purpose.PARK)
            if (Regex("^(恢复|回到|继续)(?!查|看|统计|列|添加|记账)").containsMatchIn(text)) return result(Purpose.RESTORE)
            if (Regex("取消(?:.*草稿)?|算了|不要了|不改了|不保存了").matches(text)) return result(Purpose.CANCEL)
            if (isVerification(text)) return result(Purpose.VERIFY)
            if (cn.jkp.qingji.domain.interaction.reminderOnly(text) ||
                cn.jkp.qingji.domain.interaction.reminderSwitchOff(text)) return result(Purpose.CHANGE)
            if (Regex("^(?:我说的|我的意思是|我指的是|不是|不对[，,]|说错了|理解错了)").containsMatchIn(text))
                return result(Purpose.CHANGE)
            val explicit = newItem.find(text)
            if (explicit!=null && !Regex("^(提醒我)?(提前|推迟|改|设为)").containsMatchIn(text))
                return result(Purpose.CREATE,explicit)
            val creation = cn.jkp.qingji.domain.interaction.separateReminder(text)?.first
            if (creation!=null && !modify.containsMatchIn(creation) && activity.containsMatchIn(creation) &&
                date.containsMatchIn(creation) && !query.containsMatchIn(creation))
                return result(Purpose.CREATE,activity.find(creation),true)
            val edit = modify.find(text)
            if (edit==null) query.find(text)?.let { return result(Purpose.QUERY,it) }
            if (edit==null && date.containsMatchIn(text) && !Regex("想法|账目|[？?]|(?:开始|截止)时间|备注|标题|建议|如果|不去|不要|取消|已经|没去").containsMatchIn(text)) {
                activity.find(text)?.let { return result(Purpose.CREATE,it,true) }
            }
            change.find(text)?.let { return result(Purpose.CHANGE,it) }
            if (edit!=null || text.contains("草稿")) return result(Purpose.CHANGE,edit)
            if (date.containsMatchIn(text) && !Regex("怎么|为什么|聊聊|如何|有空|[？?]").containsMatchIn(text))
                return result(Purpose.CHANGE)
            return result(Purpose.OTHER)
        }
    }
}
