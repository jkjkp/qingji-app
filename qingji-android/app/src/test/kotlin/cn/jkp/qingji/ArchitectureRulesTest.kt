package cn.jkp.qingji

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 静态守护架构解耦约束（方案 6.1 + 第二轮 D5）：扫描主源码全文的包引用（含全限定名），
 * 避免只扫 import 行被绕过；不依赖 Android 运行环境。
 */
class ArchitectureRulesTest {
    private val root: File by lazy { findRoot() }
    private val sources: Map<String, String> by lazy {
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .associate { it.relativeTo(root).path.replace(File.separatorChar, '/') to it.readText() }
    }

    private fun findRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (true) {
            listOf(
                File(dir, "app/src/main/kotlin/cn/jkp/qingji"),
                File(dir, "src/main/kotlin/cn/jkp/qingji"),
                File(dir, "qingji-android/app/src/main/kotlin/cn/jkp/qingji"),
            ).firstOrNull { it.isDirectory }?.let { return it }
            dir = dir.parentFile ?: error("无法定位主源码目录")
        }
    }

    private fun refs(source: String, pattern: String): List<String> =
        Regex(pattern).findAll(source).map { it.value }.toList()

    private fun assertNoOffenders(rule: String, offenders: List<String>) {
        assertTrue("$rule 违规:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    @Test fun conversationImplementationUsesRoleBasedNames() {
        val names = Regex("""\b[Vv][123](?:[A-Z0-9_]|\b)""")
        val scoped = sources.filterKeys { it.startsWith("agent/") || it.startsWith("data/conversation/") ||
            it.startsWith("ui/chat/") || it.startsWith("domain/interaction/") }
        assertNoOffenders("对话实现以职责命名，格式标记集中管理",scoped.filter { (path,source) ->
            names.containsMatchIn(path) || names.containsMatchIn(source.lineSequence()
                .filterNot { it.trimStart().startsWith("*") || it.startsWith("import ") }.joinToString("\n"))
        }.keys.toList())
    }

    @Test fun domainHasNoOutwardDependencies() {
        val pattern = """cn\.jkp\.qingji\.(data|agent|ui|reminder|MainActivity)\b"""
        assertNoOffenders(
            "domain 不得依赖 data/agent/ui/reminder",
            sources.filterKeys { it.startsWith("domain/") }.flatMap { (path, src) ->
                refs(src, pattern).distinct().map { "$path -> $it" }
            },
        )
    }

    @Test fun dataHasNoAgentUiOrReminderDependencies() {
        val pattern = """cn\.jkp\.qingji\.(agent|ui|reminder|MainActivity)\b|cn\.jkp\.qingji\.data\.task\.TimeProvider\b"""
        val offenders = sources.filterKeys { it.startsWith("data/") }.flatMap { (path, src) ->
            refs(src, pattern).distinct().map { "$path -> $it" }
        }
        assertNoOffenders("data 不得依赖 agent/ui/reminder、MainActivity 或旧 data.task.TimeProvider", offenders)
    }

    @Test fun reminderAndAgentDoNotTouchUiOrMainActivity() {
        val pattern = """cn\.jkp\.qingji\.(ui|MainActivity)\b"""
        val offenders = sources
            .filterKeys { it.startsWith("reminder/") || it.startsWith("agent/") }
            .flatMap { (path, src) -> refs(src, pattern).distinct().map { "$path -> $it" } }
        assertNoOffenders("reminder/agent 不得依赖 ui 或 MainActivity", offenders)
    }

    @Test fun uiNeverTouchesDatabaseDirectly() {
        val pattern = """QingjiDatabase|cn\.jkp\.qingji\.data\.[a-z]+\.[A-Za-z]*Dao\b"""
        val offenders = sources.filterKeys { it.startsWith("ui/") }.flatMap { (path, src) ->
            refs(src, pattern).distinct().map { "$path -> $it" }
        }
        assertNoOffenders("ui 不得直接引用 QingjiDatabase 或 DAO", offenders)
    }

    /** 七个界面功能包（六功能 + 设置）互不导入；跨页跳转走 ui.navigation 与根包路由宿主。 */
    @Test fun featureUiPackagesDoNotImportEachOther() {
        val features = listOf("tasks", "ledger", "ideas", "chat", "mine", "search", "settings")
        val pattern = """cn\.jkp\.qingji\.ui\.(tasks|ledger|ideas|chat|mine|search|settings)\.(?:\*|[A-Za-z][A-Za-z0-9_]*)"""
        val offenders = sources.flatMap { (path, src) ->
            val parts = path.split('/')
            if (parts.size < 3 || parts[0] != "ui" || parts[1] !in features) return@flatMap emptyList()
            val owner = parts[1]
            refs(src, pattern).distinct().filter { ref ->
                ref.removePrefix("cn.jkp.qingji.ui.").substringBefore('.') != owner
            }.map { "$path -> $it" }
        }
        assertNoOffenders("ui 功能包（含 settings）之间不得互相导入", offenders)
    }

    /**
     * data/agent/reminder/domain 禁止项目内部跨包通配符导入：避免依赖面被 `*` 掩盖；
     * Compose/Android/kotlinx 等外部通配符与 `ui/` 不在本条约束内。
     */
    @Test fun corePackagesAvoidProjectWildcardImports() {
        val importRegex = Regex("""^import\s+(cn\.jkp\.qingji\.[A-Za-z0-9_.]+)\.\*\s*$""", RegexOption.MULTILINE)
        val pkgRegex = Regex("""^package\s+([A-Za-z0-9_.]+)""", RegexOption.MULTILINE)
        val offenders = sources.filterKeys { path ->
            path.startsWith("data/") || path.startsWith("agent/") ||
                path.startsWith("reminder/") || path.startsWith("domain/")
        }.flatMap { (path, src) ->
            val pkg = pkgRegex.find(src)?.groupValues?.get(1)
            importRegex.findAll(src).map { it.groupValues[1] }.filter { it != pkg }
                .map { "$path -> import $it.*" }.toList()
        }
        assertNoOffenders("data/agent/reminder/domain 不得使用项目内部跨包通配符导入", offenders)
    }

    /**
     * data 内部跨业务引用只允许显式白名单：
     * - 任意 data 包 -> data.database（库与迁移）与 data.activity（审计事件流水）；
     * - data/database/ 汇总全部实体与 DAO；
     * - data/conversation/BusinessRecords.kt 是对话写事务的唯一跨业务入口（快照、撤销、恢复）。
     */
    @Test fun dataCrossBusinessReferencesStayInWhitelist() {
        val crossRef = """cn\.jkp\.qingji\.data\.(database|task|ledger|idea|activity|search|conversation|settings)\b"""
        val sharedTargets = setOf("database", "activity")
        val allowedFiles = setOf("data/conversation/BusinessRecords.kt")
        val offenders = sources.filterKeys { it.startsWith("data/") }.flatMap { (path, src) ->
            val parts = path.split('/')
            if (parts.size < 3) return@flatMap emptyList()
            val owner = parts[1]
            if (owner == "database" || path in allowedFiles) return@flatMap emptyList()
            refs(src, crossRef).map { it.substringAfter("data.") }.distinct()
                .filter { it != owner && it !in sharedTargets }
                .map { "$path -> data.$it" }
        }
        assertNoOffenders("data 内部跨业务引用超出白名单", offenders)
    }

    @Test fun kotlinFilesStayUnder300Lines() {
        val project = generateSequence(root) { it.parentFile }
            .first { it.resolve("settings.gradle.kts").isFile }
        val offenders = listOf("app", "baselineprofile").flatMap { module ->
            project.resolve("$module/src").walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .mapNotNull { file ->
                    val count = file.useLines { it.count() }
                    if (count < 300) null else "${file.relativeTo(project)} ($count)"
                }.toList()
        }
        assertNoOffenders("Kotlin 文件必须少于 300 行", offenders)
    }

    @Test fun timeProviderLivesInDomainTime() {
        assertTrue(File(root, "domain/time/TimeProvider.kt").isFile)
        assertFalse(File(root, "data/task/TimeProvider.kt").exists())
    }

    @Test fun designSystemHasNoBusinessDependencies() {
        val pattern = """cn\.jkp\.qingji\.(data|agent|reminder|ui\.(feature|packs|pack|tasks|ledger|ideas|chat|mine|search|settings))\b"""
        val offenders = sources.filterKeys { it.startsWith("ui/designsystem/") }.flatMap { (path, src) ->
            refs(src, pattern).distinct().map { "$path -> $it" }
        }
        assertNoOffenders("ui/designsystem 不得依赖业务层、功能页或具体 UI 包", offenders)
    }

    @Test fun headlessAndFeaturesDoNotDependOnPacksOrScreens() {
        val pattern = """cn\.jkp\.qingji\.ui\.(packs|tasks|ledger|ideas|chat|mine|search|settings)\b"""
        val offenders = sources.filterKeys {
            it.startsWith("ui/headless/") || it.startsWith("ui/feature/")
        }.flatMap { (path, src) ->
            refs(src, pattern).distinct().map { "$path -> $it" }
        }
        assertNoOffenders("ui/headless 与 ui/feature 不得依赖具体 UI 包或页面包", offenders)
    }

    @Test fun uiPacksAreMutuallyIsolated() {
        val packRef = """cn\.jkp\.qingji\.ui\.packs\.([a-z0-9_]+)\b"""
        val packRegex = Regex(packRef)
        val offenders = sources.flatMap { (path, src) ->
            if (path.startsWith("ui/packs/")) {
                val owner = path.removePrefix("ui/packs/").substringBefore('/')
                packRegex.findAll(src).map { it.groupValues[1] }.distinct()
                    .filter { it != owner }.map { "$path -> ui.packs.$it" }.toList()
            } else if (path.startsWith("ui/")) {
                packRegex.findAll(src).map { it.groupValues[1] }.distinct()
                    .map { "$path -> ui.packs.$it" }.toList()
            } else emptyList()
        }
        assertNoOffenders("UI 包之间不得互导，且共享 ui 层不得反向依赖任何 UI 包", offenders)
    }

    @Test fun noRawHexColorsOutsideThemePalettes() {
        val offenders = sources.filterKeys { path ->
            path.startsWith("ui/") &&
                path != "ui/designsystem/classic/ClassicThemeSpec.kt" &&
                path != "ui/designsystem/tokens/ChartPalette.kt" &&
                !(path.startsWith("ui/packs/") && path.endsWith("Palette.kt"))
        }.flatMap { (path, src) ->
            if (src.contains("Color(0x")) listOf(path) else emptyList()
        }
        assertNoOffenders("除主题色板文件外，ui 目录禁止硬编码 Color(0x...)", offenders)
    }
}
