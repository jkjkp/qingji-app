package cn.jkp.qingji.ui.components.labels

/** 标签管理页网格格子：id、名称、当前引用数（引用数仅用于排序与确认弹窗，不在列表显示）。 */
internal data class LabelItem(val id: Long, val name: String, val usage: Int = 0)

/** 一套管理界面服务两种实体时的差异化文案，交互与规则只有这一份。 */
internal data class LabelPaneTexts(
    val hint: String,
    val currentTitle: String,
    val addLabel: String,
    val addEntry: String,
    val addDialogTitle: String,
    val addConfirm: String,
    val rowTagPrefix: String,
    val editAction: String,
    val deleteAction: String,
    val moreAction: String,
    val editDialogTitle: String,
    val mergeTitle: String,
    val mergeImpact: (source: String, target: String, moved: Int) -> String,
    val purgeTitle: String,
    val purgeImpact: (name: String, usage: Int) -> String,
    val deletedSection: String,
    val deletedEmpty: String,
    /** 点击标签进入详情的读屏动作文案；为空表示标签本身不可点（记账类别）。 */
    val openAction: String? = null,
)
