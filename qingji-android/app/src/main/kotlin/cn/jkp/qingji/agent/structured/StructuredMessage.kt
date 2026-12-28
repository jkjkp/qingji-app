package cn.jkp.qingji.agent.structured

import cn.jkp.qingji.domain.structured.ChartStyle

/**
 * 结构化消息协议的本地类型，对应 docs/需求分析/Agent结构化消息协议.md 的 v1。
 * 模型只能产生 [ModelBlock]；[LocalBlock] 必须由本地仓库事件登记后生成，两者都不能互相伪造。
 */
const val STRUCTURED_VERSION = 1
const val MAX_MODEL_BLOCKS = 24
const val MAX_DISPLAY_BLOCKS = 48

/** 协议别名：短、小写、仅在本次响应或目录内有效，不是数据库主键。 */
internal val STRUCTURED_ALIAS = Regex("[a-z][a-z0-9_]{0,39}")

/** 组件类型。wire 为协议字符串，模型块与本地块不共用命名空间。 */
enum class ModelKind(val wire: String) {
    Text("text"),
    Heading("heading"),
    List("list"),
    Quote("quote"),
    Divider("divider"),
    Table("table"),
    Metric("metric"),
    Chart("chart"),
    RecordList("record_list"),
    Reference("reference"),
    Actions("actions"),
}

enum class LocalKind(val wire: String) {
    Proposal("proposal"),
    Choice("choice"),
    Form("form"),
    Notice("notice"),
    Result("result"),
}

enum class TextStyle(val wire: String) {
    Body("body"),
    Code("code"),
}

/** 有序片段：文字可加粗；value 引用本地目录已格式化的标量，模型不能自带数值。 */
sealed interface MessagePart {
    data class Text(val text: String, val bold: Boolean = false) : MessagePart
    data class Value(val name: String) : MessagePart
}

sealed interface ModelBlock {
    val kind: ModelKind

    data class Text(val style: TextStyle, val parts: List<MessagePart>) : ModelBlock {
        override val kind = ModelKind.Text
    }

    data class Heading(val level: Int, val title: String) : ModelBlock {
        override val kind = ModelKind.Heading
    }

    data class BulletList(val ordered: Boolean, val items: List<List<MessagePart>>) : ModelBlock {
        override val kind = ModelKind.List
    }

    data class Quote(val parts: List<MessagePart>) : ModelBlock {
        override val kind = ModelKind.Quote
    }

    data object Divider : ModelBlock {
        override val kind = ModelKind.Divider
    }

    /** 业务数据表，只选视图列。 */
    data class ViewTable(val source: String, val columns: List<String>) : ModelBlock {
        override val kind = ModelKind.Table
    }

    /** 非业务文字比较表，仅普通解释使用。 */
    data class StaticTable(val headers: List<String>, val rows: List<List<String>>) : ModelBlock {
        override val kind = ModelKind.Table
    }

    data class Metric(val source: String) : ModelBlock {
        override val kind = ModelKind.Metric
    }

    data class Chart(val source: String, val style: ChartStyle) : ModelBlock {
        override val kind = ModelKind.Chart
    }

    data class RecordList(val source: String) : ModelBlock {
        override val kind = ModelKind.RecordList
    }

    data class Reference(val source: String) : ModelBlock {
        override val kind = ModelKind.Reference
    }

    data class Actions(val prompts: List<String>) : ModelBlock {
        override val kind = ModelKind.Actions
    }
}

sealed interface LocalBlock {
    val kind: LocalKind
    val ref: String

    data class Proposal(override val ref: String) : LocalBlock {
        override val kind = LocalKind.Proposal
    }

    data class Choice(override val ref: String) : LocalBlock {
        override val kind = LocalKind.Choice
    }

    data class Form(override val ref: String) : LocalBlock {
        override val kind = LocalKind.Form
    }

    data class Notice(override val ref: String) : LocalBlock {
        override val kind = LocalKind.Notice
    }

    data class Result(override val ref: String) : LocalBlock {
        override val kind = LocalKind.Result
    }
}

/** 最终展示对象；本地块只能出现在这里，不能被模型请求复用。 */
sealed interface DisplayBlock {
    data class Model(val block: ModelBlock) : DisplayBlock
    data class Local(val block: LocalBlock) : DisplayBlock
}

data class DisplayMessage(val blocks: List<DisplayBlock>)
