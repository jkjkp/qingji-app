package cn.jkp.qingji.domain.activity

/** 活动事件记录的业务类型；热力图口径与事件流水共用。 */
object ActivityKind {
    const val TASK = "task"
    const val LEDGER = "ledger"
    const val IDEA = "idea"
    val ALL = listOf(TASK, LEDGER, IDEA)
}
