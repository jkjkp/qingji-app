package cn.jkp.qingji

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.view.WindowCompat
import androidx.datastore.preferences.core.edit
import cn.jkp.qingji.agent.CaptureRecovery
import cn.jkp.qingji.core.DEEP_LINK_CHAT_ID
import cn.jkp.qingji.core.DEEP_LINK_TASK_ID
import cn.jkp.qingji.core.OPEN_REMINDER_HEALTH
import cn.jkp.qingji.data.settings.aiEnabled
import cn.jkp.qingji.data.settings.settingsStore
import cn.jkp.qingji.ui.pack.AppHostState
import cn.jkp.qingji.ui.pack.DEFAULT_UI_PACK_ID
import cn.jkp.qingji.ui.pack.UiPackRegistry
import cn.jkp.qingji.ui.packs.classic.ClassicUiPack
import cn.jkp.qingji.ui.packs.dawn.DawnClassicUiPack
import cn.jkp.qingji.ui.packs.subscriptions.SubsClassicUiPack
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID

/** 应用已注册的 UI 包列表；新增风格包只需在此追加一项。 */
internal val AppUiPacks = UiPackRegistry(
    listOf(ClassicUiPack, DawnClassicUiPack, SubsClassicUiPack),
    legacyIds = mapOf(
        "dawn" to DawnClassicUiPack.meta.id,
        "subs_dashboard" to SubsClassicUiPack.meta.id,
    ),
)

class MainActivity : ComponentActivity() {
    private var recovery: CaptureRecovery? = null
    private val container: AppContainer get() = (application as QingjiApplication).container

    override fun onStart() {
        super.onStart()
        (application as QingjiApplication).visible()
        container.turnCoordinator.foreground()
        if (container.restoreState.value == RestoreState.Ready) startRecovery()
    }

    private fun startRecovery() {
        if (recovery != null) return
        recovery = CaptureRecovery(applicationContext, container.turnCoordinator) { container.agentRuntime }
            .also { it.start() }
    }

    override fun onStop() {
        container.turnCoordinator.background()
        recovery?.close()
        recovery = null
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val appContainer = container
        setContent {
            val restore by container.restoreState.collectAsState()
            if (restore != RestoreState.Ready) {
                LaunchedEffect(restore) {
                    recovery?.close()
                    recovery = null
                }
                QingjiTheme {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (restore == RestoreState.Applying) Text("正在恢复本机数据…")
                        else Button(onClick = { (application as QingjiApplication).resumeRestore() }) {
                            Text("恢复未完成，检查可用空间后重试")
                        }
                    }
                }
                return@setContent
            }
            LaunchedEffect(restore) {
                if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) startRecovery()
            }
            val savedTheme = remember { applicationContext.settingsStore.data.map { it[themeKey] ?: "跟随系统" } }
            val savedStyle = remember { applicationContext.settingsStore.data.map { it[uiStyleKey] ?: DEFAULT_UI_PACK_ID } }
            val theme by savedTheme.collectAsState("跟随系统")
            val uiStyle = savedStyle.collectAsState(DEFAULT_UI_PACK_ID).value
            val scope = rememberCoroutineScope()
            val darkTheme = when (theme) {
                "浅色" -> false
                "深色" -> true
                else -> isSystemInDarkTheme()
            }
            val activePack = remember(uiStyle) { AppUiPacks.resolve(uiStyle) }
            if (AppUiPacks.currentId(uiStyle) != uiStyle) {
                LaunchedEffect(uiStyle) {
                    // 只回写仍未迁移的旧值，避免覆盖刚刚切换或恢复的偏好。
                    applicationContext.settingsStore.edit {
                        if (it[uiStyleKey] == uiStyle) it[uiStyleKey] = activePack.meta.id
                    }
                }
            }
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
            QingjiTheme(
                darkTheme = darkTheme,
                spec = activePack.themeSpec(darkTheme),
                overrides = activePack.componentOverrides,
            ) {
                CompositionLocalProvider(LocalAppContainer provides appContainer) {
                    QingjiScreen(
                        theme = theme,
                        onThemeChange = { next -> scope.launch { applicationContext.settingsStore.edit { it[themeKey] = next } } },
                        initialTask = intent.getLongExtra(DEEP_LINK_TASK_ID, 0L).takeIf { it > 0 },
                        initialChat = intent.getStringExtra(DEEP_LINK_CHAT_ID)?.takeIf { id ->
                            runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)
                        },
                        initialHealth = intent.getBooleanExtra(OPEN_REMINDER_HEALTH, false),
                        uiStyle = activePack.meta.id,
                        onUiStyleChange = { next -> scope.launch { applicationContext.settingsStore.edit { it[uiStyleKey] = next } } },
                    )
                }
            }
        }
    }
}

@Composable
fun QingjiScreen(
    theme: String = "跟随系统",
    onThemeChange: (String) -> Unit = {},
    initialTask: Long? = null,
    initialChat: String? = null,
    initialHealth: Boolean = false,
    uiStyle: String = DEFAULT_UI_PACK_ID,
    onUiStyleChange: (String) -> Unit = {},
    packs: UiPackRegistry = AppUiPacks,
) {
    val ctx = LocalContext.current
    val ai by remember(ctx) { ctx.aiEnabled }.collectAsState(true)
    val pack = remember(packs, uiStyle) { packs.resolve(uiStyle) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var appearanceOpen by rememberSaveable { mutableStateOf(false) }
    val overlayActive = settingsOpen || appearanceOpen
    val host = remember(
        theme, onThemeChange, pack, packs, onUiStyleChange, ai, initialTask, initialChat, initialHealth, overlayActive,
    ) {
        AppHostState(
            themeMode = theme,
            onThemeModeChange = onThemeChange,
            uiStyleId = pack.meta.id,
            availablePacks = packs.metas,
            onUiStyleChange = onUiStyleChange,
            aiEnabled = ai,
            initialTaskId = initialTask,
            initialChatId = initialChat,
            initialReminderHealth = initialHealth,
            topOverlayActive = overlayActive,
            onOpenSettings = { settingsOpen = true },
            onOpenAppearance = { appearanceOpen = true },
        )
    }
    Box(Modifier.fillMaxSize()) {
        key(pack.shellKey) {
            pack.RootShell(host = host) { destination, onBack ->
                DestinationHost(pack = pack, host = host, destination = destination, onBack = onBack)
            }
        }
        TopPreferenceOverlays(
            host = host,
            settingsOpen = settingsOpen,
            appearanceOpen = appearanceOpen,
            onCloseSettings = { settingsOpen = false },
            onOpenAppearance = { appearanceOpen = true },
            onCloseAppearance = { appearanceOpen = false },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun QingjiScreenPreview() {
    QingjiTheme { QingjiScreen() }
}
