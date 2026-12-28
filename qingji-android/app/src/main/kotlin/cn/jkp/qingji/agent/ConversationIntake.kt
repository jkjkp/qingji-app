package cn.jkp.qingji.agent

import cn.jkp.qingji.agent.loop.Purpose
import cn.jkp.qingji.agent.loop.TurnIntent
import cn.jkp.qingji.agent.loop.assistant
import cn.jkp.qingji.data.conversation.PendingDraft
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

data class DraftReference(val card: SessionInteraction, val field: String?=null, val itemId: Long?=null)

internal fun PendingDraft.names(): List<String> = rows.mapNotNull {
    val values = JSONObject(it.payload).getJSONObject("after")
    listOf("title","content","name","category").firstNotNullOfOrNull { k ->
        values.optString(k).trim().takeIf(String::isNotEmpty)
    }
}

/** 仅移除点名部分。字段中的其他事项名称是用户输入的值，不能用来切换操作对象。 */
private fun PendingDraft.withoutAddress(text: String): String? {
    val prefix = Regex("^(?:(?:请|帮我|继续|回到|恢复|修改|刚才|之前|把|将|那条|那件|上次|的)*)[「“]?")
    val rest = text.replaceFirst(prefix,"")
    val name = names().filter { rest.startsWith(it,ignoreCase=true) }.maxByOrNull { it.length } ?: return null
    return rest.drop(name.length).trimStart('」','”','的','，',',',' ').takeIf {
        Regex("^(?:标题|备注|开始|起始|截止|时间|金额|内容|类别|分类|提醒|改为|改到|改成|调整|推迟|提前|清空)").containsMatchIn(it)
    }
}

