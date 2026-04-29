package com.codex.idea.model

// Codex CLI JSONL 事件模型
sealed class CodexEvent {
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
    val summary: String? = null
  ) : CodexEvent()

  // 线程开始
  object ThreadStarted : CodexEvent()

  // 错误事件
  data class Error(
    val message: String
  ) : CodexEvent()
}
