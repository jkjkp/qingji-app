package cn.jkp.qingji.data.conversation.session

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.UUID

class SessionStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val id = UUID.randomUUID().toString()
    private val files by lazy { SessionFileStore(temp.newFolder()) }
    private val store by lazy { SessionStore(files) }
    private val turn = SessionTurn(1, id, "running", model = "m", endpoint = "e", createTime = 1, updateTime = 1)
    private fun message(text: String, kind: String = "message") = SessionMessage(
        conversationId = id, turnId = 1, seq = 0, role = "user", kind = kind, status = "complete",
        content = text, createTime = 1, updateTime = 1,
    )
    @Test fun boundedWindowsSlideBothWaysAndReadWidgetCandidatesFromDisk() = runBlocking {
        store.create(1, id) {
            insert(turn)
            repeat(1200) { i ->
                val text = if (i == 1199) """说明 {"type":"choice"}""" else "文".repeat(200)
                insert(message(text).copy(role = "assistant"))
            }
        }
        val state = files.read(id)
        assertEquals(listOf(1200L), state.unregisteredWidgets().map { it.id }.toList())
        val window = ChatWindow()
        for (skip in listOf(0, 40, 80, 799, 800, 760, 0)) {
            val slice = window.read(state, 401, skip)
            assertEquals(state.historyRange(maxOf(0, 1200 - skip - 401), 1200 - skip), slice.messages)
        }
    }

    private suspend fun seed() = store.create(1, id) {
        record(Rename("标题", 1))
        insert(turn)
        insert(message("第一行\n🌱"))
    }

    @Test fun onlyDeferredCapturesMayShareTheSessionWithAnActiveTurn() = runBlocking {
        seed()
        val first = turn.copy(status = "waiting_user", params = """{"capture":11}""", lastError = "网络不可用")
        val second = first.copy(id = 2, params = """{"capture":12}""")
        store.write(id) {
            record(first)
            record(second)
            insert(message("第二条").copy(turnId = second.id))
        }
        assertEquals(first.id, files.read(id).index().pendingTurn)
        store.write(id) { record(second.copy(lastError = null)) }
        assertEquals(second.id, files.read(id).index().pendingTurn)
        for (invalid in listOf(turn, first.copy(lastError = null), first.copy(params = "{}"),
            first.copy(roundCount = 1))) {
            val failure = runCatching { store.write(id) { record(invalid) } }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
        }
        store.write(id) { record(second.copy(status = "terminal")) }
        assertEquals(first.id, files.read(id).index().pendingTurn)
    }

    @Test fun resumeOwnerAndActiveTurnAreCheckedAcrossUpdates() {
        val state = SessionState(id, 1)
        val tx = SessionTransaction(state)
        val original = tx.insert(message("原文"))
        val resumed = turn.copy(resumeMessageId = original)
        tx.record(resumed)
        tx.record(resumed.copy(roundCount = 1))
        assertThrows(IllegalArgumentException::class.java) { tx.record(resumed.copy(id = 2)) }
        // 同一事务内允许先放入新回合再结束旧回合。
        tx.record(turn.copy(id = 2))
        assertThrows(IllegalArgumentException::class.java) { state.validate(tx.events) }
        tx.record(resumed.copy(status = "terminal"))
        state.validate(tx.events)
        assertEquals(2L, state.activeTurn?.id)
    }

    @Test fun windowReusesBodiesAndInvalidatesOnReplayOrCompaction() = runBlocking {
        seed()
        store.write(id) {
            insert(message("x".repeat(530000)))
            insert(message("摘要", "summary"))
            insert(message("末尾"))
        }
        val window = ChatWindow()
        val first = store.read(id) { window.read(it, 1) }
        assertEquals(1, first.summaries)
        store.write(id) { record(turn.copy(roundCount = 1)) }
        val updated = store.read(id) { window.read(it, 1) }
        assertSame(first.messages, updated.messages)
        assertEquals(1, updated.turn?.roundCount)
        store.write(id) { insert(message("追加")) }
        val larger = store.read(id) { window.read(it, 3) }
        assertSame(first.messages.single(), larger.messages[1])
        assertEquals(listOf(5L, 4L, 2L), larger.messages.map { it.id })
        store.write(id) { record(Compact(4)) }
        assertTrue(store.read(id) { window.read(it, 3).messages.last().isCompacted })
        assertEquals(files.read(id).recent(4), window.read(files.read(id), 4).messages)
    }

    @Test fun windowTracksWidgetAndCardRevisionsWithoutReopeningBodies() = runBlocking {
        seed()
        val window = ChatWindow()
        val first = store.read(id) { window.read(it, 40) }
        val card = SessionProposal(1, id, 1, "key", "propose_task", "task", null, "{}", "placed",
            batchId = "batch", createTime = 1, updateTime = 1)
        val widget = SessionInteraction(1, id, 1, 1, "p0", "proposal", true, "pending", "none",
            definition = "{}", createdTime = 1, updatedTime = 1)
        store.write(id) { insert(card); insert(widget) }
        val offered = store.read(id) { window.read(it, 40) }
        assertSame(first.messages, offered.messages)
        assertEquals(card, offered.cards.single())
        assertEquals(widget, offered.interactions.single())
        store.write(id) {
            record(card.copy(status = "cancelled"))
            record(widget.copy(revision = 2, decisionStatus = "cancelled"))
        }
        val closed = store.read(id) { window.read(it, 40) }
        assertTrue(closed.cards.isEmpty())
        assertEquals(2, closed.interactions.single().revision)
        assertSame(first.messages, closed.messages)
        store.trimCache()
        val replayed = store.read(id) { window.read(it, 40) }
        assertEquals(closed, replayed)
        assertNotSame(closed.messages, replayed.messages)
    }

    @Test fun roundTripAllEventsAndPreserveKeys() = runBlocking {
        seed()
        val request = UUID.randomUUID().toString()
        val operation = UUID.randomUUID().toString()
        val proposal = SessionProposal(1, id, 1, request, "propose_entry", "entry", null, "{}", "placed",
            batchId = "batch", createTime = 1, updateTime = 1)
        val interaction = SessionInteraction(1, id, 1, 1, "p0", "proposal", true, "confirmed", "queued",
            definition = "{}", responseKey = "response", createdTime = 1, updatedTime = 1)
        store.write(id) {
            insert(proposal)
            insert(interaction)
            record(IntentEvent(operation, "confirm", 1, "{}", 2))
            insert(message("回复").copy(actionKey = "action", interactionId = 1, replyToMessageId = 1))
            insert(message("旧摘要", "summary"))
            record(Compact(1))
            insert(message("新摘要", "summary"))
        }
        val loaded = files.read(id)
        assertEquals("第一行\n🌱", loaded.messages.getValue(1).content)
        assertEquals(operation, loaded.pending?.operationId)
        assertEquals(proposal, loaded.proposals[1])
        assertEquals(interaction, loaded.interactions[1])
        assertEquals(listOf(true, false, true, false), loaded.messages.values.map { it.isCompacted })
        val restarted = SessionStore(files)
        restarted.write(id) {
            record(Settled(operation, "done", 3))
            record(proposal.copy(status = "done", targetId = 42))
            record(interaction.copy(executionStatus = "succeeded"))
            record(Touch(3, 3))
            record(Rename("新标题", 5))
        }
        val done = files.read(id)
        assertNull(done.pending)
        assertEquals("新标题", done.title)
        assertEquals(3L, done.lastActiveTime)
        assertEquals(5L, done.updatedAt)
        assertEquals(42L, done.proposals[1]?.targetId)
        assertEquals("succeeded", done.interactions[1]?.executionStatus)
        val size = files.file(id).length()
        for (invalid in listOf<SessionEvent>(
            proposal.copy(id = 2), interaction.copy(id = 2, blockId = "p1"),
            interaction.copy(id = 2, responseKey = null),
            message("重复").copy(id = 5, seq = 5, actionKey = "action"),
            message("失效引用").copy(id = 5, seq = 5, replyToMessageId = 999),
            IntentEvent(operation, "confirm", 1, "{}", 4),
        )) {
            assertTrue(runCatching { restarted.write(id) { record(invalid) } }.isFailure)
            assertEquals(size, files.file(id).length())
        }
    }

    @Test fun everyByteCutRollsBackTheWholeDisplayAndTerminalPair() = runBlocking {
        seed()
        val file = files.file(id)
        val prefix = file.length().toInt()
        store.write(id) {
            insert(message("中文🌱", "display").copy(role = "assistant", payload = "{}"))
            record(turn.copy(status = "terminal"))
        }
        val bytes = file.readBytes()
        for (cut in prefix until bytes.size) {
            val state = SessionReplay.read(id, bytes.inputStream(0, cut))
            assertEquals(1L, state.lastSeq)
            assertEquals(prefix.toLong(), state.offset)
            assertEquals("running", state.turns.getValue(1).status)
        }
        assertEquals("terminal", files.read(id).turns.getValue(1).status)
        file.writeBytes(bytes.copyOf(bytes.size - 1))
        SessionStore(files).write(id) { insert(message("替换")) }
        val fixed = files.read(id)
        assertEquals("替换", fixed.messages.getValue(2).content)
        assertEquals("running", fixed.turns.getValue(1).status)
        assertEquals(file.length(), fixed.offset)
    }

    @Test fun invalidHeaderCorruptionAndDuplicateCommit() = runBlocking {
        seed()
        val file = files.file(id)
        val text = file.readText()
        val header = text.substringBefore('\n') + "\n"
        val group = text.substringAfter('\n')
        for (invalid in listOf("", header, text.replace(id, UUID.randomUUID().toString()),
            text.replace("\"v\":1", "\"v\":9"), text.replace("标题", "变更"), header + "oops\n" + group)) {
            file.writeText(invalid)
            assertThrows(SessionDamage::class.java) { files.read(id) }
            assertEquals(invalid, file.readText())
        }
        file.writeText(text + group)
        assertEquals(1, files.read(id).messages.size)
        assertEquals(file.length(), files.read(id).offset)
        assertThrows(IllegalArgumentException::class.java) { files.file("../bad") }
        Unit
    }

    @Test fun failedSyncDoesNotPublishOrRepeat() = runBlocking {
        seed()
        var fail = true
        val faulty = SessionFileStore(files.directory, sync = {
            if (fail) throw IOException("sync")
            it.fd.sync()
        })
        val isolated = SessionStore(faulty)
        assertTrue(runCatching { isolated.write(id) { insert(message("待核实")) } }.isFailure)
        assertEquals(0L, isolated.version(id).value)
        assertTrue(runCatching { isolated.read(id) { it.lastSeq } }.isFailure)
        fail = false
        assertEquals(2L, isolated.read(id) { it.lastSeq })
        assertEquals(1L, isolated.version(id).value)
    }

    @Test fun concurrentAppendAndExclusiveClear() = runBlocking {
        seed()
        coroutineScope {
            repeat(40) { index -> launch(Dispatchers.Default) { store.write(id) { insert(message("消息$index")) } } }
        }
        val state = files.read(id)
        assertEquals((1L..41L).toList(), state.messages.keys.toList())
        assertEquals((1L..41L).toList(), state.messages.values.map { it.seq })
        assertEquals(state.lastTxId, files.tail(id).txId)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val writer = launch {
            store.locked(id) {
                entered.complete(Unit)
                release.await()
                write { record(Rename("完成", 3)) }
            }
        }
        entered.await()
        val clear = async { store.exclusive {
            assertEquals("完成", files.read(id).title)
            assertTrue(files.file(id).delete())
        } }
        release.complete(Unit)
        writer.join()
        clear.await()
        assertTrue(runCatching { store.write(id) { insert(message("过期")) } }.isFailure)
        assertFalse(files.file(id).exists())
    }

    @Test fun largeBodyOffsetsPreservePreviewAndLaterCompaction() = runBlocking {
        seed()
        val large = "笔记🌱".repeat(80000)
        store.write(id) {
            insert(message(large).copy(payload = "原始数据"))
            record(Compact(2))
        }
        fun verify(state: SessionState) {
            assertNull(state.messages.getValue(2).content)
            val row = state.recent(1).single()
            assertEquals(large, row.content)
            assertEquals(large, state.preview)
            assertTrue(row.isCompacted)
            assertEquals("原始数据", row.payload)
        }
        store.read(id, ::verify)
        verify(files.read(id))
    }
}
