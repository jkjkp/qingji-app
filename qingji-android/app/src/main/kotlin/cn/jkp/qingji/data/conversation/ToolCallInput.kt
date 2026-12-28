package cn.jkp.qingji.data.conversation

/**
 * 数据层接收的工具调用输入，与传输层 ToolCall 解耦；
 * 由回合循环在调用边界完成映射，避免 data 依赖 agent。
 */
data class ToolCallInput(val id: String, val name: String, val arguments: String)
