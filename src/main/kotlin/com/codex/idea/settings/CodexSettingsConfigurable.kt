package com.codex.idea.settings

import com.intellij.openapi.components.service
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.Configurable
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
  private val timeoutField = JBTextField()

  override fun getDisplayName(): String = "Codex"

  override fun createComponent(): JComponent {
    modelField.isEditable = true

    cliPathField.addBrowseFolderListener(
      "Select Codex CLI",
      "Choose the codex executable file",
      null,
      FileChooserDescriptorFactory.createSingleFileDescriptor()
    )

    mainPanel = FormBuilder.createFormBuilder()
      .addLabeledComponent(
        JBLabel("Codex CLI path (empty = from PATH):"),
        cliPathField, 1, false
      )
      .addLabeledComponent(
        JBLabel("Model (editable, empty = Codex default):"),
        modelField, 1, false
      )
      .addLabeledComponent(
        JBLabel("Timeout (seconds):"),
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
        || selectedModel() != settings.model
        || timeoutField.text != settings.timeoutSeconds.toString()
  }

  override fun apply() {
    val settings = service<CodexSettings>()
    settings.cliPath = cliPathField.text
    settings.model = selectedModel()
    settings.timeoutSeconds = timeoutField.text.toIntOrNull() ?: 300
  }

  override fun reset() {
    val settings = service<CodexSettings>()
    cliPathField.text = settings.cliPath
    modelField.removeAllItems()
    CodexSettings.modelOptions(settings.model).forEach(modelField::addItem)
    modelField.selectedItem = settings.model
    timeoutField.text = settings.timeoutSeconds.toString()
  }

  private fun selectedModel(): String {
    val editorItem = modelField.editor.item?.toString()
    val selectedItem = modelField.selectedItem?.toString()
    return (editorItem ?: selectedItem).orEmpty().trim()
  }
}
