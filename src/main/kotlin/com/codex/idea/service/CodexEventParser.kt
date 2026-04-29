package com.codex.idea.service

import com.codex.idea.model.CodexEvent
import com.google.gson.JsonParser

// 将 JSONL 行解析为 CodexEvent
object CodexEventParser {

  fun parse(line: String): CodexEvent? {
    if (line.isBlank()) return null
    return try {
      val json = JsonParser.parseString(line).asJsonObject
      val method = json.get("method")?.asString ?: return parseFlat(json)
      val params = json.getAsJsonObject("params")

      when {
        method == "thread.started" || method == "thread/started" ->
          CodexEvent.ThreadStarted

        method == "turn.completed" || method == "turn/completed" ->
          CodexEvent.TurnCompleted(
            params?.get("summary")?.asString
          )

        method == "error" ->
          CodexEvent.Error(
            params?.get("message")?.asString ?: line
          )

        method.startsWith("item") -> parseItem(params)

        else -> null
      }
    } catch (e: Exception) {
      // 非 JSON 行视为纯文本消息
      CodexEvent.AgentMessage(text = line, delta = true)
    }
  }

  private fun parseItem(params: com.google.gson.JsonObject?): CodexEvent? {
    params ?: return null
    val type = params.get("type")?.asString ?: return null

    return when (type) {
      "agentMessage", "agent_message", "message" -> {
        val text = params.get("content")?.asString
          ?: params.get("text")?.asString
          ?: ""
        val delta = params.has("delta") || params.get("streaming")?.asBoolean == true
        CodexEvent.AgentMessage(text = text, delta = delta)
      }

      "file_change", "fileChange" -> {
        val path = params.get("path")?.asString
          ?: params.get("file")?.asString
          ?: ""
        val status = params.get("status")?.asString ?: "completed"
        CodexEvent.FileChange(path = path, status = status)
      }

      "command_execution", "commandExecution", "shell" -> {
        val cmd = params.get("command")?.asString
          ?: params.get("cmd")?.asString
          ?: ""
        val output = params.get("output")?.asString
          ?: params.get("stdout")?.asString
          ?: ""
        val exitCode = params.get("exitCode")?.asInt
          ?: params.get("exit_code")?.asInt
        val status = params.get("status")?.asString ?: "completed"
        CodexEvent.CommandExecution(
          command = cmd,
          output = output,
          exitCode = exitCode,
          status = status
        )
      }

      else -> null
    }
  }

  // 处理没有 method 字段的扁平 JSON 格式
  private fun parseFlat(json: com.google.gson.JsonObject): CodexEvent? {
    if (json.has("message") || json.has("text") || json.has("content")) {
      val text = json.get("message")?.asString
        ?: json.get("text")?.asString
        ?: json.get("content")?.asString
        ?: ""
      return CodexEvent.AgentMessage(text = text, delta = false)
    }
    if (json.has("error")) {
      return CodexEvent.Error(json.get("error").asString)
    }
    return null
  }
}
