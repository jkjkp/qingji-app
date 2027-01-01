package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.conversation.QuestionDefinition
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 直接检查传给模型的参数结构，使用真实编号验证一组合法操作，不依赖提示措辞。 */
class TaskContractTest : ConversationLoopFixture() {
    private val date = "2026-12-27"
    private val compact = JSONObject(config()).put("max", 8192).toString()
    private fun JSONArray.params(name: String): JSONObject =
        List(length()) { getJSONObject(it).getJSONObject("function") }
            .single { it.getString("name") == name }.getJSONObject("parameters")
    private fun JSONObject.prop(name: String): JSONObject = getJSONObject("properties").getJSONObject(name)
    private fun JSONArray.strings() = List(length()) { getString(it) }.toSet()
    private fun JSONArray.patchItem() = params("update_proposal").prop("changes").getJSONObject("items")

    private suspend fun badDeadline() = posted(input("明天下午三点后去拿拍子。"),
        task("拿拍子", "dueDate" to date, "dueTime" to "15:30"))

    private suspend fun correct(p: SessionTurn, t: SessionTurn): Pair<JSONArray, JSONArray> {
        val owner = card(p)
        val item = JSONObject().put("proposalId", rows(p).single().id)
            .put("set", JSONObject().put("startDate", date).put("startTime", "15:00"))
            .put("clear", JSONArray(listOf("dueDate", "dueTime")))
            .put("fieldOrigins", origins(source(t), "dueDate", "dueTime"))
        val update = call("update_proposal", "interactionId" to owner.id, "revision" to owner.revision,
            "changes" to JSONArray().put(item))
        lateinit var definitions: JSONArray
        lateinit var request: JSONArray
        respond(t, calls(update)) { _, history, actual -> definitions = actual; request = history }
        val after = fields(p)
        assertEquals(owner.messageId, card(p).messageId)
        assertEquals(owner.revision + 1, card(p).revision)
        assertEquals(date, after.getString("startDate"))
        assertEquals("15:00", after.getString("startTime"))
        assertTrue(after.optString("dueDate").isBlank() && after.optString("dueTime").isBlank())
        assertTrue(taskList().isEmpty())
        return definitions to request
    }

    @Test fun oneAtomicPatchCanSetNewFieldsAndClearDifferentOldOnes() = scenario {
        val p = badDeadline()
        val (definitions, history) = correct(p, input("？", p.conversationId))
        val original = metadata(history).getJSONArray("recentSubjects").getJSONObject(0).getJSONObject("fields")
        assertTrue(original.optString("startTime").isEmpty())
        assertEquals("15:30", original.getString("dueTime"))
        val item = definitions.patchItem()
        assertEquals(setOf("proposalId"), item.getJSONArray("required").strings())
        val set = item.prop("set")
        for (key in listOf("startDate", "startTime", "dueDate", "dueTime")) {
            assertEquals("string", set.prop(key).getString("type"))
        }
        assertEquals("object", set.prop("reminderPlan").getString("type"))
        assertEquals("boolean", set.prop("startReminder").getString("type"))
        val clear = item.prop("clear").getJSONObject("items").getJSONArray("enum").strings()
        assertTrue(clear.containsAll(listOf("dueDate", "dueTime", "startDate", "startTime")))
        assertFalse(clear.contains("revision"))
        // 至少一个非空改动，两个分支可同时满足。oneOf 会把上面已经通过真实事务的请求拒掉。
        val choices = item.getJSONArray("anyOf")
        val required = List(choices.length()) { choices.getJSONObject(it).getJSONArray("required").strings() }
        assertEquals(setOf(setOf("set"), setOf("clear")), required.toSet())
        assertFalse(item.has("oneOf"))
    }

    /** 仅判断来源对象中 required、enum 和条件分支，避免依赖 JSON 键排序或说明文字。 */
    private fun JSONObject.acceptsOrigin(value: JSONObject): Boolean {
        if (optJSONArray("required")?.strings()?.any { !value.has(it) } == true) return false
        val allowed = optJSONObject("properties")?.optJSONObject("source")?.optJSONArray("enum")?.strings()
        if (allowed != null && value.has("source") && value.getString("source") !in allowed) return false
        val any = optJSONArray("anyOf") ?: return true
        return (0 until any.length()).any { any.getJSONObject(it).acceptsOrigin(value) }
    }

    private fun checkOrigins(schema: JSONObject) {
        val fact = schema.prop("fieldOrigins").getJSONObject("additionalProperties")
        assertEquals("integer", fact.prop("messageId").getString("type"))
        assertFalse(fact.acceptsOrigin(JSONObject()))
        for (source in listOf("user", "context")) {
            val origin = JSONObject().put("source", source)
            assertFalse(source, fact.acceptsOrigin(origin))
            assertTrue(fact.acceptsOrigin(origin.put("messageId", 1)))
        }
        assertTrue(fact.acceptsOrigin(JSONObject().put("source", "model")))
    }

