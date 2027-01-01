package cn.jkp.qingji.data.database

import android.database.Cursor
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.RepeatRule
import cn.jkp.qingji.data.settings.LlmPresets
import cn.jkp.qingji.data.task.presetTypes
import android.database.sqlite.SQLiteDatabase
import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import androidx.sqlite.db.SupportSQLiteDatabase
import cn.jkp.qingji.data.conversation.session.sessionUuid
import java.io.File

/** 表名和列名由本机结构限定。备份文件不包含可执行 SQL。 */
internal object BackupTables {
    private val tables = listOf(
        "task_type", "task", "task_completion", "ledger_category", "ledger_entry",
        "idea", "idea_tag", "idea_tag_link", "activity_event", "capture_queue",
        "llm_provider", "llm_model", "agent_execution",
    )

    fun write(sql: SupportSQLiteDatabase, out: JsonWriter) {
        out.beginObject()
        for (table in tables) sql.query("SELECT * FROM $table").use { rows ->
            out.name(table).beginArray()
            out.beginArray()
            rows.columnNames.forEach { out.value(it) }
            out.endArray()
            while (rows.moveToNext()) {
                out.beginArray()
                for (i in 0 until rows.columnCount) when (rows.getType(i)) {
                    Cursor.FIELD_TYPE_NULL -> out.nullValue()
                    Cursor.FIELD_TYPE_INTEGER -> out.value(rows.getLong(i))
                    Cursor.FIELD_TYPE_STRING -> out.value(rows.getString(i))
                    else -> error("备份字段类型不支持")
                }
                out.endArray()
            }
            out.endArray()
        }
        out.endObject()
    }

    /** 先在独立临时库验证主键、唯一索引、空值与业务引用。 */
    fun read(source: SupportSQLiteDatabase, input: JsonReader, file: File, version: Int) {
        SQLiteDatabase.openOrCreateDatabase(file, null).use { stage ->
            stage.beginTransaction()
            try {
                val left = tables.toMutableSet()
                input.beginObject()
                while (input.hasNext()) {
                    val table = input.nextName()
                    require(left.remove(table))
                    source.query("SELECT sql FROM sqlite_master WHERE tbl_name=? AND type IN ('table','index') " +
                        "AND sql IS NOT NULL ORDER BY type DESC", arrayOf(table)).use { ddl ->
                        while (ddl.moveToNext()) stage.execSQL(ddl.getString(0))
                    }
                    val types = mutableMapOf<String, String>()
                    stage.rawQuery("PRAGMA table_info($table)", null).use { columns ->
                        while (columns.moveToNext()) types[columns.getString(1)] = columns.getString(2)
                    }
                    input.beginArray()
                    input.beginArray()
                    val names = buildList { while (input.hasNext()) add(input.nextString()) }
                    input.endArray()
                    // 旧版按原列集写入，新增的可空列保留 NULL，不转换原提醒开关。
                    val expected = when {
                        version == 1 && table == "ledger_entry" -> types.keys - setOf("title", "fx_snapshot")
                        version < 5 && table == "ledger_entry" -> types.keys - "fx_snapshot"
                        version < 3 && table == "task" -> types.keys - "reminder_plan"
                        version < 4 && table == "idea" -> types.keys - "title"
                        else -> types.keys
                    }
                    require(names.size == expected.size && names.toSet() == expected)
                    stage.compileStatement(insertSql(table, names)).use { statement ->
                        while (input.hasNext()) {
                            input.beginArray()
                            for ((i, column) in names.withIndex()) {
                                when (input.peek()) {
                                    JsonToken.NULL -> { input.nextNull(); statement.bindNull(i + 1) }
                                    JsonToken.NUMBER -> {
                                        require(types[column] == "INTEGER")
                                        statement.bindLong(i + 1, input.nextString().toLong())
                                    }
                                    JsonToken.STRING -> {
                                        require(types[column] == "TEXT")
                                        statement.bindString(i + 1, input.nextString())
                                    }
                                    else -> error("备份字段无效")
                                }
                            }
                            input.endArray()
                            statement.executeInsert()
                        }
                    }
                    input.endArray()
                }
                input.endObject()
                require(left.isEmpty())
                validate(stage)
                stage.setTransactionSuccessful()
            } finally { stage.endTransaction() }
        }
    }

