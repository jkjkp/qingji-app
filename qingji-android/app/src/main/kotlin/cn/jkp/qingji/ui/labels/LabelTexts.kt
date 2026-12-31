package cn.jkp.qingji.ui.labels

import cn.jkp.qingji.ui.components.labels.LabelPaneTexts

/** 想法标签的文案；交互与规则来自共享的 LabelManagerPane。 */
internal val IdeaLabelTexts = LabelPaneTexts(
    hint = "删除标签会保留历史想法；重新添加同名标签可恢复使用。",
    currentTitle = "当前标签",
    addLabel = "标签名称",
    addEntry = "新建标签",
    addDialogTitle = "新建标签",
    addConfirm = "添加",
    rowTagPrefix = "tagRow",
    editAction = "修改标签",
    deleteAction = "删除标签",
    moreAction = "更多操作",
    editDialogTitle = "修改标签名称",
    mergeTitle = "合并标签",
    mergeImpact = { source, target, moved ->
        "「$source」（$moved 条想法）将并入「$target」，原标签消失且不可撤销；同时带两个标签的想法只保留「$target」。"
    },
    purgeTitle = "彻底清除标签",
    purgeImpact = { name, usage ->
        "「$name」及其关联将永久删除，历史想法不再显示该标签（当前影响 $usage 条想法的关联），不可恢复。"
    },
    deletedSection = "已删除标签",
    deletedEmpty = "没有已删除的标签",
    openAction = "查看想法",
)

/** 记账类别的文案；与想法标签共享同一套界面，但类别必填、单选、参与统计。 */
internal val LedgerLabelTexts = LabelPaneTexts(
    hint = "删除类别会保留历史账目；重新添加同名类别可恢复使用。",
    currentTitle = "当前类别",
    addLabel = "类别名称",
    addEntry = "新建类别",
    addDialogTitle = "新建类别",
    addConfirm = "添加",
    rowTagPrefix = "categoryRow",
    editAction = "修改类别",
    deleteAction = "删除类别",
    moreAction = "更多操作",
    editDialogTitle = "修改类别名称",
    mergeTitle = "合并类别",
    mergeImpact = { source, target, moved ->
        "「$source」（$moved 笔账目）将并入「$target」，原类别消失且不可撤销；收支差额与逐笔金额不变，统计与退款冲减归到「$target」。"
    },
    purgeTitle = "彻底清除类别",
    purgeImpact = { name, usage ->
        if (usage > 0) "「$name」仍有 $usage 笔账目在使用，无法彻底清除；请先合并到其他类别。"
        else "「$name」将永久删除且不可恢复；若仍有已删除账目引用它，也会被拒绝。"
    },
    deletedSection = "已删除类别",
    deletedEmpty = "没有已删除的类别",
    openAction = "查看账目",
)
