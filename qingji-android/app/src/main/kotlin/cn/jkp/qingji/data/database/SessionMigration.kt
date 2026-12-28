package cn.jkp.qingji.data.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** 此处仅建表。旧库搬迁必须在 Room 完成 schema 校验后另行执行。 */
val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS session_index (
            id TEXT NOT NULL PRIMARY KEY, title TEXT, preview TEXT, last_active_time INTEGER NOT NULL,
            create_time INTEGER NOT NULL, update_time INTEGER NOT NULL, pending_turn INTEGER,
            pending_operation TEXT, file_size INTEGER NOT NULL, committed_offset INTEGER NOT NULL,
            last_tx_id TEXT, status TEXT NOT NULL)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_session_index_last_active_time ON session_index(last_active_time)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS agent_execution (
            operation_id TEXT NOT NULL PRIMARY KEY, session_id TEXT NOT NULL, kind TEXT NOT NULL,
            request_hash TEXT NOT NULL, committed_at INTEGER NOT NULL, receipt TEXT)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_execution_session_id ON agent_execution(session_id)")
    }
}