    @Test fun userAndContextOriginsRequireMessageIdentityOnCreationAndCorrection() = scenario {
        val p = badDeadline()
        val (definitions, _) = correct(p, input("去掉截止，三点开始", p.conversationId))
        checkOrigins(definitions.params("propose_task"))
        checkOrigins(definitions.patchItem())
    }

    @Test fun compactCorrectionRetainsTypedOriginsNewFieldsAndVisibleSource() = scenario {
        val p = badDeadline()
        val t = input("？", p.conversationId, compact)
        val (definitions, history) = correct(p, t)
        val prompt = AgentPrompt.system(t, listOf("餐饮", "交通"), null)
        assertTrue("tool cost " + estimate(definitions.toString()), fitsContextWindow(t, prompt, history, definitions))
        assertTrue(history.toString().contains("明天下午三点后去拿拍子"))
        val subjects = metadata(history).getJSONArray("recentSubjects")
        assertEquals(rows(p).single().id, subjects.getJSONObject(0).getLong("proposalId"))
        val patch = definitions.patchItem()
        assertEquals("string", patch.prop("set").prop("startTime").getString("type"))
        assertTrue("dueTime" in patch.prop("clear").getJSONObject("items").getJSONArray("enum").strings())
        checkOrigins(patch)
        checkOrigins(definitions.params("propose_task"))
        val point = definitions.params("propose_task").prop("reminderPlan").prop("items").getJSONObject("items")
        assertTrue("fixed" in point.prop("anchor").getJSONArray("enum").strings())
        assertEquals("string", point.prop("at").getString("type"))
    }

    private val clearSource = "clearSourceMessageId"
    private fun checkClearSources(definitions: JSONArray, expected: Set<Long>) {
        val item = definitions.patchItem()
        assertFalse(clearSource in item.getJSONArray("required").strings())
        val field = item.prop(clearSource)
        assertEquals("integer", field.getString("type"))
        val ids = field.getJSONArray("enum")
        assertEquals(expected.size, ids.length())
        assertEquals(expected, List(ids.length()) {
            assertTrue(ids.get(it) is Int || ids.get(it) is Long)
            ids.getLong(it)
        }.toSet())
    }

    private suspend fun correctionItem(p: SessionTurn, sourceId: Long) =
        JSONObject().put("proposalId", rows(p).single().id)
            .put("set", JSONObject().put("startDate", date).put("startTime", "15:00"))
            .put("clear", JSONArray(listOf("dueDate", "dueTime"))).put(clearSource, sourceId)

    private suspend fun correctionCall(p: SessionTurn, item: JSONObject) = calls(call("update_proposal",
        "interactionId" to card(p).id, "revision" to card(p).revision, "changes" to JSONArray().put(item)))

    private suspend fun checkSavedOrigins(p: SessionTurn, clearedBy: Long, setBy: Long? = null) {
        val facts = JSONObject(rows(p).single().payload).getJSONObject("fieldOrigins")
        for (key in listOf("dueDate", "dueTime")) {
            val fact = facts.getJSONObject(key)
            assertEquals("user", fact.getString("source"))
            assertEquals("clear", fact.getString("operation"))
            assertEquals(clearedBy, fact.getLong("messageId"))
            assertTrue(fields(p).optString(key).isBlank())
        }
        for (key in listOf("startDate", "startTime")) {
            val fact = facts.getJSONObject(key)
            assertEquals(if (setBy == null) "model" else "user", fact.getString("source"))
            assertEquals("set", fact.getString("operation"))
            if (setBy != null) assertEquals(setBy, fact.getLong("messageId"))
        }
        assertEquals(date, fields(p).getString("startDate"))
        assertEquals("15:00", fields(p).getString("startTime"))
        assertTrue(taskList().isEmpty())
    }

