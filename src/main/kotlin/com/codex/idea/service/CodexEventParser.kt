package com.codex.idea.service

import com.codex.idea.model.CodexEvent
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

// 将 JSONL 行解析为 CodexEvent
object CodexEventParser {

  fun parse(line: String): CodexEvent? {
    if (line.isBlank()) return null
    return try {
      val json = JsonParser.parseString(line).asJsonObject
      val type = json.stringValue("type")
      if (!type.isNullOrBlank()) {
        return parseTyped(json, type)
      }
      val method = json.stringValue("method") ?: return parseFlat(json)
      val params = json.objectValue("params")

      when {
        method == "thread.started" || method == "thread/started" ->
          CodexEvent.ThreadStarted(
            json.stringValue("thread_id") ?: params?.stringValue("thread_id")
          )

        method == "turn.completed" || method == "turn/completed" ->
          CodexEvent.TurnCompleted(
            summary = params?.stringValue("summary"),
            usage = parseUsage(params?.objectValue("usage"))
          )

        method == "error" ->
          CodexEvent.Error(
            params?.stringValue("message") ?: line
          )

        method.startsWith("item") -> parseItem(params)

        else -> null
      }
    } catch (e: Exception) {
      if (line.trimStart().startsWith("{")) null else CodexEvent.AgentMessage(text = line, delta = true)
    }
  }

  private fun parseTyped(json: JsonObject, type: String): CodexEvent? {
    return when (type) {
      "thread.started", "thread/started" -> CodexEvent.ThreadStarted(
        json.stringValue("thread_id")
      )

      "turn.completed", "turn/completed" -> {
        val summary = json.stringValue("summary")
          ?: json.objectValue("result")?.stringValue("summary")
        CodexEvent.TurnCompleted(
          summary = summary,
          usage = parseUsage(json.objectValue("usage"))
        )
      }

      "error" -> {
        val message = json.stringValue("message")
          ?: json.objectValue("error")?.stringValue("message")
          ?: lineToCompactJson(json)
        CodexEvent.Error(message)
      }

      "item.completed", "item.updated", "item.started" -> {
        parseItemObject(json.objectValue("item"))
      }

      else -> parseFlat(json)
    }
  }

  private fun parseItem(params: JsonObject?): CodexEvent? {
    params ?: return null
    val type = params.stringValue("type") ?: return null

    return when (type) {
      "agentMessage", "agent_message", "message" -> {
        val text = params.textContent("content")
          ?: params.stringValue("text")
          ?: ""
        val delta = params.has("delta") || params.booleanValue("streaming") == true
        CodexEvent.AgentMessage(text = text, delta = delta)
      }

      "file_change", "fileChange" -> {
        val path = params.stringValue("path")
          ?: params.stringValue("file")
          ?: ""
        val status = params.stringValue("status") ?: "completed"
        CodexEvent.FileChange(path = path, status = status)
      }

      "command_execution", "commandExecution", "shell" -> {
        val cmd = params.stringValue("command")
          ?: params.stringValue("cmd")
          ?: ""
        val output = params.stringValue("output")
          ?: params.stringValue("stdout")
          ?: ""
        val exitCode = params.intValue("exitCode")
          ?: params.intValue("exit_code")
        val status = params.stringValue("status") ?: "completed"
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

  private fun parseItemObject(item: JsonObject?): CodexEvent? {
    item ?: return null
    val itemType = item.stringValue("type") ?: return null

    return when (itemType) {
      "agent_message", "agentMessage", "message" -> {
        val text = item.stringValue("text")
          ?: item.textContent("content")
          ?: ""
        CodexEvent.AgentMessage(text = text, delta = false)
      }

      "command_execution", "commandExecution", "shell" -> {
        CodexEvent.CommandExecution(
          command = item.stringValue("command")
            ?: item.stringValue("cmd")
            ?: "",
          output = item.stringValue("output")
            ?: item.stringValue("stdout")
            ?: "",
          exitCode = item.intValue("exit_code") ?: item.intValue("exitCode"),
          status = item.stringValue("status") ?: "completed"
        )
      }

      "file_change", "fileChange" -> {
        CodexEvent.FileChange(
          path = item.stringValue("path")
            ?: item.stringValue("file")
            ?: "",
          status = item.stringValue("status") ?: "completed"
        )
      }

      else -> null
    }
  }

  // 处理没有 method 字段的扁平 JSON 格式
  private fun parseFlat(json: JsonObject): CodexEvent? {
    if (json.has("message") || json.has("text") || json.has("content")) {
      val text = json.stringValue("message")
        ?: json.stringValue("text")
        ?: json.textContent("content")
        ?: ""
      return CodexEvent.AgentMessage(text = text, delta = false)
    }
    if (json.has("error")) {
      return CodexEvent.Error(json.stringValue("error") ?: lineToCompactJson(json))
    }
    return null
  }

  private fun lineToCompactJson(json: JsonObject): String = json.toString()

  private fun parseUsage(usage: JsonObject?): CodexEvent.Usage? {
    usage ?: return null
    return CodexEvent.Usage(
      inputTokens = usage.intValue("input_tokens") ?: usage.intValue("inputTokens"),
      cachedInputTokens = usage.intValue("cached_input_tokens") ?: usage.intValue("cachedInputTokens"),
      outputTokens = usage.intValue("output_tokens") ?: usage.intValue("outputTokens"),
      reasoningOutputTokens = usage.intValue("reasoning_output_tokens")
        ?: usage.intValue("reasoningOutputTokens")
    )
  }

  private fun JsonObject.element(name: String): JsonElement? {
    val value = get(name) ?: return null
    return if (value.isJsonNull) null else value
  }

  private fun JsonObject.stringValue(name: String): String? {
    val value = element(name) ?: return null
    return when {
      value.isJsonPrimitive -> value.asJsonPrimitive.takeIf { it.isString || it.isNumber || it.isBoolean }?.asString
      else -> null
    }
  }

  private fun JsonObject.intValue(name: String): Int? {
    val value = element(name) ?: return null
    return runCatching {
      when {
        value.isJsonPrimitive && value.asJsonPrimitive.isNumber -> value.asInt
        value.isJsonPrimitive && value.asJsonPrimitive.isString -> value.asString.toIntOrNull()
        else -> null
      }
    }.getOrNull()
  }

  private fun JsonObject.booleanValue(name: String): Boolean? {
    val value = element(name) ?: return null
    return runCatching {
      when {
        value.isJsonPrimitive && value.asJsonPrimitive.isBoolean -> value.asBoolean
        value.isJsonPrimitive && value.asJsonPrimitive.isString -> value.asString.toBooleanStrictOrNull()
        else -> null
      }
    }.getOrNull()
  }

  private fun JsonObject.objectValue(name: String): JsonObject? {
    val value = element(name) ?: return null
    return if (value.isJsonObject) value.asJsonObject else null
  }

  private fun JsonObject.textContent(name: String): String? {
    val value = element(name) ?: return null
    return when {
      value.isJsonPrimitive -> value.asString
      value.isJsonArray -> value.asJsonArray.mapNotNull { item ->
        when {
          item.isJsonPrimitive -> item.asString
          item.isJsonObject -> item.asJsonObject.stringValue("text")
            ?: item.asJsonObject.stringValue("content")
          else -> null
        }
      }.joinToString("\n").takeIf { it.isNotBlank() }
      else -> null
    }
  }
}
