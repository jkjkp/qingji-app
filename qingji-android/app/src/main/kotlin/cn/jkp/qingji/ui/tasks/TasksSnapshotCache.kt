package cn.jkp.qingji.ui.tasks

/** 仅供切换标签时首帧使用。恢复备份或收到内存压力时释放。 */
internal class TasksSnapshotCache {
    @Volatile var presentation: TaskPresentation? = null
}
