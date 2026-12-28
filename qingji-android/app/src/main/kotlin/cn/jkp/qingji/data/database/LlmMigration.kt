package cn.jkp.qingji.data.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** v7：新增 LLM 厂商与模型两张表；只建表，不改动已有六张表（含 Agent 五表）。 */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS llm_provider (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, provider_key TEXT NOT NULL,
            display_name TEXT NOT NULL, base_url TEXT NOT NULL, api_protocol TEXT NOT NULL,
            is_builtin INTEGER NOT NULL DEFAULT 0, last_test_time INTEGER,
            last_test_result TEXT, last_test_error TEXT,
            create_time INTEGER NOT NULL, update_time INTEGER NOT NULL)""")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS uk_provider_key ON llm_provider(provider_key)")

        db.execSQL("""CREATE TABLE IF NOT EXISTS llm_model (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, provider_id INTEGER NOT NULL,
            model_key TEXT NOT NULL, display_name TEXT,
            tool_support TEXT NOT NULL DEFAULT 'unknown', supports_vision INTEGER,
            max_context INTEGER, create_time INTEGER NOT NULL, update_time INTEGER NOT NULL)""")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS uk_model_provider_key ON llm_model(provider_id, model_key)")
    }
}
