package cn.jkp.qingji.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.time.TimeProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LlmRepositoryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var db: QingjiDatabase
    private lateinit var file: File
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var repo: LlmRepository

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        // 每个用例独立文件，避免与 App 真实设置或其他用例共用同一个 DataStore。
        file = File(context.cacheDir, "llm-test-${UUID.randomUUID()}.preferences_pb")
        dataStore = PreferenceDataStoreFactory.create(scope = scope) { file }
        repo = LlmRepository(db, LlmKeyStore(dataStore), TimeProvider { NOW })
    }

    @After fun tearDown() {
        db.close()
        scope.cancel()
        file.delete()
    }

    @Test fun seedsBuiltInProviderAndModelsOnlyOnce() = runBlocking {
        repo.ensureReady()

        val status = repo.observeProviders().first().single()
        assertEquals("deepseek", status.provider.providerKey)
        assertEquals("https://api.deepseek.com", status.provider.baseUrl)
        assertEquals(3, status.modelCount)
        assertFalse(status.hasKey)

        val models = repo.observeProviderDetail(status.provider.id).first()!!.models
        assertEquals(
            listOf("deepseek-flash", "deepseek-v4-pro", "deepseek-v4-flash"),
            models.map { it.modelKey },
        )
        // 默认当前模型是推荐模型。
        assertEquals("deepseek-flash", repo.observeCurrent().first()!!.model.modelKey)

        // 再次进入不重复插入，也不覆盖已有的测试结果。
        repo.recordToolSupport(models.first().id, ToolSupport.NONE)
        repo.ensureReady()
        val again = repo.observeProviderDetail(status.provider.id).first()!!
        assertEquals(3, again.models.size)
        assertEquals(ToolSupport.NONE, again.models.first { it.id == models.first().id }.toolSupport)
    }

    @Test fun migratesLegacySingleProviderSettings() = runBlocking {
        val cipher = ApiKeyCipher("test_alias_${UUID.randomUUID()}")
        // 旧版把模型当预设平铺，密钥密文、三态与上次测试都塞在一个文件里。
        dataStore.edit {
            it[stringPreferencesKey("preset_id")] = "deepseek-v4-pro"
            it[stringPreferencesKey("api_key_cipher")] = cipher.encrypt("sk-legacy")
            it[stringPreferencesKey("tool_support")] = "text-only"
            it[stringPreferencesKey("last_error")] = ""
            it[longPreferencesKey("last_tested_time")] = NOW
        }
        val keys = LlmKeyStore(dataStore, cipher)
        val migrated = LlmRepository(db, keys, TimeProvider { NOW })
        migrated.ensureReady()

        // 密文直接搬家：用户不必重填密钥。
        assertEquals("sk-legacy", migrated.apiKey("deepseek"))
        val current = migrated.observeCurrent().first()!!
        assertEquals("deepseek-v4-pro", current.model.modelKey)
        // 旧 `text-only` 映射到模型的 `none`，厂商层只记连通结果。
        assertEquals(ToolSupport.NONE, current.model.toolSupport)
        assertEquals(LlmTestResult.OK, current.provider.lastTestResult)
        assertNull(current.provider.lastTestError)
        // 旧键删掉，避免下次再迁移。
        assertNull(keys.readLegacy())
    }

    @Test fun addsModelAndRejectsDuplicateKey() = runBlocking {
        repo.ensureReady()
        val providerId = repo.observeProviders().first().single().provider.id

        assertTrue(repo.addModel(providerId, " deepseek-v5 "))
        val models = repo.observeProviderDetail(providerId).first()!!.models
        assertEquals(4, models.size)
        assertEquals("deepseek-v5", models.last().modelKey)

        assertFalse(repo.addModel(providerId, "deepseek-v5"))
        assertEquals(4, repo.observeProviderDetail(providerId).first()!!.models.size)
    }

    @Test fun recordsConnectivityAndToolSupportSeparately() = runBlocking {
        repo.ensureReady()
        val providerId = repo.observeProviders().first().single().provider.id
        val model = repo.observeProviderDetail(providerId).first()!!.models.first()

        repo.recordConnectivity(providerId, "密钥无效或无权限（401）")
        var detail = repo.observeProviderDetail(providerId).first()!!
        assertEquals(LlmTestResult.FAILED, detail.provider.lastTestResult)
        assertEquals("密钥无效或无权限（401）", detail.provider.lastTestError)
        assertEquals(NOW, detail.provider.lastTestTime)

        // 厂商连通失败不影响模型能力字段的写入路径；成功后清掉错误文案。
        repo.recordConnectivity(providerId, null)
        repo.recordToolSupport(model.id, ToolSupport.FULL)
        detail = repo.observeProviderDetail(providerId).first()!!
        assertEquals(LlmTestResult.OK, detail.provider.lastTestResult)
        assertNull(detail.provider.lastTestError)
        assertEquals(ToolSupport.FULL, detail.models.first { it.id == model.id }.toolSupport)
    }

    @Test fun selectingModelUpdatesCurrentSelection() = runBlocking {
        repo.ensureReady()
        val providerId = repo.observeProviders().first().single().provider.id
        val pro = repo.observeProviderDetail(providerId).first()!!.models.first { it.modelKey == "deepseek-v4-pro" }

        repo.selectModel(pro.id)

        assertEquals(pro.id, repo.observeCurrent().first()!!.model.id)
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
