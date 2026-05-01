package com.codex.idea.settings

import com.intellij.openapi.components.service
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JPanel

// Settings > Tools > Codex 设置界面
class CodexSettingsConfigurable : Configurable {

  private var mainPanel: JPanel? = null
  private val cliPathField = TextFieldWithBrowseButton()
  private val modelField = JComboBox<String>()
  private val reasoningField = JComboBox<String>()
  private val timeoutField = JBTextField()

  override fun getDisplayName(): String = "Codex"

  override fun createComponent(): JComponent {
    modelField.isEditable = true
    reasoningField.isEditable = false

    cliPathField.addBrowseFolderListener(
      "选择 Codex 可执行文件",
      "选择 codex.exe 或 codex.cmd，留空时插件会自动探测",
      null,
      FileChooserDescriptorFactory.createSingleFileDescriptor()
    )

    mainPanel = FormBuilder.createFormBuilder()
      .addLabeledComponent(
        JBLabel("Codex CLI 路径（可选，留空时自动探测）："),
        cliPathField, 1, false
      )
      .addLabeledComponent(
        JBLabel("默认模型（可编辑，使用“自动”表示跟随 Codex 默认）："),
        modelField, 1, false
      )
      .addLabeledComponent(
        JBLabel("推理模式："),
        reasoningField, 1, false
      )
      .addLabeledComponent(
        JBLabel("超时时间（秒）："),
        timeoutField, 1, false
      )
      .addComponentFillVertically(JPanel(), 0)
      .panel

    reset()

    return mainPanel!!
  }

  override fun isModified(): Boolean {
    val settings = service<CodexSettings>()
    return cliPathField.text != settings.cliPath
        || CodexSettings.normalizeModelSelection(selectedModel()) != settings.model
        || CodexSettings.normalizeReasoningSelection(selectedReasoning()) != settings.reasoningEffort
        || timeoutField.text != settings.timeoutSeconds.toString()
  }

  override fun apply() {
    val settings = service<CodexSettings>()
    settings.cliPath = cliPathField.text
    settings.model = CodexSettings.normalizeModelSelection(selectedModel())
    settings.reasoningEffort = CodexSettings.normalizeReasoningSelection(selectedReasoning())
    settings.timeoutSeconds = normalizedTimeoutSeconds()
  }

  override fun reset() {
    val settings = service<CodexSettings>()
    cliPathField.text = settings.cliPath
    modelField.removeAllItems()
    CodexSettings.modelOptions(settings.model).forEach(modelField::addItem)
    modelField.selectedItem = settings.model.ifBlank { CodexSettings.AUTO_MODEL_OPTION }
    reasoningField.removeAllItems()
    CodexSettings.reasoningOptions(settings.reasoningEffort).forEach(reasoningField::addItem)
    reasoningField.selectedItem = CodexSettings.reasoningLabel(settings.reasoningEffort)
    timeoutField.text = settings.timeoutSeconds.toString()
  }

  private fun selectedModel(): String {
    val editorItem = modelField.editor.item?.toString()
    val selectedItem = modelField.selectedItem?.toString()
    return (editorItem ?: selectedItem).orEmpty().trim()
  }

  private fun selectedReasoning(): String {
    return reasoningField.selectedItem?.toString().orEmpty().trim()
  }

  private fun normalizedTimeoutSeconds(): Int {
    val value = timeoutField.text.trim().toIntOrNull()
      ?: throw ConfigurationException("超时时间必须是数字。")
    if (value < 0) {
      throw ConfigurationException("超时时间不能小于 0。")
    }
    return value
  }
}
