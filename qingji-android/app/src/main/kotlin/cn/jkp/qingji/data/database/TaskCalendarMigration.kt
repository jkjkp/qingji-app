package cn.jkp.qingji.data.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS task_type (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, rgb INTEGER NOT NULL,
            create_time INTEGER NOT NULL, update_time INTEGER NOT NULL)""")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_task_type_name ON task_type(name)")
        val columns = db.query("PRAGMA table_info(task)").use { cursor ->
            val index = cursor.getColumnIndexOrThrow("name")
            buildSet { while (cursor.moveToNext()) add(cursor.getString(index)) }
        }
        if ("type_id" !in columns) db.execSQL("ALTER TABLE task ADD COLUMN type_id INTEGER")
        if ("tentative" !in columns) db.execSQL("ALTER TABLE task ADD COLUMN tentative INTEGER NOT NULL DEFAULT 0")
    }
}
