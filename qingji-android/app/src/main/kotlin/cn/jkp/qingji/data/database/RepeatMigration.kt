package cn.jkp.qingji.data.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE task ADD COLUMN repeat_rule TEXT")
        db.execSQL("""CREATE TABLE task_completion (taskId INTEGER NOT NULL, slot TEXT NOT NULL,
            rule TEXT NOT NULL, completedAt INTEGER NOT NULL, undone INTEGER NOT NULL, PRIMARY KEY(taskId,slot))""")
    }
}
