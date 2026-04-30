package com.codex.idea.service

import com.codex.idea.model.CodexEvent
import com.google.gson.JsonParser

// 将 JSONL 行解析为 CodexEvent
object CodexEventParser {

  fun parse(line: String): CodexEvent? {
    if (line.isBlank()) return null
    return try {
      val json = JsonParser.parseString(line).asJsonObject
      val type = json.get("type")?.asString
      if (!type.isNullOrBlank()) {
        return parseTyped(json, type)
      }
      val method = json.get("method")?.asString ?: return parseFlat(json)
      val params = json.getAsJsonObject("params")

      when {
        method == "thread.started" || method == "thread/started" ->
          CodexEvent.ThreadStarted(
            json.get("thread_id")?.asString ?: params?.get("thread_id")?.asString
          )

        method == "turn.completed" || method == "turn/completed" ->
          CodexEvent.TurnCompleted(
            summary = params?.get("summary")?.asString,
            usage = parseUsage(params?.getAsJsonObject("usage"))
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

  private fun parseTyped(json: com.google.gson.JsonObject, type: String): CodexEvent? {
    return when (type) {
      "thread.started", "thread/started" -> CodexEvent.ThreadStarted(
        json.get("thread_id")?.asString
      )

      "turn.completed", "turn/completed" -> {
        val summary = json.get("summary")?.asString
          ?: json.getAsJsonObject("result")?.get("summary")?.asString
        CodexEvent.TurnCompleted(
          summary = summary,
          usage = parseUsage(json.getAsJsonObject("usage"))
        )
      }

      "error" -> {
        val message = json.get("message")?.asString
          ?: json.getAsJsonObject("error")?.get("message")?.asString
          ?: lineToCompactJson(json)
        CodexEvent.Error(message)
      }

      "item.completed", "item.updated", "item.started" -> {
        parseItemObject(json.getAsJsonObject("item"))
      }

      else -> parseFlat(json)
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

  private fun parseItemObject(item: com.google.gson.JsonObject?): CodexEvent? {
    item ?: return null
    val itemType = item.get("type")?.asString ?: return null

    return when (itemType) {
      "agent_message", "agentMessage", "message" -> {
        val text = item.get("text")?.asString
          ?: item.get("content")?.asString
          ?: item.getAsJsonArray("content")?.joinToString("\n") { element ->
            val obj = element.asJsonObject
            obj.get("text")?.asString ?: obj.toString()
          }
          ?: ""
        CodexEvent.AgentMessage(text = text, delta = false)
      }

      "command_execution", "commandExecution", "shell" -> {
        CodexEvent.CommandExecution(
          command = item.get("command")?.asString
            ?: item.get("cmd")?.asString
            ?: "",
          output = item.get("output")?.asString
            ?: item.get("stdout")?.asString
            ?: "",
          exitCode = item.get("exit_code")?.asInt ?: item.get("exitCode")?.asInt,
          status = item.get("status")?.asString ?: "completed"
        )
      }

      "file_change", "fileChange" -> {
        CodexEvent.FileChange(
          path = item.get("path")?.asString
            ?: item.get("file")?.asString
            ?: "",
          status = item.get("status")?.asString ?: "completed"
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

  private fun lineToCompactJson(json: com.google.gson.JsonObject): String = json.toString()

  private fun parseUsage(usage: com.google.gson.JsonObject?): CodexEvent.Usage? {
    usage ?: return null
    return CodexEvent.Usage(
      inputTokens = usage.get("input_tokens")?.asInt ?: usage.get("inputTokens")?.asInt,
      cachedInputTokens = usage.get("cached_input_tokens")?.asInt ?: usage.get("cachedInputTokens")?.asInt,
      outputTokens = usage.get("output_tokens")?.asInt ?: usage.get("outputTokens")?.asInt,
      reasoningOutputTokens = usage.get("reasoning_output_tokens")?.asInt
        ?: usage.get("reasoningOutputTokens")?.asInt
    )
  }
}
