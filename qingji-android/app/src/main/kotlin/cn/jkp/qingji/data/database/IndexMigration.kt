package cn.jkp.qingji.data.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v11：只为查询补索引，不改表和字段，既有数据原样保留。
 * 两个索引都使用 IF NOT EXISTS，重复执行不会报错；回退需恢复 v10 备份或删除索引后重建旧版。
 */
val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // 撤销删除：WHERE kind = ? AND entity_id = ? AND action = 'delete' 取 MAX(id)。
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_activity_entity_action " +
                "ON activity_event(kind, entity_id, action, id)",
        )
        // 会话列表预览：相关子查询按 conversation_id + role 倒序取 seq 最大的一条。
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_agent_message_conv_role_seq " +
                "ON agent_message(conversation_id, role, seq)",
        )
    }
}
