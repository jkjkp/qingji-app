package cn.jkp.qingji.data.database

import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import cn.jkp.qingji.domain.time.SystemTimeProvider

internal fun seedLedgerCategories(db: SupportSQLiteDatabase) {
    val now = SystemTimeProvider.nowMillis()
    listOf("餐饮", "交通", "购物", "居住", "娱乐", "医疗", "其他").forEachIndexed { index, name ->
        db.execSQL("INSERT INTO ledger_category (name, sort_order, is_deleted, delete_time, create_time, update_time) SELECT ?, ?, 0, NULL, ?, ? WHERE NOT EXISTS (SELECT 1 FROM ledger_category WHERE name = ?)", arrayOf<Any>(name, index, now, now, name))
    }
}

val LEDGER_CREATE_CALLBACK = object : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) { seedLedgerCategories(db) }
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS ledger_category (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL,
            sort_order INTEGER NOT NULL DEFAULT 0, is_deleted INTEGER NOT NULL DEFAULT 0,
            delete_time INTEGER, create_time INTEGER NOT NULL, update_time INTEGER NOT NULL)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS ledger_entry (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, entry_type TEXT NOT NULL,
            is_refund INTEGER NOT NULL DEFAULT 0, amount_fen INTEGER NOT NULL, category_id INTEGER NOT NULL,
            note TEXT, occurred_time INTEGER NOT NULL, is_deleted INTEGER NOT NULL DEFAULT 0,
            delete_time INTEGER, create_time INTEGER NOT NULL, update_time INTEGER NOT NULL)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_ledger_active_time ON ledger_entry(is_deleted, occurred_time)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_ledger_category_time ON ledger_entry(category_id, is_deleted, occurred_time)")
        seedLedgerCategories(db)
    }
}

val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.query("PRAGMA table_info(ledger_entry)").use { columns ->
            while (columns.moveToNext()) if (columns.getString(1) == "title") return
        }
        db.execSQL("ALTER TABLE ledger_entry ADD COLUMN title TEXT")
    }
}
