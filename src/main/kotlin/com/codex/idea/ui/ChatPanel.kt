package com.codex.idea.ui

import com.codex.idea.diff.CodexDiffManager
import com.codex.idea.diff.FileChangeTracker
import com.codex.idea.model.ChatMessage
import com.codex.idea.model.CodexEvent
import com.codex.idea.model.MessageType
import com.codex.idea.model.Role
import com.codex.idea.service.CodexProcessManager
import com.codex.idea.settings.CodexSettings
import com.intellij.icons.AllIcons
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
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
import java.awt.Insets
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.Timer

class ChatPanel(private val project: Project) : JPanel(BorderLayout()) {

  companion object {
    private val pageBackground = JBColor(Color(0xF5F7FA), Color(0x1E1F22))
    private val surfaceBackground = JBColor(Color(0xFFFFFF), Color(0x2B2D30))
    private val surfaceBorder = JBColor(Color(0xD8DEE6), Color(0x3F4349))
    private val mutedText = JBColor(Color(0x6B7785), Color(0x9098A4))
    private val accent = JBColor(Color(0x2F80ED), Color(0x4EA1FF))
    private val emptyCardBackground = JBColor(Color(0xFFFFFF), Color(0x25272B))
    private val reviewCardBackground = JBColor(Color(0xEEF6FF), Color(0x203448))
    private val reviewCardBorder = JBColor(Color(0xB8D5F8), Color(0x315B7E))
  }

  private val settings = service<CodexSettings>()
  private val messages = mutableListOf<ChatMessage>()
  private val messageListPanel = JPanel()
  private val scrollPane: JBScrollPane
  private val inputArea = JBTextArea(5, 40)
  private val sendButton = JButton("Send")
  private val cancelButton = JButton("Stop")
  private val modelCombo = JComboBox(CodexSettings.modelOptions(settings.model))
  private val headerStatusLabel = JBLabel("Ready")
  private val footerStatusLabel = JBLabel("Ctrl+Enter to send")

  private val currentAssistantText = StringBuilder()
  private val pendingDiffs = mutableListOf<FileChangeTracker.FileDiff>()

  private var lastAssistantBubble: MessageBubble? = null
  private var thinkingTimer: Timer? = null
  private var thinkingDots = 0
  private var showingEmptyState = true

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
    inputArea.border = JBUI.Borders.empty(10, 0, 6, 0)
    inputArea.isOpaque = false
    inputArea.emptyText.text = "Ask Codex anything about this project"
    inputArea.addKeyListener(object : KeyAdapter() {
      override fun keyPressed(e: KeyEvent) {
        if (e.keyCode == KeyEvent.VK_ENTER && e.isControlDown) {
          e.consume()
          sendMessage()
        }
      }
    })

    modelCombo.isEditable = true
    modelCombo.maximumRowCount = 8
    modelCombo.selectedItem = settings.model
    modelCombo.toolTipText = "Choose the Codex model to use for this turn"
    modelCombo.addActionListener {
      persistSelectedModel()
    }

    stylePrimaryButton(sendButton)
    styleSecondaryButton(cancelButton)
    cancelButton.isVisible = false

    sendButton.addActionListener { sendMessage() }
    cancelButton.addActionListener { cancelExecution() }

