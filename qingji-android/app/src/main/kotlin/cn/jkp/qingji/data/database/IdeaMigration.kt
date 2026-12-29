package cn.jkp.qingji.data.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS idea (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, content TEXT NOT NULL,
            occurred_time INTEGER NOT NULL, mood INTEGER,
            is_deleted INTEGER NOT NULL DEFAULT 0, delete_time INTEGER,
            create_time INTEGER NOT NULL, update_time INTEGER NOT NULL)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_idea_active_time ON idea(is_deleted, occurred_time)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS idea_tag (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL,
            is_deleted INTEGER NOT NULL DEFAULT 0, delete_time INTEGER,
            create_time INTEGER NOT NULL, update_time INTEGER NOT NULL)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS idea_tag_link (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, idea_id INTEGER NOT NULL,
            tag_id INTEGER NOT NULL, is_deleted INTEGER NOT NULL DEFAULT 0, delete_time INTEGER,
            create_time INTEGER NOT NULL, update_time INTEGER NOT NULL)""")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS uk_idea_tag_link ON idea_tag_link(idea_id, tag_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_idea_tag_link_tag ON idea_tag_link(tag_id)")
    }
}

/** 2026-12-10 用户取消想法心情字段；重建表以兼容 minSdk 26，内容与时间保留。 */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS idea_new (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, content TEXT NOT NULL,
            occurred_time INTEGER NOT NULL, is_deleted INTEGER NOT NULL DEFAULT 0,
            delete_time INTEGER, create_time INTEGER NOT NULL, update_time INTEGER NOT NULL)""")
        db.execSQL("""INSERT INTO idea_new (id, content, occurred_time, is_deleted, delete_time, create_time, update_time)
            SELECT id, content, occurred_time, is_deleted, delete_time, create_time, update_time FROM idea""")
        db.execSQL("DROP TABLE idea")
        db.execSQL("ALTER TABLE idea_new RENAME TO idea")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_idea_active_time ON idea(is_deleted, occurred_time)")
    }
}

/** 2026-12-29 想法增加可选标题；旧想法标题保持 NULL，可重复执行。 */
val MIGRATION_16_17 = object : Migration(16, 17) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.query("PRAGMA table_info(idea)").use { columns ->
            while (columns.moveToNext()) if (columns.getString(1) == "title") return
        }
        db.execSQL("ALTER TABLE idea ADD COLUMN title TEXT")
    }
}
