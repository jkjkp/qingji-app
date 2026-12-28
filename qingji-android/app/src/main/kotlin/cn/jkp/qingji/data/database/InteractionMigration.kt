package cn.jkp.qingji.data.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v10：新增 `agent_interaction`（用户决定过程），并给 `agent_message` 补上交互回复关联列。
 * 只做加法：不改写既有消息与提案内容，旧会话照常可读；旧待确认提案的交互由运行时补建。
 */
val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS agent_interaction (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            conversation_id INTEGER NOT NULL,
            turn_id INTEGER,
            message_id INTEGER NOT NULL,
            block_id TEXT NOT NULL,
            type TEXT NOT NULL,
            blocking INTEGER NOT NULL,
            decision_status TEXT NOT NULL,
            execution_status TEXT NOT NULL,
            revision INTEGER NOT NULL,
            batch_id TEXT,
            definition TEXT NOT NULL,
            draft TEXT,
            response TEXT,
            response_message_id INTEGER,
            response_key TEXT,
            result TEXT,
            error_code TEXT,
            superseded_by INTEGER,
            created_time INTEGER NOT NULL,
            answered_time INTEGER,
            resolved_time INTEGER,
            updated_time INTEGER NOT NULL)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_agent_interaction_conversation ON agent_interaction(conversation_id, decision_status)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_agent_interaction_turn ON agent_interaction(turn_id, decision_status)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS uk_agent_interaction_block ON agent_interaction(message_id, block_id)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS uk_agent_interaction_response ON agent_interaction(response_key)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_agent_interaction_batch ON agent_interaction(batch_id)")

        db.execSQL("ALTER TABLE agent_message ADD COLUMN reply_to_message_id INTEGER")
        db.execSQL("ALTER TABLE agent_message ADD COLUMN interaction_id INTEGER")
        db.execSQL("ALTER TABLE agent_message ADD COLUMN action_key TEXT")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS uk_agent_message_action ON agent_message(action_key)")
    }
}
