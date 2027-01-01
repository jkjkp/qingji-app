package cn.jkp.qingji.data.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** NULL 表示原人民币账目，绝不从旧备注推测币种或重写历史金额。 */
val MIGRATION_17_18 = object : Migration(17, 18) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.query("PRAGMA table_info(ledger_entry)").use { columns ->
            while (columns.moveToNext()) if (columns.getString(1) == "fx_snapshot") return
        }
        db.execSQL("ALTER TABLE ledger_entry ADD COLUMN fx_snapshot TEXT")
    }
}
