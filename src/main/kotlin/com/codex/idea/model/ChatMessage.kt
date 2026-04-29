package com.codex.idea.model

// 聊天消息模型
data class ChatMessage(
  val role: Role,
  val content: String,
  val timestamp: Long = System.currentTimeMillis(),
  val type: MessageType = MessageType.TEXT
)

enum class Role {
  USER, ASSISTANT, SYSTEM
}

enum class MessageType {
  TEXT, FILE_CHANGE, COMMAND, ERROR, STATUS
}
