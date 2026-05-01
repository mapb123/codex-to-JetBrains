package com.codex.idea.ui

import com.codex.idea.diff.CodexDiffManager
import com.codex.idea.diff.FileChangeTracker
import com.codex.idea.model.ChatMessage
import com.codex.idea.model.CodexEvent
import com.codex.idea.model.MessageType
import com.codex.idea.model.Role
import com.codex.idea.service.CodexProcessManager
import com.codex.idea.service.CodexRuntimeLocator
import com.codex.idea.settings.CodexSettings
import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiDocumentManager
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Image
import java.awt.Insets
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.event.ActionEvent
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import javax.swing.AbstractAction
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.Timer
import javax.swing.TransferHandler
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

class ChatPanel(private val project: Project) : JPanel(BorderLayout()), Disposable {

  private data class CodeReference(
    val relativePath: String,
    val startLine: Int? = null,
    val endLine: Int? = null
  ) {
    fun displayText(): String {
      return if (startLine != null && endLine != null) {
        "$relativePath:$startLine-$endLine"
      } else {
        relativePath
      }
    }
  }

  companion object {
    private val log = Logger.getInstance(ChatPanel::class.java)
    private val pageBackground = JBColor(Color(0xF5F7FA), Color(0x1E1F22))
    private val surfaceBackground = JBColor(Color(0xFFFFFF), Color(0x2B2D30))
    private val elevatedSurfaceBackground = JBColor(Color(0xF8FAFD), Color(0x25272B))
    private val surfaceBorder = JBColor(Color(0xD8DEE6), Color(0x3F4349))
    private val mutedText = JBColor(Color(0x6B7785), Color(0x9098A4))
    private val accent = JBColor(Color(0x2F80ED), Color(0x4EA1FF))
    private val emptyCardBackground = JBColor(Color(0xFFFFFF), Color(0x25272B))
    private val reviewSummaryBackground = JBColor(Color(0xF7F9FC), Color(0x1E2126))
    private val reviewSummaryBorder = JBColor(Color(0xD5DBE5), Color(0x353A42))
    private val successText = JBColor(Color(0x2E7D32), Color(0x7ED789))
    private val dangerText = JBColor(Color(0xC62828), Color(0xFF8A80))
  }

  private val settings = service<CodexSettings>()
  private val messages = mutableListOf<ChatMessage>()
  private val messageListPanel = JPanel()
  private val scrollPane: JBScrollPane
  private val inputArea = JBTextArea(3, 40)
  private val sendButton = JButton("发送")
  private val cancelButton = JButton("停止")
  private val attachButton = JButton(AllIcons.General.Add)
  private val quoteFileButton = JButton("引用当前文件")
  private val quoteSelectionButton = JButton("引用选中代码")
  private val modelCombo = JComboBox(CodexSettings.modelOptions(settings.model))
  private val reasoningCombo = JComboBox(CodexSettings.reasoningOptions(settings.reasoningEffort))
  private val headerStatusLabel = JBTextArea(1, 20)
  private val footerStatusLabel = JBLabel("")
  private val referencePanel = JPanel(WrapLayout(FlowLayout.LEFT, 8, 6))
  private val attachmentPanel = JPanel(WrapLayout(FlowLayout.LEFT, 8, 6))
  private val referenceGap = Box.createVerticalStrut(6)
  private val attachmentGap = Box.createVerticalStrut(6)

  private val currentAssistantText = StringBuilder()
  private val pendingDiffs = mutableListOf<FileChangeTracker.FileDiff>()
  private val attachedImages = mutableListOf<File>()
  private val codeReferences = mutableListOf<CodeReference>()

  private var runtimeInfo = CodexRuntimeLocator.detect(settings.cliPath)
  private var lastUsage: CodexEvent.Usage? = null
  private var lastAssistantBubble: MessageBubble? = null
  private var thinkingTimer: Timer? = null
  private var thinkingDots = 0
  private var showingEmptyState = true
  @Volatile private var preparingSend = false
  @Volatile private var diffReviewRequestId = 0
  private var lastPresentedReviewSignature: String? = null
  private val processEventListener: (CodexEvent) -> Unit = { event -> this.handleEvent(event) }

  init {
    background = pageBackground
    isOpaque = true

    add(createHeader(), BorderLayout.NORTH)

    messageListPanel.layout = BoxLayout(messageListPanel, BoxLayout.Y_AXIS)
    messageListPanel.isOpaque = false
    messageListPanel.border = JBUI.Borders.empty(20, 16)

    scrollPane = JBScrollPane(messageListPanel)
    scrollPane.border = BorderFactory.createEmptyBorder()
    scrollPane.viewport.isOpaque = false
    scrollPane.isOpaque = false

    add(scrollPane, BorderLayout.CENTER)
    add(createComposer(), BorderLayout.SOUTH)

    inputArea.lineWrap = true
    inputArea.wrapStyleWord = true
    inputArea.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 13f)
    inputArea.border = JBUI.Borders.empty(8, 0, 4, 0)
    inputArea.isOpaque = false
    inputArea.emptyText.text = "向 Codex 描述你的需求，或让它解释、修改、审查当前项目"
    configureInputBehavior()
    inputArea.document.addDocumentListener(object : DocumentListener {
      override fun insertUpdate(e: DocumentEvent?) {
        this@ChatPanel.updateSendButtonState()
      }

      override fun removeUpdate(e: DocumentEvent?) {
        this@ChatPanel.updateSendButtonState()
      }

      override fun changedUpdate(e: DocumentEvent?) {
        this@ChatPanel.updateSendButtonState()
      }
    })

    modelCombo.isEditable = true
    modelCombo.maximumRowCount = 8
    modelCombo.selectedItem = settings.model.ifBlank { CodexSettings.AUTO_MODEL_OPTION }
    modelCombo.toolTipText = "选择本轮对话使用的模型，留在“自动”时与 Codex 默认行为一致"
    modelCombo.addActionListener { persistSelectedModel() }

    reasoningCombo.isEditable = false
    reasoningCombo.maximumRowCount = 6
    reasoningCombo.selectedItem = CodexSettings.reasoningLabel(settings.reasoningEffort)
    reasoningCombo.toolTipText = "选择推理强度"
    reasoningCombo.addActionListener { persistReasoningEffort() }

    stylePrimaryButton(sendButton)
    styleSecondaryButton(cancelButton)
    styleAttachmentButton()
    styleContextButton(quoteFileButton)
    styleContextButton(quoteSelectionButton)
    cancelButton.isVisible = false