    @Test fun compactClearShortcutReachesTaskReviewAndOnlyAttributesRemovedFields() = scenario {
        val p = badDeadline()
        val owner = card(p)
        val t = input("？", p.conversationId, compact)
        val id = source(t)
        val action = correctionCall(p, correctionItem(p, id))
        var plans = 0
        var reviews = 0
        val main = Model { _, history, definitions ->
            assertEquals(1, ++plans)
            checkClearSources(definitions, setOf(id))
            assertTrue(history.toString().contains("明天下午三点后去拿拍子"))
            action
        }
        val reviewer = Model { _, history, available ->
            assertEquals(0, available.length())
            val packet = JSONObject(history.getJSONObject(1).getString("content"))
            val view = packet.getJSONArray("taskProjection").getJSONObject(0)
            assertEquals(owner.id, view.getLong("interactionId"))
            assertEquals("15:30", view.getJSONObject("before").getString("dueTime"))
            val after = view.getJSONObject("after")
            assertFalse(after.has("dueDate") || after.has("dueTime"))
            assertEquals(date, after.getString("startDate"))
            assertEquals("15:00", after.getString("startTime"))
            reviews++
            say("""{"result":"supported"}""")
        }
        TurnLoop(turns, tools, main, writes, clock, answerReview = reviewer).run(t.conversationId, t.id)
        db.sessions.store.trimCache()
        assertEquals(1, plans)
        assertEquals(1, reviews)
        assertEquals(owner.messageId, card(p).messageId)
        assertEquals(owner.revision + 1, card(p).revision)
        assertTrue(rows(t).isEmpty())
        checkSavedOrigins(p, id)
    }

    @Test fun mergedClearShortcutKeepsSeparateExplicitSetSourceAndExcludesPriorTurns() = scenario {
        val p = badDeadline()
        val first = source(input("去掉截止。", p.conversationId))
        val t = input("明天下午三点开始。", p.conversationId)
        val second = source(t)
        val item = correctionItem(p, first).put("fieldOrigins", origins(second, "startDate", "startTime"))
        respond(t, correctionCall(p, item)) { _, _, definitions ->
            checkClearSources(definitions, setOf(first, second))
        }
        db.sessions.store.trimCache()
        checkSavedOrigins(p, first, second)
    }

    private suspend fun rejectShortcut(p: SessionTurn, t: SessionTurn, item: JSONObject) {
        val owner = card(p)
        val before = rows(p)
        respond(t, correctionCall(p, item), say("没有修改。")) { n, history, _ ->
            if (n == 1) assertTrue(lastResult(history).has("error"))
        }
        db.sessions.store.trimCache()
        assertEquals(owner, card(p))
        assertEquals(before, rows(p))
        assertTrue(rows(t).isEmpty())
        assertTrue(taskList().isEmpty())
    }

    @Test fun oldVisibleUserMessageCannotAuthorizeCurrentClear() = scenario {
        val p = badDeadline()
        rejectShortcut(p, input("？", p.conversationId), correctionItem(p, source(p)))
    }

    @Test fun shortcutCannotSupplyEvidenceForASetOnlyPatch() = scenario {
        val p = badDeadline()
        val t = input("从三点开始。", p.conversationId)
        rejectShortcut(p, t, correctionItem(p, source(t)).apply { remove("clear") })
    }

    @Test fun clearShortcutCannotOverrideADifferentExplicitCurrentSource() = scenario {
        val p = badDeadline()
        val first = source(input("去掉截止。", p.conversationId))
        val t = input("还有开始时间是三点。", p.conversationId)
        val item = correctionItem(p, first).put("fieldOrigins", origins(source(t), "dueTime"))
        rejectShortcut(p, t, item)
    }

    @Test fun optionalQuestionBasisUsesUniqueBoundedUserMessageIdsInBothWindows() = scenario {
        for (settings in listOf(config(), compact)) {
            val t = input("晚饭时提醒我买牛奶。", config = settings)
            respond(t, calls(call("ask_user", "question" to "晚饭是几点？"))) { _, _, definitions ->
                val ask = definitions.params("ask_user")
                assertFalse("basisMessageIds" in ask.getJSONArray("required").strings())
                val ids = ask.prop("basisMessageIds")
                assertEquals("array", ids.getString("type"))
                assertEquals(1, ids.getInt("minItems"))
                assertEquals(8, ids.getInt("maxItems"))
                assertTrue(ids.getBoolean("uniqueItems"))
                assertEquals("integer", ids.getJSONObject("items").getString("type"))
                assertEquals(1, ids.getJSONObject("items").getInt("minimum"))
            }
        }
    }

    @Test fun targetExpansionKeepsOriginalQuestionBasisWithoutGrantingPermission() = scenario {
        val p = posted(input("取书和还伞"), task("取书"), task("还伞"))
        val owner = card(p)
        val t = input("那件改到明天", p.conversationId)
        val request = requireNotNull(TurnContext(turns, t).request(JSONArray()))
        val source = source(p)
        val reply = calls(call("ask_user", "question" to "要改哪件？",
            "chooseFromInteractionId" to owner.id, "basisMessageIds" to JSONArray().put(source)))
        val expanded = reply.bindTargetOptions(turns, t, request).calls.single().objectArgs()
        assertFalse(expanded.has("chooseFromInteractionId"))
        assertEquals(source, expanded.getJSONArray("basisMessageIds").getLong(0))
        assertEquals(3, QuestionDefinition.read(expanded.toString()).options.size)
        assertEquals(owner, card(p))
        assertTrue(taskList().isEmpty())
    }
}
