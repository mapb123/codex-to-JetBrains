package com.codex.idea.model

// Codex CLI JSONL 事件模型
sealed class CodexEvent {
  data class Usage(
    val inputTokens: Int? = null,
    val cachedInputTokens: Int? = null,
    val outputTokens: Int? = null,
    val reasoningOutputTokens: Int? = null
  )

  // Agent 文本消息（可能是流式增量）
  data class AgentMessage(
    val text: String,
    val delta: Boolean = false
  ) : CodexEvent()

  // 文件变更事件
  data class FileChange(
    val path: String,
    val status: String = "completed"
  ) : CodexEvent()

  // 命令执行事件
  data class CommandExecution(
    val command: String,
    val output: String = "",
    val exitCode: Int? = null,
    val status: String = "completed"
  ) : CodexEvent()

  // 回合完成
  data class TurnCompleted(
    val summary: String? = null,
    val usage: Usage? = null
  ) : CodexEvent()

  // 线程开始
  data class ThreadStarted(
    val threadId: String? = null
  ) : CodexEvent()

  data object ExecutionFinished : CodexEvent()

  // 错误事件
  data class Error(
    val message: String
  ) : CodexEvent()
}
