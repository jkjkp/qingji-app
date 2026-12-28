package cn.jkp.qingji.data.settings

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 上次会话的本机保存：只记真实会话，空值不覆盖。 */
@RunWith(AndroidJUnit4::class)
class LastChatStoreTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = LastChatStore(ctx)

    @Before fun reset() { runBlocking { store.clear() } }

    @After fun cleanup() { runBlocking { store.clear() } }

    @Test fun savesAndClearsLastSession() = runBlocking {
        val id = java.util.UUID.randomUUID().toString()
        store.set(id)
        assertEquals(id, store.id.first())
        store.clear()
        assertNull(store.id.first())
    }

    @Test fun ignoresEmptyId() = runBlocking {
        store.set("")
        assertNull(store.id.first())
    }
}
