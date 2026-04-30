package com.codex.idea.settings

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

@State(
  name = "CodexSettings",
  storages = [Storage("codex-idea.xml")]
)
class CodexSettings : PersistentStateComponent<CodexSettings.State> {

  companion object {
    const val AUTO_MODEL_OPTION = "自动"
    const val AUTO_REASONING_OPTION = "自动"

    private val DEFAULT_MODEL_PRESETS = listOf(
      "gpt-5.5",
      "gpt-5",
      "gpt-5-mini",
      "gpt-5.4",
      "gpt-5.4-mini",
      "gpt-5.3-codex",
      "gpt-5.2"
    )

    fun modelOptions(current: String): Array<String> {
      val options = linkedSetOf(AUTO_MODEL_OPTION)
      if (current.isNotBlank()) {
        options.add(current)
      }
      DEFAULT_MODEL_PRESETS.forEach(options::add)
      return options.toTypedArray()
    }

    fun normalizeModelSelection(value: String): String {
      val trimmed = value.trim()
      return if (trimmed == AUTO_MODEL_OPTION) "" else trimmed
    }

    fun reasoningOptions(current: String): Array<String> {
      val options = linkedSetOf(
        AUTO_REASONING_OPTION,
        "低",
        "中",
        "高",
        "超高"
      )
      if (current.isNotBlank()) {
        options.add(reasoningLabel(current))
      }
      return options.toTypedArray()
    }

    fun normalizeReasoningSelection(value: String): String {
      return when (value.trim()) {
        "", AUTO_REASONING_OPTION -> ""
        "低", "low" -> "low"
        "中", "medium" -> "medium"
        "高", "high" -> "high"
        "超高", "xhigh", "very_high" -> "xhigh"
        else -> value.trim()
      }
    }

    fun reasoningLabel(value: String): String {
      return when (normalizeReasoningSelection(value)) {
        "low" -> "低"
        "medium" -> "中"
        "high" -> "高"
        "xhigh" -> "超高"
        else -> AUTO_REASONING_OPTION
      }
    }
  }

  data class State(
    // Codex CLI 可执行文件路径（空值表示从 PATH 查找）
    var cliPath: String = "",
    // 默认模型
    var model: String = "",
    // 推理强度
    var reasoningEffort: String = "",
    // 超时时间（秒）
    var timeoutSeconds: Int = 300
  )

  private var myState = State()

  var cliPath: String
    get() = myState.cliPath
    set(value) { myState.cliPath = value }

  var model: String
    get() = myState.model
    set(value) { myState.model = value }

  var timeoutSeconds: Int
    get() = myState.timeoutSeconds
    set(value) { myState.timeoutSeconds = value }

  var reasoningEffort: String
    get() = myState.reasoningEffort
    set(value) { myState.reasoningEffort = value }

  override fun getState(): State = myState

  override fun loadState(state: State) {
    myState = state
  }
}
