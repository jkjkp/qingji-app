package cn.jkp.qingji.data.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE task ADD COLUMN start_reminder INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE task ADD COLUMN due_reminder INTEGER NOT NULL DEFAULT 0")
    }
}

/** 旧任务保留原开关及已登记的闹钟标识，直到用户明确编辑提醒。 */
val MIGRATION_15_16 = object : Migration(15, 16) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.query("PRAGMA table_info(task)").use { columns ->
            while (columns.moveToNext()) if (columns.getString(1) == "reminder_plan") return
        }
        db.execSQL("ALTER TABLE task ADD COLUMN reminder_plan TEXT")
    }
}
