package cn.jkp.qingji.data.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** 历史事件没有当时的内容，保留 NULL，读取时单独标明。 */
val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.query("PRAGMA table_info(activity_event)").use { cursor ->
            val name = cursor.getColumnIndexOrThrow("name")
            while (cursor.moveToNext()) if (cursor.getString(name) == "snapshot") return
        }
        db.execSQL("ALTER TABLE activity_event ADD COLUMN snapshot TEXT")
    }
}