    sendButton.addActionListener { sendMessage() }
    cancelButton.addActionListener { cancelExecution() }
    attachButton.addActionListener { chooseImages() }
    quoteFileButton.addActionListener { insertCurrentFileReference() }
    quoteSelectionButton.addActionListener { insertSelectionReference() }
    this.updateSendButtonState()

    refreshReferencePanel()
    refreshAttachmentPanel()
    refreshRuntimeStatus(renderIdleState = true)
    setupEventListener()
  }

  override fun requestFocusInWindow(): Boolean {
    return inputArea.requestFocusInWindow()
  }

  override fun dispose() {
    this.stopThinkingAnimation()
    project.service<CodexProcessManager>().removeListener(processEventListener)
  }

  fun sendPrompt(prompt: String) {
    inputArea.text = prompt
    sendMessage()
  }

  private fun createHeader(): JPanel {
    val panel = JPanel(BorderLayout(0, JBUI.scale(6)))
    panel.background = pageBackground
    panel.border = JBUI.Borders.compound(
      BorderFactory.createMatteBorder(0, 0, 1, 0, surfaceBorder),
      JBUI.Borders.empty(10, 16, 8, 16)
    )

    val titleLabel = JLabel("CODEX")
    titleLabel.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 21f)

    headerStatusLabel.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 12f)
    headerStatusLabel.foreground = mutedText
    headerStatusLabel.isEditable = false
    headerStatusLabel.isOpaque = false
    headerStatusLabel.lineWrap = true
    headerStatusLabel.wrapStyleWord = true
    headerStatusLabel.border = JBUI.Borders.empty()
    headerStatusLabel.minimumSize = Dimension(0, 0)
    headerStatusLabel.isVisible = false

    val accentBar = JPanel()
    accentBar.background = accent
    accentBar.preferredSize = Dimension(JBUI.scale(42), JBUI.scale(2))
    accentBar.maximumSize = accentBar.preferredSize

    val titleStack = JPanel()
    titleStack.layout = BoxLayout(titleStack, BoxLayout.Y_AXIS)
    titleStack.isOpaque = false
    titleStack.add(titleLabel)
    titleStack.add(Box.createVerticalStrut(6))
    titleStack.add(accentBar)

    val topRow = JPanel(WrapLayout(FlowLayout.LEFT, 10, 4))
    topRow.isOpaque = false
    topRow.add(titleStack)
    topRow.add(createHeaderAction("新对话", AllIcons.Actions.Refresh) { clearConversation() })
    topRow.add(createHeaderAction("刷新环境", AllIcons.Actions.Restart) {
      refreshRuntimeStatus(renderIdleState = showingEmptyState)
    })
    topRow.add(createHeaderAction("设置", AllIcons.General.GearPlain) {
      ShowSettingsUtil.getInstance().showSettingsDialog(project, "Codex")
    })

    panel.add(topRow, BorderLayout.CENTER)
    panel.add(headerStatusLabel, BorderLayout.SOUTH)
    return panel
  }

  private fun createComposer(): JPanel {
    val wrapper = JPanel(BorderLayout())
    wrapper.background = pageBackground
    wrapper.border = JBUI.Borders.empty(0, 16, 16, 16)

    val composerCard = JPanel(BorderLayout(0, JBUI.scale(6)))
    composerCard.background = surfaceBackground
    composerCard.border = JBUI.Borders.compound(
      BorderFactory.createLineBorder(surfaceBorder, 1, true),
      JBUI.Borders.empty(8, 12)
    )

    referencePanel.isOpaque = false
    attachmentPanel.isOpaque = false

    val inputScroll = JBScrollPane(inputArea)
    inputScroll.border = BorderFactory.createEmptyBorder()
    inputScroll.isOpaque = false
    inputScroll.viewport.isOpaque = false
    inputScroll.preferredSize = Dimension(0, JBUI.scale(64))

    footerStatusLabel.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 12f)
    footerStatusLabel.foreground = mutedText

    val controls = JPanel(WrapLayout(FlowLayout.LEFT, 8, 6))
    controls.isOpaque = false
    controls.add(attachButton)
    controls.add(quoteFileButton)
    controls.add(quoteSelectionButton)
    controls.add(createLabeledControl("模型", modelCombo))
    controls.add(createLabeledControl("推理", reasoningCombo))
    controls.add(cancelButton)
    controls.add(sendButton)

    val footer = JPanel()
    footer.layout = BoxLayout(footer, BoxLayout.Y_AXIS)
    footer.isOpaque = false
    footerStatusLabel.alignmentX = LEFT_ALIGNMENT
    controls.alignmentX = LEFT_ALIGNMENT
    footer.add(footerStatusLabel)
    footer.add(Box.createVerticalStrut(8))
    footer.add(controls)

    val center = JPanel()
    center.layout = BoxLayout(center, BoxLayout.Y_AXIS)
    center.isOpaque = false
    center.add(referencePanel)
    center.add(referenceGap)
    center.add(attachmentPanel)
    center.add(attachmentGap)
    center.add(inputScroll)

    composerCard.add(center, BorderLayout.CENTER)
    composerCard.add(footer, BorderLayout.SOUTH)

    wrapper.add(composerCard, BorderLayout.CENTER)
    return wrapper
  }

  private fun createLabeledControl(title: String, component: Component): JPanel {
    val panel = JPanel(BorderLayout(6, 0))
    panel.isOpaque = false

    val label = JLabel(title)
    label.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 12f)
    label.foreground = mutedText

    component.preferredSize = Dimension(JBUI.scale(116), JBUI.scale(28))
    panel.add(label, BorderLayout.WEST)
    panel.add(component, BorderLayout.CENTER)
    return panel
  }

  private fun createHeaderAction(text: String, icon: Icon, action: () -> Unit): JButton {
    val button = JButton(text, icon)
    button.isFocusable = false
    button.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    button.margin = Insets(4, 8, 4, 8)
    button.background = elevatedSurfaceBackground
    button.border = BorderFactory.createLineBorder(surfaceBorder, 1, true)
    button.addActionListener { action() }
    return button
  }

  private fun createSuggestionButton(title: String, prompt: String): JButton {
    val button = JButton(title)
    button.isFocusable = false
    button.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    button.background = surfaceBackground
    button.border = JBUI.Borders.compound(
      BorderFactory.createLineBorder(surfaceBorder, 1, true),
      JBUI.Borders.empty(6, 10)
    )
    button.addActionListener { sendPrompt(prompt) }
    return button
  }

  private fun createAttachmentChip(file: File): JPanel {
    val chip = JPanel(FlowLayout(FlowLayout.LEFT, 6, 4))
    chip.background = JBColor(Color(0xFFF4E5), Color(0x3A3022))
    chip.border = JBUI.Borders.compound(
      BorderFactory.createLineBorder(JBColor(Color(0xE6C68B), Color(0x6A5739)), 1, true),
      JBUI.Borders.empty(0, 6)
    )

    val icon = JLabel(AllIcons.FileTypes.Image)
    val displayPath = displayPathFor(file)
    val label = JLabel(displayPath)
    label.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 12f)
    label.toolTipText = displayPath

    val remove = JButton(AllIcons.Actions.Close)
    remove.isFocusable = false
    remove.isContentAreaFilled = false
    remove.border = JBUI.Borders.empty()
    remove.margin = Insets(0, 0, 0, 0)
    remove.toolTipText = "移除这张图片"
    remove.addActionListener {
      attachedImages.remove(file)
      refreshAttachmentPanel()
      this.updateSendButtonState()
      footerStatusLabel.text = buildIdleFooterText()
    }

    chip.add(icon)
    chip.add(label)
    chip.add(remove)
    return chip
  }

  private fun createReferenceChip(reference: CodeReference): JPanel {
    val chip = JPanel(FlowLayout(FlowLayout.LEFT, 6, 4))
    chip.background = JBColor(Color(0xEAF3FF), Color(0x233449))
    chip.border = JBUI.Borders.compound(
      BorderFactory.createLineBorder(JBColor(Color(0xBFD6F7), Color(0x40607F)), 1, true),
      JBUI.Borders.empty(0, 6)
    )

    val icon = JLabel(AllIcons.FileTypes.Text)
    val label = JLabel(reference.displayText())
    label.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 12f)
    label.toolTipText = reference.displayText()

    val remove = JButton(AllIcons.Actions.Close)
    remove.isFocusable = false
    remove.isContentAreaFilled = false
    remove.border = JBUI.Borders.empty()
    remove.margin = Insets(0, 0, 0, 0)
    remove.toolTipText = "移除这个引用"
    remove.addActionListener {
      codeReferences.remove(reference)
      refreshReferencePanel()
      this.updateSendButtonState()
      footerStatusLabel.text = buildIdleFooterText()
    }

    chip.add(icon)
    chip.add(label)
    chip.add(remove)
    return chip
  }

  private fun renderEmptyState() {
    showingEmptyState = true
    messageListPanel.removeAll()

    val card = JPanel()
    card.layout = BoxLayout(card, BoxLayout.Y_AXIS)
    card.background = emptyCardBackground
    card.border = JBUI.Borders.compound(
      BorderFactory.createLineBorder(surfaceBorder, 1, true),
      JBUI.Borders.empty(24, 24)
    )
    card.maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
    card.alignmentX = LEFT_ALIGNMENT

    val title = JLabel("欢迎使用 Codex for JetBrains")
    title.font = UIUtil.getLabelFont().deriveFont(Font.BOLD, 24f)

    val subtitle = JLabel("默认会自动复用你本机已安装、已登录的 Codex，现在引用文件和代码时只会记录路径与行号，不会把整份代码塞进输入框。")
    subtitle.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 14f)
    subtitle.foreground = mutedText

    val runtimeLabel = JLabel("运行环境：${runtimeSummaryText()}")
    runtimeLabel.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 13f)

    val authLabel = JLabel("认证状态：${credentialSummaryText()}")
    authLabel.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 13f)
    authLabel.foreground = mutedText

    val tips = JLabel("快速开始")
    tips.font = UIUtil.getLabelFont().deriveFont(Font.BOLD, 13f)

    val suggestions = JPanel(WrapLayout(FlowLayout.LEFT, 8, 8))
    suggestions.isOpaque = false
    suggestions.add(createSuggestionButton("解释选中代码", "请解释我当前选中的代码，说明作用、关键逻辑和潜在风险。"))
    suggestions.add(createSuggestionButton("审查当前模块", "请审查当前模块，优先列出高风险问题和可能的行为回归。"))
    suggestions.add(createSuggestionButton("根据截图分析", "我接下来会附加一张图片，请结合图片内容和当前项目一起分析。"))

    card.add(title)
    card.add(Box.createVerticalStrut(8))
    card.add(subtitle)
    card.add(Box.createVerticalStrut(18))
    card.add(runtimeLabel)
    card.add(Box.createVerticalStrut(6))
    card.add(authLabel)
    card.add(Box.createVerticalStrut(18))
    card.add(tips)
    card.add(Box.createVerticalStrut(10))
    card.add(suggestions)

    messageListPanel.add(card)
    messageListPanel.add(Box.createVerticalGlue())
    messageListPanel.revalidate()
    messageListPanel.repaint()
  }

  private fun setupEventListener() {
    project.service<CodexProcessManager>().addListener(processEventListener)
  }

  private fun handleEvent(event: CodexEvent) {
    ApplicationManager.getApplication().invokeLater {
      when (event) {
        is CodexEvent.ThreadStarted -> startThinkingAnimation()

        is CodexEvent.AgentMessage -> {
          if (event.delta) {
            currentAssistantText.append(event.text)
          } else {
            currentAssistantText.clear()
            currentAssistantText.append(event.text)
          }
          updateOrAddAssistantMessage(currentAssistantText.toString())
        }

        is CodexEvent.FileChange -> {
          project.service<FileChangeTracker>().trackFileChange(event.path)
          setTransientHeaderStatus("已修改 ${event.path}")
          footerStatusLabel.text = "已修改 ${event.path}"
        }

        is CodexEvent.CommandExecution -> {
          if (event.exitCode != null && event.exitCode != 0) {
            val message = "后台命令失败，退出码 ${event.exitCode}"
            setTransientHeaderStatus(message)
            footerStatusLabel.text = message
          }
        }

        is CodexEvent.TurnCompleted -> {
          event.usage?.let { usage -> lastUsage = usage }
          if (!event.summary.isNullOrBlank() && currentAssistantText.isEmpty()) {
            addMessage(ChatMessage(Role.ASSISTANT, event.summary.orEmpty()))
          }
          currentAssistantText.clear()
        }

        CodexEvent.ExecutionFinished -> {
          stopThinkingAnimation()
          requestDiffReviewCheck()
        }

        is CodexEvent.Error -> {
          val isCancel = event.message == "用户已停止本次执行。"
          addMessage(
            ChatMessage(
              Role.SYSTEM,
              if (isCancel) "已停止。" else event.message,
              type = if (isCancel) MessageType.STATUS else MessageType.ERROR
            )
          )
          if (!project.service<CodexProcessManager>().isRunning && !preparingSend) {
            stopThinkingAnimation()
          }
        }
      }
    }
  }

  private fun sendMessage() {
    val text = inputArea.text.orEmpty().trim()
    if (text.isEmpty() && attachedImages.isEmpty() && codeReferences.isEmpty()) return

    val processManager = project.service<CodexProcessManager>()
    if (processManager.isRunning || preparingSend) return

    persistSelectedModel()
    refreshRuntimeStatus(renderIdleState = showingEmptyState)

    val images = attachedImages.toList()
    val references = codeReferences.toList()
    val userDisplayText = buildUserDisplayText(text, images, references)
    val promptWithReferences = buildPromptWithReferences(
      text = text.ifBlank { "请结合我附加的图片进行分析。" },
      references = references
    )

    inputArea.text = ""
    attachedImages.clear()
    codeReferences.clear()
    dismissReviewSummary()
    refreshAttachmentPanel()
    refreshReferencePanel()
    addMessage(ChatMessage(Role.USER, userDisplayText))
    lastPresentedReviewSignature = null
    preparingSend = true
    updateBusyState()
    setTransientHeaderStatus("正在准备上下文…")
    footerStatusLabel.text = "正在准备项目上下文并启动 Codex…"

    val tracker = project.service<FileChangeTracker>()
    val selectedModel = selectedModel()
    val selectedReasoningEffort = selectedReasoningEffort()
    ApplicationManager.getApplication().executeOnPooledThread {
      val snapshotResult = runCatching { tracker.snapshotBeforeRun() }

      ApplicationManager.getApplication().invokeLater {
        if (project.isDisposed) return@invokeLater

        preparingSend = false
        if (snapshotResult.isFailure) {
          log.warn("Failed to prepare file snapshots before Codex execution", snapshotResult.exceptionOrNull())
          addMessage(
            ChatMessage(
              Role.SYSTEM,
              "准备改动审阅快照时出错，本轮会继续执行，但改动对比可能不完整。",
              type = MessageType.STATUS
            )
          )
        }

        setTransientHeaderStatus("正在启动 Codex…")
        footerStatusLabel.text = "正在启动 Codex…"
        processManager.execute(
          prompt = promptWithReferences,
          modelOverride = selectedModel,
          imagePaths = images.map { it.absolutePath },
          reasoningEffortOverride = selectedReasoningEffort
        )
        updateBusyState()
        if (!processManager.isRunning) {
          inputArea.text = text
          attachedImages.addAll(images)
          codeReferences.addAll(references)
          this.refreshAttachmentPanel()
          this.refreshReferencePanel()
          this.setIdleHeaderStatus()
          footerStatusLabel.text = this.buildIdleFooterText()
        }
      }
    }
  }

  private fun cancelExecution() {
    project.service<CodexProcessManager>().cancel()
  }

  private fun chooseImages() {
    val descriptor = object : FileChooserDescriptor(true, false, false, false, false, true) {
      override fun isFileVisible(file: com.intellij.openapi.vfs.VirtualFile, showHiddenFiles: Boolean): Boolean {
        return super.isFileVisible(file, showHiddenFiles) && (
          file.isDirectory || isImageFile(file.name)
        )
      }

      override fun isFileSelectable(file: com.intellij.openapi.vfs.VirtualFile?): Boolean {
        return file != null && !file.isDirectory && isImageFile(file.name)
      }
    }.apply {
      title = "选择图片"
      description = "可附加 png、jpg、jpeg、gif、webp、bmp、svg"
    }

    val basePath = project.basePath
    val toSelect = basePath?.let { LocalFileSystem.getInstance().findFileByPath(it.replace("\\", "/")) }
    val files = FileChooser.chooseFiles(descriptor, project, toSelect)
    if (files.isEmpty()) return

    val added = addImageFiles(files.mapNotNull { virtualFile ->
      File(virtualFile.path).takeIf { it.exists() }
    })

    footerStatusLabel.text = if (added > 0) {
      buildIdleFooterText()
    } else {
      "没有可添加的图片。"
    }
  }

  private fun insertCurrentFileReference() {
    val editor = FileEditorManager.getInstance(project).selectedTextEditor ?: run {
      footerStatusLabel.text = "没有可引用的当前编辑器。"
      return
    }
    val psiFile = PsiDocumentManager.getInstance(project).getPsiFile(editor.document) ?: run {
      footerStatusLabel.text = "无法识别当前文件。"
      return
    }

    val relativePath = project.basePath?.let { base ->
      runCatching { File(psiFile.virtualFile.path).relativeTo(File(base)).path }.getOrNull()
    } ?: psiFile.name

    addCodeReference(CodeReference(relativePath = relativePath))
    footerStatusLabel.text = "已引用文件：$relativePath"
  }

  private fun insertSelectionReference() {
    val editor = FileEditorManager.getInstance(project).selectedTextEditor ?: run {
      footerStatusLabel.text = "没有可引用的当前编辑器。"
      return
    }
    val selectionModel = editor.selectionModel
    if (!selectionModel.hasSelection()) {
      footerStatusLabel.text = "请先选中要引用的代码。"
      return
    }

    val psiFile = PsiDocumentManager.getInstance(project).getPsiFile(editor.document) ?: run {
      footerStatusLabel.text = "无法识别当前文件。"
      return
    }

    val document = editor.document
    val startOffset = selectionModel.selectionStart
    val endOffset = selectionModel.selectionEnd
    val startLine = document.getLineNumber(startOffset) + 1
    val endLine = document.getLineNumber(endOffset) + 1

    val relativePath = project.basePath?.let { base ->
      runCatching { File(psiFile.virtualFile.path).relativeTo(File(base)).path }.getOrNull()
    } ?: psiFile.name

    addCodeReference(
      CodeReference(
        relativePath = relativePath,
        startLine = startLine,
        endLine = endLine
      )
    )
    footerStatusLabel.text = "已引用代码：$relativePath 第 $startLine-$endLine 行"
  }

  private fun addCodeReference(reference: CodeReference) {
    if (codeReferences.none {
        it.relativePath == reference.relativePath
          && it.startLine == reference.startLine
          && it.endLine == reference.endLine
      }) {
      codeReferences.add(reference)
    }
    refreshReferencePanel()
    this.updateSendButtonState()
  }

  private fun configureInputBehavior() {
    val inputMap = inputArea.getInputMap(JComponent.WHEN_FOCUSED)
    val actionMap = inputArea.actionMap

    inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "codex-send")
    inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK), "codex-newline")

    actionMap.put("codex-send", object : AbstractAction() {
      override fun actionPerformed(e: ActionEvent?) {
        sendMessage()
      }
    })
    actionMap.put("codex-newline", object : AbstractAction() {
      override fun actionPerformed(e: ActionEvent?) {
        inputArea.replaceSelection("\n")
      }
    })

    val defaultTransferHandler = inputArea.transferHandler
    inputArea.transferHandler = object : TransferHandler() {
      override fun canImport(support: TransferSupport): Boolean {
        return support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)
          || support.isDataFlavorSupported(DataFlavor.imageFlavor)
          || defaultTransferHandler?.canImport(support) == true
      }

      override fun importData(support: TransferSupport): Boolean {
        if (!inputArea.isEditable) return false
        if (importPastedAttachments(support.transferable)) {
          return true
        }
        return defaultTransferHandler?.importData(support) == true
      }
    }
  }

  private fun importPastedAttachments(transferable: Transferable): Boolean {
    var addedImages = 0
    var addedReferences = 0

    if (transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
      @Suppress("UNCHECKED_CAST")
      val files = transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<File>
      files.orEmpty().forEach { file ->
        if (file.isFile && isImageFile(file.name)) {
          if (addImageFile(file)) addedImages++
        } else if (file.exists()) {
          if (addFileReference(file)) addedReferences++
        }
      }
    }

    if (transferable.isDataFlavorSupported(DataFlavor.imageFlavor)) {
      val image = transferable.getTransferData(DataFlavor.imageFlavor) as? Image
      val imageFile = image?.let(::writeClipboardImage)
      if (imageFile != null && addImageFile(imageFile)) {
        addedImages++
      }
    }

    if (addedImages == 0 && addedReferences == 0) {
      return false
    }

    refreshAttachmentPanel()
    refreshReferencePanel()
    this.updateSendButtonState()
    footerStatusLabel.text = buildPasteStatus(addedImages, addedReferences)
    return true
  }

  private fun addImageFiles(files: List<File>): Int {
    var added = 0
    files.forEach { file ->
      if (addImageFile(file)) {
        added++
      }
    }
    if (added > 0) {
      refreshAttachmentPanel()
      this.updateSendButtonState()
    }
    return added
  }

  private fun addImageFile(file: File): Boolean {
    if (!file.exists() || !file.isFile || !isImageFile(file.name)) return false
    if (attachedImages.any { it.absolutePath == file.absolutePath }) return false
    attachedImages.add(file.absoluteFile)
    return true
  }

  private fun addFileReference(file: File): Boolean {
    val reference = CodeReference(relativePath = displayPathFor(file))
    if (codeReferences.any {
        it.relativePath == reference.relativePath
          && it.startLine == reference.startLine
          && it.endLine == reference.endLine
      }) {
      return false
    }
    codeReferences.add(reference)
    return true
  }

  private fun displayPathFor(file: File): String {
    val basePath = project.basePath
    return if (basePath == null) {
      file.absolutePath
    } else {
      runCatching { file.relativeTo(File(basePath)).path }.getOrElse { file.absolutePath }
    }
  }

  private fun writeClipboardImage(image: Image): File? {
    return try {
      val buffered = toBufferedImage(image)
      val tempDir = File(System.getProperty("java.io.tmpdir"), "codex-jetbrains-clipboard").apply {
        mkdirs()
      }
      File.createTempFile("clipboard-", ".png", tempDir).also { file ->
        ImageIO.write(buffered, "png", file)
        file.deleteOnExit()
      }
    } catch (e: Exception) {
      log.warn("Failed to save pasted clipboard image", e)
      null
    }
  }

  private fun toBufferedImage(image: Image): BufferedImage {
    if (image is BufferedImage) return image
    val width = maxOf(1, image.getWidth(null))
    val height = maxOf(1, image.getHeight(null))
    val buffered = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    val graphics = buffered.createGraphics()
    graphics.drawImage(image, 0, 0, null)
    graphics.dispose()
    return buffered
  }

  private fun buildPasteStatus(addedImages: Int, addedReferences: Int): String {
    val parts = mutableListOf<String>()
    if (addedImages > 0) parts.add("${addedImages} 张图片")
    if (addedReferences > 0) parts.add("${addedReferences} 个文件引用")
    return "已粘贴 ${parts.joinToString("、")}"
  }

  private fun refreshReferencePanel() {
    referencePanel.removeAll()

    referencePanel.isVisible = codeReferences.isNotEmpty()
    referenceGap.isVisible = codeReferences.isNotEmpty()
    if (codeReferences.isNotEmpty()) {
      codeReferences.forEach { reference ->
        referencePanel.add(createReferenceChip(reference))
      }
    }

    referencePanel.revalidate()
    referencePanel.repaint()
  }

  private fun refreshAttachmentPanel() {
    attachmentPanel.removeAll()

    attachmentPanel.isVisible = attachedImages.isNotEmpty()
    attachmentGap.isVisible = attachedImages.isNotEmpty()
    if (attachedImages.isNotEmpty()) {
      attachedImages.forEach { file ->
        attachmentPanel.add(createAttachmentChip(file))
      }
    }

    attachmentPanel.revalidate()
    attachmentPanel.repaint()
  }

  private fun buildUserDisplayText(text: String, images: List<File>, references: List<CodeReference>): String {
    val referenceSummary = if (references.isEmpty()) {
      ""
    } else {
      references.joinToString("\n") { "已引用：${it.displayText()}" }
    }
    val imageSummary = if (images.isEmpty()) {
      ""
    } else {
      images.joinToString("\n") { "已附加图片：${displayPathFor(it)}" }
    }
    val visibleText = text.ifBlank {
      if (images.isNotEmpty()) "请结合我附加的图片进行分析。" else ""
    }
    return listOf(visibleText, referenceSummary, imageSummary)
      .filter { it.isNotBlank() }
      .joinToString("\n\n")
  }

  private fun buildPromptWithReferences(text: String, references: List<CodeReference>): String {
    if (references.isEmpty()) return text

    val block = buildString {
      appendLine("请结合这些 IDE 引用上下文一起处理。它们只是文件路径和行号提示，不是完整贴出来的代码；如有需要，请自行读取对应文件：")
      references.forEach { reference ->
        if (reference.startLine != null && reference.endLine != null) {
          appendLine("- 文件：${reference.relativePath}，重点关注第 ${reference.startLine}-${reference.endLine} 行")
        } else {
          appendLine("- 文件：${reference.relativePath}")
        }
      }
    }.trim()

    return listOf(text.trim(), block)
      .filter { it.isNotBlank() }
      .joinToString("\n\n")
  }

  private fun addMessage(message: ChatMessage) {
    messages.add(message)
    ensureConversationVisible()
    appendBubble(MessageBubble(message), message.role == Role.USER)
  }

  private fun updateOrAddAssistantMessage(text: String) {
    ensureConversationVisible()
    val bubble = lastAssistantBubble
    if (bubble != null) {
      bubble.updateContent(text)
      messageListPanel.revalidate()
      scrollToBottom()
      return
    }

    val message = ChatMessage(Role.ASSISTANT, text)
    messages.add(message)
    val newBubble = MessageBubble(message)
    lastAssistantBubble = newBubble
    appendBubble(newBubble, false)
  }

  private fun appendBubble(bubble: MessageBubble, alignRight: Boolean) {
    val row = JPanel()
    row.layout = BoxLayout(row, BoxLayout.X_AXIS)
    row.isOpaque = false
    row.alignmentX = LEFT_ALIGNMENT
    row.maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)

    if (alignRight) {
      row.add(Box.createHorizontalGlue())
      row.add(bubble)
    } else {
      row.add(bubble)
      row.add(Box.createHorizontalGlue())
    }

    messageListPanel.add(row)
    messageListPanel.add(Box.createVerticalStrut(12))
    messageListPanel.revalidate()
    messageListPanel.repaint()
    scrollToBottom()
  }

  private fun ensureConversationVisible() {
    if (!showingEmptyState) return
    showingEmptyState = false
    messageListPanel.removeAll()
    messageListPanel.revalidate()
    messageListPanel.repaint()
  }

  private fun requestDiffReviewCheck() {
    val requestId = ++diffReviewRequestId
    ApplicationManager.getApplication().executeOnPooledThread {
      val tracker = project.service<FileChangeTracker>()
      // 最多重试 6 次，每次间隔 500ms，给文件系统充分的同步时间
      val maxAttempts = 6
      repeat(maxAttempts) { attempt ->
        if (attempt > 0) {
          Thread.sleep(500)
        }
        val diffs = tracker.getFileDiffs()
        log.info("Diff review check attempt ${attempt + 1}/$maxAttempts: found ${diffs.size} changed files")
        if (diffs.isNotEmpty() || attempt == maxAttempts - 1) {
          ApplicationManager.getApplication().invokeLater {
            if (project.isDisposed || requestId != diffReviewRequestId) return@invokeLater
            presentDiffReviewIfNeeded(diffs)
          }
          return@executeOnPooledThread
        }
      }
    }
  }

  private fun presentDiffReviewIfNeeded(diffs: List<FileChangeTracker.FileDiff>) {
    val visibleDiffs = diffs.filter { diff ->
      val (added, removed) = estimateLineChanges(diff)
      added > 0 || removed > 0
    }

    if (visibleDiffs.isEmpty()) {
      dismissReviewSummary()
      footerStatusLabel.text = buildIdleFooterText()
      return
    }

    val signature = visibleDiffs
      .sortedBy { it.relativePath }
      .joinToString("|") { "${it.relativePath}:${it.originalContent.hashCode()}:${it.modifiedContent.hashCode()}" }
    if (signature == lastPresentedReviewSignature) {
      return
    }
    lastPresentedReviewSignature = signature

    pendingDiffs.clear()
    pendingDiffs.addAll(visibleDiffs)
    appendInlineDiffSummary(visibleDiffs)
    footerStatusLabel.text = "Codex 修改了 ${visibleDiffs.size} 个文件，请先审阅这些改动。"
  }

  private fun rejectDiffChanges(diffs: List<FileChangeTracker.FileDiff>) {
    dismissReviewSummary()
    val tracker = project.service<FileChangeTracker>()
    tracker.revertAll()
    CodexDiffManager.refreshFiles(diffs)
    tracker.clear()
    pendingDiffs.clear()
    addMessage(ChatMessage(Role.SYSTEM, "改动已回退。", type = MessageType.STATUS))
  }

  private fun dismissReviewSummary() = Unit

  // 将增删明细卡片插入聊天消息流
  private fun appendInlineDiffSummary(diffs: List<FileChangeTracker.FileDiff>) {
    ensureConversationVisible()
    val card = createInlineDiffSummaryPanel(diffs)

    val row = JPanel()
    row.layout = BoxLayout(row, BoxLayout.X_AXIS)
    row.isOpaque = false
    row.alignmentX = LEFT_ALIGNMENT
    row.maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
    row.add(card)
    row.add(Box.createHorizontalGlue())

    messageListPanel.add(row)
    messageListPanel.add(Box.createVerticalStrut(12))
    messageListPanel.revalidate()
    messageListPanel.repaint()
    scrollToBottom()
  }

  // 创建内嵌在消息流中的增删明细卡片
  private fun createInlineDiffSummaryPanel(diffs: List<FileChangeTracker.FileDiff>): JPanel {
    val totals = diffs.fold(0 to 0) { acc, diff ->
      val (added, removed) = estimateLineChanges(diff)
      (acc.first + added) to (acc.second + removed)
    }

    val card = JPanel(BorderLayout(0, JBUI.scale(8)))
    card.background = reviewSummaryBackground
    card.border = JBUI.Borders.compound(
      BorderFactory.createLineBorder(reviewSummaryBorder, 1, true),
      JBUI.Borders.empty(12, 14)
    )
    card.maximumSize = Dimension(JBUI.scale(560), JBUI.scale(240))
    card.alignmentX = LEFT_ALIGNMENT

    // 头部：总体统计
    val header = JPanel(BorderLayout())
    header.isOpaque = false

    val titlePanel = JPanel(FlowLayout(FlowLayout.LEFT, 8, 0))
    titlePanel.isOpaque = false

    val fileCountLabel = JLabel("${diffs.size} 个文件已更改")
    fileCountLabel.font = UIUtil.getLabelFont().deriveFont(Font.BOLD, 13f)

    val addedLabel = JLabel("+${totals.first}")
    addedLabel.font = UIUtil.getLabelFont().deriveFont(Font.BOLD, 13f)
    addedLabel.foreground = successText

    val removedLabel = JLabel("-${totals.second}")
    removedLabel.font = UIUtil.getLabelFont().deriveFont(Font.BOLD, 13f)
    removedLabel.foreground = dangerText

    titlePanel.add(fileCountLabel)
    titlePanel.add(addedLabel)
    titlePanel.add(removedLabel)

    // 操作按钮
    val actions = JPanel(FlowLayout(FlowLayout.RIGHT, 8, 0))
    actions.isOpaque = false

    val undoButton = JButton("撤销")
    styleSecondaryButton(undoButton)
    undoButton.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    undoButton.addActionListener { rejectDiffChanges(diffs) }

    val reviewButton = JButton("审核")
    styleContextButton(reviewButton)
    reviewButton.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    reviewButton.addActionListener { CodexDiffManager.showDiffReview(project, diffs) }

    actions.add(undoButton)
    actions.add(reviewButton)

    header.add(titlePanel, BorderLayout.WEST)
    header.add(actions, BorderLayout.EAST)

    // 文件列表（可展开/收起）
    val fileListPanel = JPanel()
    fileListPanel.layout = BoxLayout(fileListPanel, BoxLayout.Y_AXIS)
    fileListPanel.isOpaque = false
    fileListPanel.border = JBUI.Borders.empty(4, 0, 0, 0)

    diffs.sortedBy { it.relativePath }.forEachIndexed { index, diff ->
      if (index > 0) {
        fileListPanel.add(Box.createVerticalStrut(4))
      }
      fileListPanel.add(createInlineDiffFileRow(diff))
    }

    // 展开/收起切换
    val toggleIcon = JLabel("\u25BC")
    toggleIcon.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 10f)
    toggleIcon.foreground = mutedText
    toggleIcon.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    toggleIcon.toolTipText = "展开/收起文件列表"
    actions.add(toggleIcon)

    // 默认展开文件列表
    fileListPanel.isVisible = true
    toggleIcon.text = "\u25BC"

    toggleIcon.addMouseListener(object : java.awt.event.MouseAdapter() {
      override fun mouseClicked(e: java.awt.event.MouseEvent?) {
        fileListPanel.isVisible = !fileListPanel.isVisible
        toggleIcon.text = if (fileListPanel.isVisible) "\u25BC" else "\u25B6"
        card.revalidate()
        card.repaint()
      }
    })

    val visibleRows = diffs.size.coerceIn(1, 4)
    val listHeight = JBUI.scale(visibleRows * 30 + 8)

    val fileListScroll = JBScrollPane(fileListPanel)
    fileListScroll.border = BorderFactory.createEmptyBorder()
    fileListScroll.isOpaque = false
    fileListScroll.viewport.isOpaque = false
    fileListScroll.preferredSize = Dimension(JBUI.scale(500), listHeight)
    fileListScroll.maximumSize = Dimension(Int.MAX_VALUE, JBUI.scale(130))

    card.add(header, BorderLayout.NORTH)
    card.add(fileListScroll, BorderLayout.CENTER)

    return card
  }

  // 创建内嵌文件行（路径 + 增删统计）
  private fun createInlineDiffFileRow(diff: FileChangeTracker.FileDiff): JPanel {
    val (added, removed) = estimateLineChanges(diff)

    val row = JPanel(BorderLayout(8, 0))
    row.isOpaque = false
    row.border = JBUI.Borders.empty(3, 8)
    row.maximumSize = Dimension(Int.MAX_VALUE, JBUI.scale(26))
    row.alignmentX = LEFT_ALIGNMENT

    val pathLabel = JLabel(diff.relativePath.replace("\\", "/"))
    pathLabel.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 12f)
    pathLabel.foreground = accent
    pathLabel.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    pathLabel.toolTipText = "点击查看 Diff"

    // 点击文件路径打开该文件的 diff 视图
    pathLabel.addMouseListener(object : java.awt.event.MouseAdapter() {
      override fun mouseClicked(e: java.awt.event.MouseEvent?) {
        CodexDiffManager.showDiffReview(project, listOf(diff))
      }
    })

    val statsPanel = JPanel(FlowLayout(FlowLayout.RIGHT, 6, 0))
    statsPanel.isOpaque = false

    val addedStat = JLabel("+$added")
    addedStat.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 12f)
    addedStat.foreground = successText

    val removedStat = JLabel("-$removed")
    removedStat.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 12f)
    removedStat.foreground = dangerText

    statsPanel.add(addedStat)
    statsPanel.add(removedStat)

    row.add(pathLabel, BorderLayout.CENTER)
    row.add(statsPanel, BorderLayout.EAST)
    return row
  }

  private fun estimateLineChanges(diff: FileChangeTracker.FileDiff): Pair<Int, Int> {
    val original = if (diff.originalContent.isEmpty()) emptyList() else diff.originalContent.lines()
    val modified = if (diff.modifiedContent.isEmpty()) emptyList() else diff.modifiedContent.lines()

    var prefix = 0
    while (prefix < original.size && prefix < modified.size && original[prefix] == modified[prefix]) {
      prefix++
    }

    var originalSuffix = original.lastIndex
    var modifiedSuffix = modified.lastIndex
    while (originalSuffix >= prefix && modifiedSuffix >= prefix && original[originalSuffix] == modified[modifiedSuffix]) {
      originalSuffix--
      modifiedSuffix--
    }

    val removed = maxOf(0, originalSuffix - prefix + 1)
    val added = maxOf(0, modifiedSuffix - prefix + 1)
    return added to removed
  }

  private fun clearConversation() {
    messages.clear()
    currentAssistantText.clear()
    pendingDiffs.clear()
    dismissReviewSummary()
    lastUsage = null
    attachedImages.clear()
    codeReferences.clear()
    refreshAttachmentPanel()
    refreshReferencePanel()
    lastAssistantBubble = null
    lastPresentedReviewSignature = null
    stopThinkingAnimation()
    project.service<FileChangeTracker>().clear()
    project.service<CodexProcessManager>().clearSession()
    inputArea.text = ""
    refreshRuntimeStatus(renderIdleState = true)
    this.updateSendButtonState()
  }

  private fun scrollToBottom() {
    SwingUtilities.invokeLater {
      val vertical = scrollPane.verticalScrollBar
      vertical.value = vertical.maximum
    }
  }

  private fun startThinkingAnimation() {
    lastAssistantBubble = null
    thinkingDots = 0
    updateBusyState()
    thinkingTimer?.stop()
    thinkingTimer = Timer(450) {
      thinkingDots = (thinkingDots + 1) % 4
      val dots = "…".repeat(thinkingDots)
      val text = "Codex 正在思考$dots"
      setTransientHeaderStatus(text)
      footerStatusLabel.text = text
    }
    thinkingTimer?.start()
  }

  private fun stopThinkingAnimation() {
    thinkingTimer?.stop()
    thinkingTimer = null
    updateBusyState()
    setIdleHeaderStatus()
    footerStatusLabel.text = buildIdleFooterText()
    lastAssistantBubble = null
  }

  private fun updateBusyState() {
    val running = project.service<CodexProcessManager>().isRunning
    val busy = preparingSend || running
    sendButton.isEnabled = !busy
      && (inputArea.text.isNotBlank() || attachedImages.isNotEmpty() || codeReferences.isNotEmpty())
    cancelButton.isVisible = running
    inputArea.isEditable = !busy
    modelCombo.isEnabled = !busy
    reasoningCombo.isEnabled = !busy
    attachButton.isEnabled = !busy
    quoteFileButton.isEnabled = !busy
    quoteSelectionButton.isEnabled = !busy
  }

  private fun updateSendButtonState() {
    if (preparingSend || project.service<CodexProcessManager>().isRunning) return
    sendButton.isEnabled = inputArea.text.isNotBlank() || attachedImages.isNotEmpty() || codeReferences.isNotEmpty()
  }

  private fun selectedModel(): String {
    val editorValue = modelCombo.editor.item?.toString()
    val selectedValue = modelCombo.selectedItem?.toString()
    return CodexSettings.normalizeModelSelection((editorValue ?: selectedValue).orEmpty())
  }

  private fun persistSelectedModel() {
    settings.model = selectedModel()
  }

  private fun selectedReasoningEffort(): String {
    return CodexSettings.normalizeReasoningSelection(reasoningCombo.selectedItem?.toString().orEmpty())
  }

  private fun persistReasoningEffort() {
    settings.reasoningEffort = selectedReasoningEffort()
  }

  private fun refreshRuntimeStatus(renderIdleState: Boolean) {
    runtimeInfo = CodexRuntimeLocator.detect(settings.cliPath)
    if (!project.service<CodexProcessManager>().isRunning) {
      setIdleHeaderStatus()
      footerStatusLabel.text = buildIdleFooterText()
    }
    if (renderIdleState) {
      renderEmptyState()
    }
  }

  private fun setTransientHeaderStatus(text: String) {
    headerStatusLabel.text = text
    headerStatusLabel.isVisible = text.isNotBlank()
    headerStatusLabel.revalidate()
    headerStatusLabel.repaint()
  }

  private fun setIdleHeaderStatus() {
    val text = buildHeaderStatusText()
    headerStatusLabel.text = text
    headerStatusLabel.isVisible = text.isNotBlank()
    headerStatusLabel.revalidate()
    headerStatusLabel.repaint()
  }

  private fun buildHeaderStatusText(): String {
    val sessionLabel = project.service<CodexProcessManager>().activeThreadId
      ?.take(8)
      ?.let { "会话 $it" }
      .orEmpty()

    return when {
      !runtimeInfo.isAvailable -> "未找到可用的 Codex CLI"
      !runtimeInfo.hasCredentials -> "尚未检测到登录态"
      sessionLabel.isNotBlank() -> sessionLabel
      else -> ""
    }
  }

  private fun buildIdleFooterText(): String {
    val shortcut = "Enter 发送 · Shift+Enter 换行"
    return when {
      !runtimeInfo.isAvailable -> "未找到可用的 Codex CLI，请先安装或在设置中指定路径"
      attachedImages.isNotEmpty() -> "$shortcut · 已附加 ${attachedImages.size} 张图片"
      codeReferences.isNotEmpty() -> "$shortcut · 已引用 ${codeReferences.size} 个文件/片段"
      else -> {
        val usage = lastUsage?.let(::formatUsageFooter)
        if (usage.isNullOrBlank()) {
          "$shortcut · ${runtimeSummaryText()}"
        } else {
          "$shortcut · $usage"
        }
      }
    }
  }

  private fun runtimeSummaryText(): String {
    val preferred = runtimeInfo.preferred ?: return "未检测到可用运行环境"
    return preferred.source
  }

  private fun credentialSummaryText(): String {
    return when {
      runtimeInfo.authDetected -> "已检测到本机 Codex 登录态"
      runtimeInfo.apiKeyDetected -> "已检测到 OPENAI_API_KEY 环境变量"
      else -> "暂未检测到登录态，你可以先在终端执行 codex login"
    }
  }

  private fun formatUsageFooter(usage: CodexEvent.Usage): String {
    val parts = mutableListOf<String>()
    usage.inputTokens?.let { parts.add("输入 ${formatTokens(it)}") }
    usage.cachedInputTokens?.takeIf { it > 0 }?.let { parts.add("缓存 ${formatTokens(it)}") }
    usage.outputTokens?.let { parts.add("输出 ${formatTokens(it)}") }
    usage.reasoningOutputTokens?.takeIf { it > 0 }?.let { parts.add("推理 ${formatTokens(it)}") }
    return parts.joinToString(" · ")
  }

  private fun formatTokens(value: Int): String {
    return if (value >= 1000) {
      String.format("%.1fk", value / 1000.0)
    } else {
      value.toString()
    }
  }

  private fun stylePrimaryButton(button: JButton) {
    button.isFocusable = false
    button.background = accent
    button.foreground = JBColor(Color.WHITE, Color.WHITE)
    button.border = JBUI.Borders.empty(6, 14)
  }

  private fun styleSecondaryButton(button: JButton) {
    button.isFocusable = false
    button.border = JBUI.Borders.empty(6, 14)
  }

  private fun styleAttachmentButton() {
    attachButton.text = "图片"
    attachButton.isFocusable = false
    attachButton.toolTipText = "附加图片给 Codex"
    attachButton.margin = Insets(4, 8, 4, 8)
    attachButton.background = elevatedSurfaceBackground
    attachButton.border = BorderFactory.createLineBorder(surfaceBorder, 1, true)
  }

  private fun styleContextButton(button: JButton) {
    button.isFocusable = false
    button.margin = Insets(4, 8, 4, 8)
    button.background = elevatedSurfaceBackground
    button.border = BorderFactory.createLineBorder(surfaceBorder, 1, true)
  }

  private fun isImageFile(name: String): Boolean {
    val lower = name.lowercase()
    return lower.endsWith(".png")
      || lower.endsWith(".jpg")
      || lower.endsWith(".jpeg")
      || lower.endsWith(".gif")
      || lower.endsWith(".webp")
      || lower.endsWith(".bmp")
      || lower.endsWith(".svg")
  }
}
