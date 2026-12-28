package cn.jkp.qingji.data.conversation.session

import org.json.JSONObject
import java.io.OutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

internal fun syncDirectory(dir: File) {
    FileChannel.open(dir.toPath()).use { it.force(true) }
}

internal data class SessionTail(val size: Long, val txId: String?)

/** 调用方持有会话锁。所有文件名仅由已校验的 UUID 生成。 */
internal class SessionFileStore(
    val directory: File,
    private val sync: (RandomAccessFile) -> Unit = { it.fd.sync() },
    private val syncDir: (File) -> Unit = ::syncDirectory,
) {
    fun file(id: String) = File(directory, sessionUuid(id) + ".jsonl")

    fun read(id: String): SessionState = file(id).inputStream().use { SessionReplay.read(id, it, file(id)) }

    fun tail(id: String): SessionTail = RandomAccessFile(file(id), "r").use { input ->
        val length = input.length()
        // commit 是固定大小的短行。尾部不完整或不是提交行时转入完整回放。
        val bytes = ByteArray(minOf(length, 512L).toInt())
        input.seek(length - bytes.size)
        input.readFully(bytes)
        val line = String(bytes, Charsets.UTF_8)
        val tx = if (line.endsWith('\n')) runCatching {
            val json = JSONObject(line.dropLast(1).substringAfterLast('\n'))
            if (json.getString("t") == "commit") sessionUuid(json.getString("txId")) else null
        }.getOrNull() else null
        SessionTail(length, tx)
    }

    fun commit(transaction: SessionTransaction, txId: String = UUID.randomUUID().toString()) {
        val state = transaction.state
        state.validate(transaction.events)
        require(sessionUuid(txId) !in state.commits)
        val create = state.offset == 0L
        val target = file(state.id)
        if (create) {
            if (directory.mkdirs()) syncDir(directory.parentFile!!)
            check(!target.exists()) { "会话已存在" }
        } else check(target.isFile) { "会话已删除" }
        val output = if (create) File.createTempFile(state.id, ".creating", directory) else target
        val writer: SessionWriter
        val hash: String
        try {
            RandomAccessFile(output, "rw").use { file ->
                check(file.length() >= state.offset) { "会话文件已缩短" }
                if (file.length() != state.offset) {
                    file.setLength(state.offset)
                    sync(file)
                }
                file.seek(state.offset)
                val sink = object : OutputStream() {
                    override fun write(b: Int) = file.write(b)
                    override fun write(b: ByteArray, off: Int, len: Int) = file.write(b, off, len)
                }
                writer = SessionWriter(sink.buffered(), txId)
                if (create) writer.header(state)
                for (event in transaction.events) {
                    val start = writer.size
                    writer.append(event)
                    if (event is SessionMessage) {
                        state.messages[event.id] = state.bodies.remember(target, state.messages.getValue(event.id),
                            state.offset + start, (writer.size - start).toInt())
                    }
                }
                hash = writer.finish()
                sync(file)
            }
            if (create) {
                Files.move(output.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                syncDir(directory)
            }
        } finally {
            if (create && output.exists()) Files.delete(output.toPath())
        }
        state.offset += writer.size
        state.commits[txId] = hash
        state.lastTxId = txId
    }

    /** 同步结果未知时，先重新同步再回放核实；调用方不得盲目重复操作。 */
    fun verify(id: String): SessionState {
        val target = file(id)
        check(target.isFile) { "会话文件未创建" }
        RandomAccessFile(target, "rw").use { sync(it) }
        syncDir(directory)
        return read(id)
    }
}
