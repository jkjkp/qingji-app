package cn.jkp.qingji.data.ledger

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.database.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Run write and read in separate instrumentation processes, with a force-stop between them. */
class LedgerProcessRestartTest {
    @Test fun persistsAcrossProcessRestart(): Unit = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val name = args.getString("ledgerProcessDatabase").orEmpty()
        assumeTrue(name.startsWith("test-ledger-process-") && name.endsWith(".db"))
        val phase = args.getString("ledgerProcessPhase")
        require(phase in listOf("write", "read"))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.databaseBuilder(context, QingjiDatabase::class.java, name)
            .addCallback(LEDGER_CREATE_CALLBACK).addMigrations(MIGRATION_1_2).build()
        try {
            val repo = LedgerRepository(db)
            if (phase == "write") {
                val category = repo.observeCategories().first().first().id
                repo.save(null, LedgerInput("expense", false, "123.45", category, "进程恢复检查", 100))
                val deleted = repo.save(null, LedgerInput("income", true, "1.00", category, "保持删除", 100))
                repo.delete(deleted)
                repo.deleteCategory(category)
            } else {
                val entries = repo.observeEntries(0, 1000).first()
                assertEquals(1, entries.size)
                assertEquals("进程恢复检查", entries.single().note)
                assertEquals(12345L, entries.single().amountFen)
                assertEquals(LedgerTotals(12345, 0, -12345, 1), repo.observeTotals(0, 1000).first())
                assertEquals(12345L, repo.observeCategoryAmounts(0, 1000).first().single().amount)
                assertTrue(repo.observeCategories().first().first().isDeleted)
                assertTrue(db.ledger().find(2)!!.isDeleted)
            }
        } finally {
            db.close()
            if (phase == "read") context.deleteDatabase(name)
        }
    }
}
