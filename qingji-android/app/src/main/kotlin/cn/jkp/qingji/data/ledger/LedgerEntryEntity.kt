package cn.jkp.qingji.data.ledger

import androidx.room.*

@Entity(tableName = "ledger_entry", indices = [
    Index(value = ["is_deleted", "occurred_time"], name = "idx_ledger_active_time"),
    Index(value = ["category_id", "is_deleted", "occurred_time"], name = "idx_ledger_category_time"),
])
data class LedgerEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "entry_type") val entryType: String,
    @ColumnInfo(name = "is_refund", defaultValue = "0") val isRefund: Boolean = false,
    @ColumnInfo(name = "amount_fen") val amountFen: Long,
    @ColumnInfo(name = "category_id") val categoryId: Long,
    val note: String? = null,
    @ColumnInfo(name = "occurred_time") val occurredTime: Long,
    @ColumnInfo(name = "is_deleted", defaultValue = "0") val isDeleted: Boolean = false,
    @ColumnInfo(name = "delete_time") val deleteTime: Long? = null,
    @ColumnInfo(name = "create_time") val createTime: Long,
    @ColumnInfo(name = "update_time") val updateTime: Long,
    val title: String? = null,
    @ColumnInfo(name = "fx_snapshot") val fxSnapshot: String? = null,
)
