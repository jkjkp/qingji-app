package cn.jkp.qingji.data.conversation.session

import android.os.StatFs
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.withTransaction
import cn.jkp.qingji.data.conversation.AgentConversationEntity
import cn.jkp.qingji.data.conversation.freezeBatch
import cn.jkp.qingji.data.database.QingjiDatabase
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

internal val lastSessionKey = stringPreferencesKey("last_chat_uuid")
internal val legacyChatKey = longPreferencesKey("last_chat_id")
internal val transferDone = booleanPreferencesKey("session_migration_done")
private val shrinkPending = booleanPreferencesKey("session_vacuum_pending")

internal fun File.durableReplace(text: String) {
    val temp = File(parentFile, "$name.tmp")
    FileOutputStream(temp).use { it.write(text.toByteArray()); it.fd.sync() }
    Files.move(temp.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    syncDirectory(parentFile!!)
}

internal fun File.sha256(): String {
    val sha = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(32768)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            sha.update(buffer, 0, n)
        }
    }
    return sha.digest().hex()
}

/** 只在初始化独占期执行。清空旧表前必须能仅凭磁盘清单完成剩余步骤。 */
internal class SessionTransfer(
    private val db: QingjiDatabase,
    private val files: SessionFileStore,
    private val settings: DataStore<Preferences>,
    // 迁移逐个写入临时文件，只计当前可写空间，不依赖系统回收其他应用的缓存。
    private val usableBytes: (File) -> Long = { StatFs(it.absolutePath).availableBytes },
    private val report: (String) -> Unit,
) {
    private val legacy = db.legacySessions()
    private val manifest = File(files.directory.parentFile, "session-transfer.json")
    private val staging = SessionFileStore(File(files.directory.parentFile, "session-transfer"))

    suspend fun run() {
        val prefs = settings.data.first()
        val old = legacy.conversations()
        if (prefs[transferDone] == true) {
            check(old.isEmpty() && !legacy.orphaned()) { "迁移状态与旧会话冲突" }
            if (manifest.isFile) cleanup()
            shrink()
            return
        }
        check(!legacy.orphaned()) { "存在未关联到会话的旧数据，已停止搬迁" }
        if (files.directory.mkdirs()) syncDirectory(files.directory.parentFile!!)
        val list = files.directory.listFiles() ?: throw IOException("无法读取会话目录")
        if (!manifest.exists() && old.isEmpty()) {
            check(list.none { it.extension == "jsonl" } || prefs[legacyChatKey] == null) { "缺少旧会话映射" }
            settings.edit { it.remove(legacyChatKey); it[transferDone] = true }
            return
        }
        val plan = if (manifest.isFile) JSONObject(manifest.readText()) else {
            check(list.none { it.extension == "jsonl" }) { "会话文件与旧库同时存在，缺少迁移清单" }
            val ids = JSONObject()
            old.forEach { ids.put(it.id.toString(), UUID.randomUUID().toString()) }
            JSONObject().put("ids", ids).put("verified", false).put("hashes", JSONObject())
                .also { manifest.durableReplace(it.toString()) }
        }
        val ids = plan.getJSONObject("ids")
        val mapping = ids.keys().asSequence().associate { it.toLong() to sessionUuid(ids.getString(it)) }
        check(mapping.isNotEmpty() && mapping.values.toSet().size == mapping.size)
        val known = mapping.values.toSet()
        check(list.none { it.extension == "jsonl" && it.nameWithoutExtension !in known }) { "发现清单外的会话文件" }
        val hashes = plan.getJSONObject("hashes")
        if (old.isNotEmpty()) {
            check(mapping.keys == old.map { it.id }.toSet()) { "旧库与迁移清单不一致" }
            for (row in old) {
                val id = mapping.getValue(row.id)
                val published = files.file(id)
                if (!published.exists()) {
                    val temp = staging.file(id)
                    Files.deleteIfExists(temp.toPath())
                    if (usableBytes(files.directory) < legacy.estimatedMessageBytes(row.id) + 4096L)
                        throw IOException("搬迁会话的可用空间不足")
                    copy(row, id)
                    verify(row, staging.read(id))
                    hashes.put(id, temp.sha256())
                    manifest.durableReplace(plan.toString())
                    Files.move(temp.toPath(), published.toPath(), StandardCopyOption.ATOMIC_MOVE)
                    syncDirectory(files.directory)
                }
                check(published.sha256() == hashes.getString(id)) { "会话文件校验失败" }
                val state = files.read(id)
                verify(row, state)
                db.sessionIndex().put(state.index())
            }
            plan.put("verified", true)
            manifest.durableReplace(plan.toString())
        }
        check(plan.getBoolean("verified"))
        val selected = prefs[legacyChatKey]?.let(mapping::get)
        settings.edit {
            if (selected == null) it.remove(lastSessionKey) else it[lastSessionKey] = selected
        }
        // 包括“清旧表已提交但 DataStore 尚未写标记”的重启路径。
        for (id in mapping.values) {
            check(files.file(id).sha256() == hashes.getString(id)) { "迁移文件缺失或内容变化" }
            db.sessionIndex().put(files.read(id).index())
        }
        if (old.isNotEmpty()) db.withTransaction {
            check(legacy.conversations() == old && !legacy.orphaned())
            legacy.clearInteractions()
            legacy.clearProposals()
            legacy.clearMessages()
            legacy.clearTurns()
            legacy.clearConversations()
        }
        settings.edit {
            it.remove(legacyChatKey)
            it[transferDone] = true
            it[shrinkPending] = true
        }
        cleanup()
        shrink()
    }

    private suspend fun copy(row: AgentConversationEntity, id: String) {
        val state = SessionState(id, row.createTime)
        val tx = SessionTransaction(state)
        tx.record(Rename(row.title, row.updateTime))
        tx.record(Touch(row.lastActiveTime, row.updateTime))
        legacy.turns(row.id).forEach { tx.record(it.migrate(id)) }
        legacy.proposals(row.id).forEach { tx.record(it.migrate(id)) }
        legacy.interactions(row.id).forEach { tx.record(it.migrate(id)) }
        // 旧版决定已保存但业务事务尚未提交的情况；已完成项绝不重新执行。
        for (item in state.interactions.values) {
            if (item.executionStatus !in setOf("queued", "running") || item.decisionStatus != "confirmed") continue
            val batch = item.batchId ?: continue
            val selection = JSONObject(requireNotNull(item.response)).getJSONArray("selected")
            val selected = (0 until selection.length()).map { selection.getLong(it) }.toSet()
            if (selected.isNotEmpty() && state.proposals.values.any { it.batchId == batch && it.status == "placed" })
                tx.freezeBatch(batch, selected, item.answeredTime ?: item.updatedTime)
        }
        if (staging.directory.mkdirs()) syncDirectory(staging.directory.parentFile!!)
        FileOutputStream(staging.file(id)).use { stream ->
            val writer = SessionWriter(stream.buffered())
            writer.header(state)
            tx.events.forEach(writer::append)
            var seq = 0L
            while (true) {
                val page = legacy.messages(row.id, seq)
                if (page.isEmpty()) break
                page.forEach { writer.append(it.migrate(id)) }
                seq = page.last().seq
            }
            writer.finish()
            stream.fd.sync()
        }
    }

    private suspend fun verify(row: AgentConversationEntity, state: SessionState) {
        check(state.title == row.title && state.createdAt == row.createTime &&
            state.lastActiveTime == row.lastActiveTime && state.updatedAt == row.updateTime)
        check(legacy.turns(row.id).map { it.migrate(state.id) } == state.turns.values.toList())
        check(legacy.proposals(row.id).map { it.migrate(state.id) } == state.proposals.values.toList())
        check(legacy.interactions(row.id).map { it.migrate(state.id) } == state.interactions.values.toList())
        var seq = 0L
        var count = 0
        while (true) {
            val page = legacy.messages(row.id, seq)
            if (page.isEmpty()) break
            val saved = state.bodies.read(page.map { state.messages.getValue(it.id) })
            check(page.map { it.migrate(state.id) } == saved)
            count += page.size
            seq = page.last().seq
        }
        check(seq == state.lastSeq && count == state.messages.size)
    }

    private fun cleanup() {
        Files.deleteIfExists(manifest.toPath())
        if (staging.directory.exists()) check(staging.directory.deleteRecursively())
        syncDirectory(manifest.parentFile!!)
    }

    private suspend fun shrink() {
        if (settings.data.first()[shrinkPending] != true) return
        try {
            db.openHelper.writableDatabase.execSQL("VACUUM")
            settings.edit { it.remove(shrinkPending) }
        } catch (_: android.database.SQLException) {
            report("对话已迁移，数据库空间将在下次启动时重新回收")
        }
    }
}