/** 用户一次输入只能选择一个目标。业务记录的指代由 RecordFollowUp 在新回合核对。 */
internal class ConversationIntake(private val turns: TurnRepository,private val drafts: ProposalRepository) {
    suspend fun start(
        raw: String, cid: String?, model: String, endpoint: String, params: String, ref: DraftReference?=null,
    ): SessionTurn {
        val p = JSONObject(params)
        if (p.optInt("draftProtocol")==3) {
            require(ref == null || ref.card.conversationId == cid) { "引用不属于当前会话" }
            ref?.let {
                p.put("draftTarget",JSONObject().put("id",it.card.id).put("messageId",it.card.messageId)
                    .put("batch",it.card.batchId).put("revision",it.card.revision)
                    .put("field",it.field).put("item",it.itemId))
            }
            return turns.start(raw,model,endpoint,p.toString(),cid)
        }
        val text = raw.trim()
        val intent = TurnIntent.of(text)
        val settings = JSONObject(params).put("intent",intent.purpose.name).put("zone",ZoneId.systemDefault().id)
            .put("trigger",intent.evidence)
        suspend fun begin() = turns.start(raw,model,endpoint,settings.toString(),cid)
        require(ref==null || ref.card.conversationId==cid) { "引用不属于当前会话，请重新选择。" }
        if (cid==null) return begin()
        val context = turns.replyContext(cid)
        if (ref==null && context.waiting) return begin()
        val all = context.pending
        val active = all.singleOrNull { !it.suspended }
        val direct = ref?.let { r ->
            requireNotNull(all.singleOrNull { it.card==r.card && !it.suspended &&
                (r.itemId==null || it.rows.any { item -> item.id==r.itemId }) }) {
                "这条回复已经更新，请核对后重新引用。"
            }
        }
        suspend fun ask(reason:String): SessionTurn {
            val offered = all.take(4)
            val options = offered.mapIndexed { i,d ->
                "${i+1}. " + (d.names().firstOrNull()?.take(24) ?: "第 ${i+1} 项操作")
            }.joinToString("\n")
            val msg = if (options.isBlank()) reason else "$reason\n$options\n可以直接回复名称或序号。"
            val prompt = assistant(msg)
            if (offered.isNotEmpty()) prompt.put("replyChoices", JSONArray(offered.map {
                JSONObject().put("id",it.card.id).put("revision",it.card.revision).put("messageId",it.card.messageId)
            }))
            val turn = begin()
            return turns.checkpoint(turn,"terminal",listOf(prompt))
        }
        if (direct==null && Regex("(?:查看|列出|显示|有哪些|看看)(?:当前|我的|全部)?草稿[？?]?").matches(text)) {
            return ask(if (all.isEmpty()) "这里没有等你确认的操作。" else "还有 ${all.size} 项等你确认。")
        }
        if (all.isEmpty()) return begin()
        if (direct==null && context.choices!=null) {
            if (intent.purpose==Purpose.CANCEL) {
                return turns.checkpoint(begin(),"terminal",listOf(assistant("好，这次先不选。之前的内容没有变化。")))
            }
            val choices=context.choices
            val label=text.trimEnd('。','！','!').removeSurrounding("「","」")
            val token=Regex("(?:选|第)?([1-9一二三四五六七八九])(?:条|个|项)?").matchEntire(label)?.groupValues?.get(1)
            val index=token?.let { it.toIntOrNull() ?: ("一二三四五六七八九".indexOf(it)+1) }
            val matching = all.filter { it.names().any { name -> name.equals(label,true) } }
            if (index!=null || matching.isNotEmpty()) {
                val item = (0 until choices.length()).mapNotNull { n ->
                    val key=choices.getJSONObject(n)
                    all.singleOrNull { it.card.id==key.optLong("id") && it.card.revision==key.optInt("revision") &&
                        it.card.messageId==key.optLong("messageId") && (if (index!=null) n==index-1 else it in matching) }
                }.singleOrNull() ?: return ask("还不能确定你指的是哪一项，能再确认一下吗？")
                return requireNotNull(drafts.respondToDraft(item.card,raw,"restore",text,null,null))
            }
        }
        val address = Regex("(?:标题|备注|内容|金额|类别|分类)(?:改成|改为|是|为|换成)").find(text)
            ?.let { text.take(it.range.first) } ?: text
        val ordinals = Regex("第([一二三四五六七八九十0-9]+)(?:份|张|个|条)(?=[^，,。]{0,40}草稿|$|[，,])")
            .findAll(address).map { match ->
                val raw = match.groupValues[1]
                raw.toIntOrNull() ?: "一二三四五六七八九十".indexOf(raw).plus(1).takeIf { raw.length==1 } ?: 0
            }.distinct().toList()
        val number = ordinals.singleOrNull()
        val numbered = number?.let { all.getOrNull(it-1) }
        val named = all.filter { draft -> draft.names().any { name ->
            address.contains(name,true) || (intent.purpose==Purpose.RESTORE &&
                Regex("(?:取|带|买|送|还|领|交)[一-鿿]{1,8}$").find(name)?.value?.let { it in text } == true)
        } }
        if (ordinals.size>1 || number!=null && (numbered==null || direct!=null && direct!=numbered ||
                named.isNotEmpty() && numbered !in named)) return ask("编号和名称对不上，你指的是哪一项？")
        if (direct!=null && (intent.standalone || named.isNotEmpty() && direct !in named)) {
            return ask("这句话和引用的内容不一致。你想调整哪一项？")
        }
        if (direct==null && (intent.standalone || intent.purpose==Purpose.OTHER)) {
            active?.let { drafts.suspendDraft(it.card) }
            return begin()
        }
        val explicit = number!=null || intent.purpose==Purpose.RESTORE || "草稿" in text || named.isNotEmpty()
        if (direct==null && named.size>1 && number==null)
            return ask("你指的是哪一项？")
        val selected = direct ?: numbered ?: named.singleOrNull() ?: when {
            explicit -> all.singleOrNull()?.takeIf {
                Regex("^(?:继续|恢复|回到|取消|暂存|先放着)(?:修改)?(?:刚才|之前|上次|这份|这张|那份|那张|原来)?的?(?:草稿)?[。，！! ]*$").matches(text)
            }
            else -> active
        }
        if (selected==null) {
            if (explicit || intent.purpose in setOf(Purpose.CANCEL,Purpose.PARK) ||
                intent.purpose==Purpose.CHANGE && all.size>1) return ask("你想继续哪一项？")
            return begin()
        }
        if (direct==null && named.isEmpty() && Regex("^把.+的(时间|金额|截止|标题|备注|内容)").containsMatchIn(text)) {
            active?.let { drafts.suspendDraft(it.card) }
            return begin()
        }
        val addressed = selected.withoutAddress(text)
        val edit = addressed ?: if (number!=null || intent.purpose==Purpose.RESTORE)
            text.substringAfter('，',text.substringAfter(',',text)) else text
        val mode = when {
            intent.purpose==Purpose.RESTORE && edit==text -> "restore"
            intent.purpose==Purpose.PARK -> "park"
            intent.purpose==Purpose.CANCEL -> "cancel"
            intent.purpose==Purpose.QUESTION -> "question"
            intent.purpose==Purpose.SUGGEST -> "suggest"
            else -> "edit"
        }
        val resume = intent.purpose==Purpose.RESTORE || (addressed!=null && named.singleOrNull()==selected)
        if (selected.suspended && mode !in setOf("restore","cancel") && !resume)
            return ask("你是想继续之前那一项吗？")
        val card = if (selected.suspended && resume && mode=="edit")
            drafts.restoreDraft(selected.card) else selected.card
        drafts.respondToDraft(card,raw,mode,edit,ref?.field,ref?.itemId)?.let { return it }
        // 复杂修改只开放当前版本的草稿工具。本轮语义不能被用于新增或批准业务记录。
        settings.put("draftTarget", JSONObject().put("id",card.id).put("revision",card.revision)
            .put("batch",card.batchId).put("messageId",card.messageId).put("field",ref?.field).put("item",ref?.itemId))
        return begin()
    }
}