    renderEmptyState()
    setupEventListener()
  }

  override fun requestFocusInWindow(): Boolean {
    return inputArea.requestFocusInWindow()
  }

  fun sendPrompt(prompt: String) {
    inputArea.text = prompt
    sendMessage()
  }

  private fun createHeader(): JPanel {
    val panel = JPanel(BorderLayout())
    panel.background = pageBackground
    panel.border = JBUI.Borders.compound(
      BorderFactory.createMatteBorder(0, 0, 1, 0, surfaceBorder),
      JBUI.Borders.empty(14, 16, 12, 16)
    )

    val titleLabel = JLabel("CODEX")
    titleLabel.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 21f)

    headerStatusLabel.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 12f)
    headerStatusLabel.foreground = mutedText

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
    titleStack.add(Box.createVerticalStrut(6))
    titleStack.add(headerStatusLabel)

    val actions = JPanel(FlowLayout(FlowLayout.RIGHT, 8, 0))
    actions.isOpaque = false
    actions.add(createToolbarButton(AllIcons.Actions.Refresh, "New chat") { clearConversation() })
    actions.add(createToolbarButton(AllIcons.General.GearPlain, "Settings") {
      ShowSettingsUtil.getInstance().showSettingsDialog(project, "Codex")
    })

    panel.add(titleStack, BorderLayout.WEST)
    panel.add(actions, BorderLayout.EAST)
    return panel
  }

  private fun createComposer(): JPanel {
    val wrapper = JPanel(BorderLayout())
    wrapper.background = pageBackground
    wrapper.border = JBUI.Borders.empty(0, 16, 16, 16)

    val composerCard = JPanel(BorderLayout(0, JBUI.scale(8)))
    composerCard.background = surfaceBackground
    composerCard.border = JBUI.Borders.compound(
      BorderFactory.createLineBorder(surfaceBorder, 1, true),
      JBUI.Borders.empty(10, 12)
    )

    val inputScroll = JBScrollPane(inputArea)
    inputScroll.border = BorderFactory.createEmptyBorder()
    inputScroll.isOpaque = false
    inputScroll.viewport.isOpaque = false
    inputScroll.preferredSize = Dimension(0, JBUI.scale(122))

    footerStatusLabel.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 12f)
    footerStatusLabel.foreground = mutedText

    val controls = JPanel(BorderLayout())
    controls.isOpaque = false

    val leftControls = JPanel(FlowLayout(FlowLayout.LEFT, 8, 0))
    leftControls.isOpaque = false
    leftControls.add(createChip("Auto review"))
    leftControls.add(createLabeledControl("Model", modelCombo))

    val rightControls = JPanel(FlowLayout(FlowLayout.RIGHT, 8, 0))
    rightControls.isOpaque = false
    rightControls.add(cancelButton)
    rightControls.add(sendButton)

    controls.add(leftControls, BorderLayout.WEST)
    controls.add(rightControls, BorderLayout.EAST)

    val footer = JPanel(BorderLayout())
    footer.isOpaque = false
    footer.add(footerStatusLabel, BorderLayout.WEST)
    footer.add(controls, BorderLayout.EAST)

    composerCard.add(inputScroll, BorderLayout.CENTER)
    composerCard.add(footer, BorderLayout.SOUTH)

    wrapper.add(composerCard, BorderLayout.CENTER)
    return wrapper
  }

  private fun createChip(text: String): JPanel {
    val chip = JPanel(FlowLayout(FlowLayout.LEFT, 8, 4))
    chip.background = JBColor(Color(0xEEF4FF), Color(0x223247))
    chip.border = JBUI.Borders.compound(
      BorderFactory.createLineBorder(JBColor(Color(0xC3D9FF), Color(0x355171)), 1, true),
      JBUI.Borders.empty(0, 6)
    )

    val label = JLabel(text)
    label.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 12f)
    chip.add(label)
    return chip
  }

  private fun createLabeledControl(title: String, component: Component): JPanel {
    val panel = JPanel(BorderLayout(6, 0))
    panel.isOpaque = false

    val label = JLabel(title)
    label.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 12f)
    label.foreground = mutedText

    component.preferredSize = Dimension(JBUI.scale(150), JBUI.scale(28))
    panel.add(label, BorderLayout.WEST)
    panel.add(component, BorderLayout.CENTER)
    return panel
  }

  private fun createToolbarButton(icon: Icon, tooltip: String, action: () -> Unit): JButton {
    val button = JButton(icon)
    button.isFocusable = false
    button.toolTipText = tooltip
    button.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    button.margin = Insets(4, 4, 4, 4)
    button.isContentAreaFilled = false
    button.border = JBUI.Borders.empty(4)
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

    val title = JLabel("Welcome to Codex for IDEA")
    title.font = UIUtil.getLabelFont().deriveFont(Font.BOLD, 24f)

    val subtitle = JLabel("Ask questions, plan edits, review changes, or let Codex work through your project.")
    subtitle.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 14f)
    subtitle.foreground = mutedText

    val tips = JLabel("Quick starts")
    tips.font = UIUtil.getLabelFont().deriveFont(Font.BOLD, 13f)

    val suggestions = JPanel(FlowLayout(FlowLayout.LEFT, 8, 0))
    suggestions.isOpaque = false
    suggestions.add(createSuggestionButton("Explain selected code", "Explain the selected code in this project and point out risks."))
    suggestions.add(createSuggestionButton("Review this module", "Review the current module and list the highest-risk issues first."))
    suggestions.add(createSuggestionButton("Generate tests", "Generate a practical test plan for the code I am working on."))

    card.add(title)
    card.add(Box.createVerticalStrut(8))
    card.add(subtitle)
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
    project.service<CodexProcessManager>().addListener { event ->
      handleEvent(event)
    }
  }

  private fun handleEvent(event: CodexEvent) {
    ApplicationManager.getApplication().invokeLater {
      when (event) {
        is CodexEvent.ThreadStarted -> {
          startThinkingAnimation()
        }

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
          footerStatusLabel.text = "Changed ${event.path}"
        }

        is CodexEvent.CommandExecution -> {
          val text = buildString {
            if (event.command.isNotBlank()) {
              append("$ ${event.command}")
            }
            if (event.output.isNotBlank()) {
              if (isNotEmpty()) append("\n")
              append(event.output)
            }
            if (event.exitCode != null) {
              if (isNotEmpty()) append("\n")
              append("[exit ${event.exitCode}]")
            }
          }
          if (text.isNotBlank()) {
            addMessage(ChatMessage(Role.SYSTEM, text, type = MessageType.COMMAND))
          }
        }

        is CodexEvent.TurnCompleted -> {
          stopThinkingAnimation()
          if (event.summary.isNullOrBlank().not() && currentAssistantText.isEmpty()) {
            addMessage(ChatMessage(Role.ASSISTANT, event.summary.orEmpty()))
          }
          currentAssistantText.clear()
          checkAndShowDiffReview()
        }

        is CodexEvent.Error -> {
          val isCancel = event.message == "Cancelled by user"
          addMessage(
            ChatMessage(
              Role.SYSTEM,
              if (isCancel) "Stopped." else event.message,
              type = if (isCancel) MessageType.STATUS else MessageType.ERROR
            )
          )
        }
      }
    }
  }

  private fun sendMessage() {
    val text = inputArea.text.orEmpty().trim()
    if (text.isEmpty()) return

    val processManager = project.service<CodexProcessManager>()
    if (processManager.isRunning) {
      return
    }

    persistSelectedModel()
    inputArea.text = ""
    addMessage(ChatMessage(Role.USER, text))

    project.service<FileChangeTracker>().snapshotBeforeRun()
    processManager.execute(text, selectedModel())
  }

  private fun cancelExecution() {
    project.service<CodexProcessManager>().cancel()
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

  private fun checkAndShowDiffReview() {
    val tracker = project.service<FileChangeTracker>()
    val diffs = tracker.getFileDiffs()
    if (diffs.isEmpty()) {
      footerStatusLabel.text = "No file changes"
      return
    }

    pendingDiffs.clear()
    pendingDiffs.addAll(diffs)
    addReviewCard(diffs)
  }

  private fun addReviewCard(diffs: List<FileChangeTracker.FileDiff>) {
    ensureConversationVisible()

    val card = JPanel(BorderLayout(0, JBUI.scale(10)))
    card.background = reviewCardBackground
    card.border = JBUI.Borders.compound(
      BorderFactory.createLineBorder(reviewCardBorder, 1, true),
      JBUI.Borders.empty(14, 14)
    )
    card.maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)

    val title = JLabel("Codex modified ${diffs.size} file(s)")
    title.font = UIUtil.getLabelFont().deriveFont(Font.BOLD, 14f)

    val body = JLabel("Review the diff before keeping the changes in your workspace.")
    body.foreground = mutedText
    body.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 13f)

    val actions = JPanel(FlowLayout(FlowLayout.LEFT, 8, 0))
    actions.isOpaque = false

    val reviewButton = JButton("Review diff")
    reviewButton.addActionListener {
      CodexDiffManager.showDiffReview(project, diffs)
    }

    val acceptButton = JButton("Accept all")
    acceptButton.addActionListener {
      CodexDiffManager.refreshFiles(diffs)
      project.service<FileChangeTracker>().clear()
      pendingDiffs.clear()
      addMessage(ChatMessage(Role.SYSTEM, "Changes kept in workspace.", type = MessageType.STATUS))
      card.isVisible = false
    }

    val rejectButton = JButton("Reject all")
    rejectButton.addActionListener {
      val tracker = project.service<FileChangeTracker>()
      tracker.revertAll()
      CodexDiffManager.refreshFiles(diffs)
      tracker.clear()
      pendingDiffs.clear()
      addMessage(ChatMessage(Role.SYSTEM, "Changes reverted.", type = MessageType.STATUS))
      card.isVisible = false
    }

    actions.add(reviewButton)
    actions.add(acceptButton)
    actions.add(rejectButton)

    val text = JPanel()
    text.layout = BoxLayout(text, BoxLayout.Y_AXIS)
    text.isOpaque = false
    text.add(title)
    text.add(Box.createVerticalStrut(6))
    text.add(body)

    card.add(text, BorderLayout.NORTH)
    card.add(actions, BorderLayout.SOUTH)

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

  private fun clearConversation() {
    messages.clear()
    currentAssistantText.clear()
    pendingDiffs.clear()
    lastAssistantBubble = null
    stopThinkingAnimation()
    project.service<FileChangeTracker>().clear()
    inputArea.text = ""
    renderEmptyState()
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
    syncExecutionState(true)
    thinkingTimer?.stop()
    thinkingTimer = Timer(450) {
      thinkingDots = (thinkingDots + 1) % 4
      val dots = ".".repeat(thinkingDots)
      val text = "Codex is thinking$dots"
      headerStatusLabel.text = text
      footerStatusLabel.text = text
    }
    thinkingTimer?.start()
  }

  private fun stopThinkingAnimation() {
    thinkingTimer?.stop()
    thinkingTimer = null
    syncExecutionState(false)
    headerStatusLabel.text = "Ready"
    footerStatusLabel.text = "Ctrl+Enter to send"
    lastAssistantBubble = null
  }

  private fun syncExecutionState(running: Boolean) {
    sendButton.isEnabled = !running
    cancelButton.isVisible = running
    inputArea.isEditable = !running
    modelCombo.isEnabled = !running
  }

  private fun selectedModel(): String {
    val editorValue = modelCombo.editor.item?.toString()
    val selectedValue = modelCombo.selectedItem?.toString()
    return (editorValue ?: selectedValue).orEmpty().trim()
  }

  private fun persistSelectedModel() {
    settings.model = selectedModel()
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
}
