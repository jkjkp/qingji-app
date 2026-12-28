package cn.jkp.qingji.data.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v5：新增活动事件流水。按现有记录补录历史：每条记录补 1 条 create（create_time），
 * 已删除的再补 1 条 delete（delete_time）；日期按设备当前本地时区换算。
 */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS activity_event (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, kind TEXT NOT NULL, action TEXT NOT NULL,
            entity_id INTEGER NOT NULL, local_date TEXT NOT NULL, occurred_time INTEGER NOT NULL,
            source TEXT NOT NULL DEFAULT 'user')""")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_activity_date_kind ON activity_event(local_date, kind)")
        for ((kind, table) in listOf("task" to "task", "ledger" to "ledger_entry", "idea" to "idea")) {
            db.execSQL("""INSERT INTO activity_event (kind, action, entity_id, local_date, occurred_time, source)
                SELECT '$kind', 'create', id, strftime('%Y-%m-%d', create_time / 1000, 'unixepoch', 'localtime'), create_time, 'user'
                FROM $table""")
            db.execSQL("""INSERT INTO activity_event (kind, action, entity_id, local_date, occurred_time, source)
                SELECT '$kind', 'delete', id, strftime('%Y-%m-%d', delete_time / 1000, 'unixepoch', 'localtime'), delete_time, 'user'
                FROM $table WHERE is_deleted = 1 AND delete_time IS NOT NULL""")
        }
    }
}