    private fun validate(db: SQLiteDatabase) {
        db.rawQuery("SELECT repeat_rule FROM task WHERE repeat_rule LIKE 'L1:%'", null).use { rows ->
            while (rows.moveToNext()) {
                val rule = RepeatRule.decode(rows.getString(0))
                require(rule.next(rule.anchor, emptySet()) != null) { "农历重复范围内没有有效日期" }
            }
        }
        db.rawQuery("SELECT fx_snapshot, amount_fen FROM ledger_entry WHERE fx_snapshot IS NOT NULL", null).use { rows ->
            while (rows.moveToNext()) cn.jkp.qingji.domain.ledger.ForeignMoney.decode(rows.getString(0)).verify(rows.getLong(1))
        }
        db.rawQuery("SELECT reminder_plan, start_date, due_date, repeat_rule, start_reminder, due_reminder " +
            "FROM task WHERE reminder_plan IS NOT NULL", null).use { rows ->
            while (rows.moveToNext()) {
                val plan = ReminderPlan.decode(rows.getString(0))
                plan.validateFor(!rows.getString(1).isNullOrBlank(), !rows.getString(2).isNullOrBlank(),
                    rows.getString(3)?.let(RepeatRule::decode))
                require(plan.startReminder == (rows.getInt(4) != 0) && plan.dueReminder == (rows.getInt(5) != 0))
            }
        }
        for ((table, key, parent) in listOf(
            Triple("task_completion", "taskId", "task"), Triple("task", "type_id", "task_type"),
            Triple("ledger_entry", "category_id", "ledger_category"), Triple("idea_tag_link", "idea_id", "idea"),
            Triple("idea_tag_link", "tag_id", "idea_tag"), Triple("llm_model", "provider_id", "llm_provider"),
        )) {
            val builtins = if (key == "type_id") " AND $key NOT IN (${presetTypes.joinToString { it.id.toString() }})" else ""
            db.rawQuery("SELECT 1 FROM $table WHERE $key IS NOT NULL$builtins AND $key NOT IN (SELECT id FROM $parent) LIMIT 1", null)
                .use { require(!it.moveToFirst()) { "备份存在无效引用" } }
        }
        db.rawQuery("SELECT base_url, provider_key FROM llm_provider", null).use {
            while (it.moveToNext()) require(LlmPresets.byKey(it.getString(1))?.baseUrl == it.getString(0))
        }
        db.rawQuery("SELECT operation_id, session_id, receipt FROM agent_execution", null).use {
            while (it.moveToNext()) {
                sessionUuid(it.getString(0))
                sessionUuid(it.getString(1))
                require(it.isNull(2))
            }
        }
    }

    private fun insertSql(table: String, columns: List<String>) =
        "INSERT INTO $table (${columns.joinToString()}) VALUES (${columns.joinToString { "?" }})"

    /** 由调用方持有整个覆盖恢复的 Room 事务。 */
    fun restore(stage: SQLiteDatabase, destination: SupportSQLiteDatabase) {
        for (table in tables.asReversed()) destination.execSQL("DELETE FROM $table")
        for (table in tables) stage.rawQuery("SELECT * FROM $table", null).use { rows ->
            destination.compileStatement(insertSql(table, rows.columnNames.toList())).use { insert ->
                while (rows.moveToNext()) {
                    for (i in 0 until rows.columnCount) when (rows.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> insert.bindNull(i + 1)
                        Cursor.FIELD_TYPE_INTEGER -> insert.bindLong(i + 1, rows.getLong(i))
                        Cursor.FIELD_TYPE_STRING -> insert.bindString(i + 1, rows.getString(i))
                        else -> error("备份字段类型不支持")
                    }
                    insert.executeInsert()
                }
            }
        }
    }
}
