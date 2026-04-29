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
    private val DEFAULT_MODEL_PRESETS = listOf(
      "",
      "gpt-5",
      "gpt-5-mini",
      "gpt-5.4",
      "gpt-5.4-mini",
      "gpt-5.3-codex",
      "gpt-5.2"
    )

    fun modelOptions(current: String): Array<String> {
      val options = linkedSetOf<String>()
      if (current.isNotBlank()) {
        options.add(current)
      }
      DEFAULT_MODEL_PRESETS.forEach(options::add)
      return options.toTypedArray()
    }
  }

  data class State(
    // Codex CLI 可执行文件路径（空值表示从 PATH 查找）
    var cliPath: String = "",
    // 默认模型
    var model: String = "",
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

  override fun getState(): State = myState

  override fun loadState(state: State) {
    myState = state
  }
}
