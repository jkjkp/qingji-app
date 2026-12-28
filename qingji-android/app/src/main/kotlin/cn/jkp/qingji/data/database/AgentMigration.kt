package cn.jkp.qingji.data.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** v6：新增 Agent 会话、消息、提案、回合与离线归纳队列表；只建表，不改动既有数据。 */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS agent_conversation (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT,
            last_active_time INTEGER NOT NULL, create_time INTEGER NOT NULL, update_time INTEGER NOT NULL)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_agent_conversation_active ON agent_conversation(last_active_time DESC)")

        db.execSQL("""CREATE TABLE IF NOT EXISTS agent_message (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, conversation_id INTEGER NOT NULL,
            turn_id INTEGER, seq INTEGER NOT NULL, role TEXT NOT NULL, kind TEXT NOT NULL,
            status TEXT NOT NULL, tool_call_id TEXT, content TEXT, payload TEXT,
            is_compacted INTEGER NOT NULL DEFAULT 0, token_estimate INTEGER,
            create_time INTEGER NOT NULL, update_time INTEGER NOT NULL)""")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS uk_agent_message_conversation_seq ON agent_message(conversation_id, seq)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_agent_message_page ON agent_message(conversation_id, id DESC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_agent_message_turn ON agent_message(turn_id, id)")

        db.execSQL("""CREATE TABLE IF NOT EXISTS agent_proposal (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, conversation_id INTEGER NOT NULL,
            turn_id INTEGER, request_id TEXT NOT NULL, tool TEXT NOT NULL, target_type TEXT,
            target_id INTEGER, payload TEXT NOT NULL, status TEXT NOT NULL, batch_id TEXT,
            error_code TEXT, resolved_time INTEGER, create_time INTEGER NOT NULL,
            update_time INTEGER NOT NULL)""")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS uk_agent_proposal_conversation_request ON agent_proposal(conversation_id, request_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_agent_proposal_turn ON agent_proposal(turn_id, status)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_agent_proposal_batch ON agent_proposal(batch_id)")

        db.execSQL("""CREATE TABLE IF NOT EXISTS agent_turn (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, conversation_id INTEGER NOT NULL,
            status TEXT NOT NULL, abort_requested INTEGER NOT NULL DEFAULT 0,
            round_count INTEGER NOT NULL DEFAULT 0, model TEXT NOT NULL, endpoint TEXT NOT NULL,
            params TEXT, token_input INTEGER NOT NULL DEFAULT 0, token_output INTEGER NOT NULL DEFAULT 0,
            no_progress_signature TEXT, checkpoint_seq INTEGER, last_error TEXT,
            create_time INTEGER NOT NULL, update_time INTEGER NOT NULL)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_agent_turn_recover ON agent_turn(status, id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_agent_turn_conversation ON agent_turn(conversation_id, id DESC)")

        db.execSQL("""CREATE TABLE IF NOT EXISTS capture_queue (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, raw_text TEXT NOT NULL,
            source TEXT NOT NULL, status TEXT NOT NULL, fail_reason TEXT,
            create_time INTEGER NOT NULL, update_time INTEGER NOT NULL)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_capture_queue_pending ON capture_queue(status, id)")
    }
}
