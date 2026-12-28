package cn.jkp.qingji.storage

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@Entity
data class RoomProbe(@PrimaryKey val id: Int, val value: String)

@Dao
interface RoomProbeDao {
    @Insert fun insert(probe: RoomProbe)
    @Query("SELECT value FROM RoomProbe WHERE id = :id") fun find(id: Int): String?
}

@Database(entities = [RoomProbe::class], version = 1, exportSchema = false)
abstract class RoomProbeDatabase : RoomDatabase() {
    abstract fun probes(): RoomProbeDao
}

@RunWith(AndroidJUnit4::class)
class RoomSetupTest {
    @Test
    fun inMemoryDatabaseCanWriteAndRead() {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), RoomProbeDatabase::class.java,
        ).build()
        try {
            db.probes().insert(RoomProbe(1, "probe"))
            assertEquals("probe", db.probes().find(1))
        } finally {
            db.close()
        }
    }
}
