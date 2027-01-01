package cn.jkp.qingji.data.database

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import cn.jkp.qingji.data.conversation.SessionRuntime
import cn.jkp.qingji.data.settings.settingsStore
import cn.jkp.qingji.data.settings.reminderDefaultsKey
import cn.jkp.qingji.domain.task.ReminderPlan
import kotlinx.coroutines.flow.first
import java.io.File
import java.util.UUID
import cn.jkp.qingji.data.conversation.session.SessionLegacyDao
import cn.jkp.qingji.data.conversation.session.AgentExecution
import cn.jkp.qingji.data.conversation.session.SessionIndexEntity
import cn.jkp.qingji.data.conversation.session.SessionIndexDao
import cn.jkp.qingji.data.activity.ActivityEventDao
import cn.jkp.qingji.data.activity.ActivityEventEntity
import cn.jkp.qingji.data.conversation.AgentConversationEntity
import cn.jkp.qingji.data.conversation.AgentInteractionEntity
import cn.jkp.qingji.data.conversation.AgentMessageEntity
import cn.jkp.qingji.data.conversation.AgentProposalEntity
import cn.jkp.qingji.data.conversation.AgentTurnEntity
import cn.jkp.qingji.data.conversation.CaptureQueueEntity
import cn.jkp.qingji.data.conversation.ConversationDao
import cn.jkp.qingji.data.idea.IdeaDao
import cn.jkp.qingji.data.idea.IdeaEntity
import cn.jkp.qingji.data.idea.IdeaTagDao
import cn.jkp.qingji.data.idea.IdeaTagEntity
import cn.jkp.qingji.data.idea.IdeaTagLinkEntity
import cn.jkp.qingji.data.ledger.LedgerCategoryDao
import cn.jkp.qingji.data.ledger.LedgerCategoryEntity
import cn.jkp.qingji.data.ledger.LedgerDao
import cn.jkp.qingji.data.ledger.LedgerEntryEntity
import cn.jkp.qingji.data.search.SearchDao
import cn.jkp.qingji.data.settings.LlmConfigDao
import cn.jkp.qingji.data.settings.LlmModelEntity
import cn.jkp.qingji.data.settings.LlmProviderEntity
import cn.jkp.qingji.data.task.TaskCompletion
import cn.jkp.qingji.data.task.TaskDao
import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.data.task.TaskType
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        TaskCompletion::class, TaskEntity::class, TaskType::class, LedgerEntryEntity::class, LedgerCategoryEntity::class,
        IdeaEntity::class, IdeaTagEntity::class, IdeaTagLinkEntity::class,
        ActivityEventEntity::class,
        AgentConversationEntity::class, AgentMessageEntity::class, AgentProposalEntity::class,
        AgentTurnEntity::class, AgentInteractionEntity::class, CaptureQueueEntity::class,
        SessionIndexEntity::class, AgentExecution::class,
        LlmProviderEntity::class, LlmModelEntity::class,
    ],
    version = 18,
    exportSchema = true,
)
abstract class QingjiDatabase : RoomDatabase() {
    abstract fun tasks(): TaskDao
    abstract fun ledger(): LedgerDao
    abstract fun ledgerCategories(): LedgerCategoryDao
    abstract fun ideas(): IdeaDao
    abstract fun ideaTags(): IdeaTagDao
    abstract fun activityEvents(): ActivityEventDao
    abstract fun search(): SearchDao
    abstract fun legacySessions(): SessionLegacyDao
    abstract fun sessionIndex(): SessionIndexDao
    abstract fun conversations(): ConversationDao
    abstract fun llmConfig(): LlmConfigDao

    private var sessionPreferences: DataStore<Preferences>? = null
    internal var exchangeRates = cn.jkp.qingji.data.ledger.ExchangeRates(cn.jkp.qingji.domain.time.SystemTimeProvider)
    internal suspend fun defaultReminderPlan(): ReminderPlan? =
        sessionPreferences?.data?.first()?.get(reminderDefaultsKey)?.let(ReminderPlan::decode)

    internal var sessionDirectory: File? = null
    internal val sessions by lazy {
        val directory = sessionDirectory ?: run {
            check(openHelper.databaseName == null) { "磁盘数据库需要显式指定会话目录" }
            File(System.getProperty("java.io.tmpdir"), UUID.randomUUID().toString())
        }
        SessionRuntime(this, directory, sessionPreferences)
    }

    companion object {
        @Volatile private var instance: QingjiDatabase? = null

        fun getInstance(context: Context): QingjiDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext, QingjiDatabase::class.java, "qingji.db",
            ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18).addCallback(LEDGER_CREATE_CALLBACK).build().also {
                val app = context.applicationContext
                it.sessionDirectory = app.filesDir
                it.sessionPreferences = app.settingsStore
                instance = it
            }
        }
    }
}
