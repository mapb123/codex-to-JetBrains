package com.codex.idea.ui

import com.codex.idea.model.ChatMessage
import com.codex.idea.model.MessageType
import com.codex.idea.model.Role
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.swing.BorderFactory
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTextArea

class MessageBubble(private var message: ChatMessage) : JPanel(BorderLayout()) {

  companion object {
    private val formatter = DateTimeFormatter.ofPattern("HH:mm")

    private val userBackground = JBColor(Color(0xEAF3FF), Color(0x18324A))
    private val assistantBackground = JBColor(Color(0xFFFFFF), Color(0x2B2D30))
    private val systemBackground = JBColor(Color(0xF4F6F8), Color(0x31343A))
    private val commandBackground = JBColor(Color(0x0F1720), Color(0x17191D))
    private val fileChangeBackground = JBColor(Color(0xEEF7EE), Color(0x1F3825))
    private val errorBackground = JBColor(Color(0xFFF0F0), Color(0x4A2323))

    private val userBorder = JBColor(Color(0xB9D5FF), Color(0x305B7A))
    private val neutralBorder = JBColor(Color(0xD8DEE6), Color(0x43454A))
    private val commandBorder = JBColor(Color(0x2A3A49), Color(0x2A3A49))
    private val successBorder = JBColor(Color(0xBCDDBF), Color(0x35653D))
    private val errorBorder = JBColor(Color(0xE4B1B1), Color(0x8E4A4A))
  }

  private val headerLabel = JLabel()
  private val timestampLabel = JLabel()
  private val contentArea = JTextArea()

  init {
    layout = BorderLayout(0, JBUI.scale(8))
    isOpaque = true
    border = JBUI.Borders.compound(
      BorderFactory.createLineBorder(borderColor(), 1, true),
      JBUI.Borders.empty(10, 12)
    )
    background = backgroundColor()
    alignmentX = LEFT_ALIGNMENT
    maximumSize = Dimension(JBUI.scale(640), Int.MAX_VALUE)

    val header = JPanel(BorderLayout())
    header.isOpaque = false

    headerLabel.font = UIUtil.getLabelFont().deriveFont(Font.BOLD, 12f)
    headerLabel.foreground = JBColor.GRAY

    timestampLabel.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 11f)
    timestampLabel.foreground = JBColor.GRAY

    header.add(headerLabel, BorderLayout.WEST)
    header.add(timestampLabel, BorderLayout.EAST)

    contentArea.isEditable = false
    contentArea.isOpaque = false
    contentArea.lineWrap = true
    contentArea.wrapStyleWord = true
    contentArea.border = JBUI.Borders.empty()
    contentArea.font = UIUtil.getLabelFont().deriveFont(contentFontStyle(), contentFontSize())
    contentArea.foreground = contentColor()

    add(header, BorderLayout.NORTH)
    add(contentArea, BorderLayout.CENTER)

    render()
  }

  fun updateContent(newText: String) {
    message = message.copy(content = newText)
    render()
  }

  private fun render() {
    background = backgroundColor()
    border = JBUI.Borders.compound(
      BorderFactory.createLineBorder(borderColor(), 1, true),
      JBUI.Borders.empty(10, 12)
    )
    headerLabel.text = roleTitle()
    timestampLabel.text = formatter.format(
      Instant.ofEpochMilli(message.timestamp).atZone(ZoneId.systemDefault()).toLocalDateTime()
    )
    contentArea.font = UIUtil.getLabelFont().deriveFont(contentFontStyle(), contentFontSize())
    contentArea.foreground = contentColor()
    contentArea.text = message.content
    revalidate()
    repaint()
  }

  private fun roleTitle(): String {
    return when {
      message.type == MessageType.COMMAND -> "Terminal"
      message.type == MessageType.FILE_CHANGE -> "Workspace"
      message.type == MessageType.ERROR -> "Error"
      message.type == MessageType.STATUS -> "Status"
      message.role == Role.USER -> "You"
      message.role == Role.ASSISTANT -> "Codex"
      else -> "Codex"
    }
  }

  private fun backgroundColor(): Color {
    return when {
      message.type == MessageType.COMMAND -> commandBackground
      message.type == MessageType.FILE_CHANGE -> fileChangeBackground
      message.type == MessageType.ERROR -> errorBackground
      message.role == Role.USER -> userBackground
      message.role == Role.ASSISTANT -> assistantBackground
      else -> systemBackground
    }
  }

  private fun borderColor(): Color {
    return when {
      message.type == MessageType.COMMAND -> commandBorder
      message.type == MessageType.FILE_CHANGE -> successBorder
      message.type == MessageType.ERROR -> errorBorder
      message.role == Role.USER -> userBorder
      else -> neutralBorder
    }
  }

  private fun contentColor(): Color {
    return if (message.type == MessageType.COMMAND) {
      JBColor(Color(0xCDE7CF), Color(0xA5D6A7))
    } else {
      UIUtil.getLabelForeground()
    }
  }

  private fun contentFontStyle(): Int {
    return if (message.type == MessageType.COMMAND) Font.PLAIN else Font.PLAIN
  }

  private fun contentFontSize(): Float {
    return if (message.type == MessageType.COMMAND) 12f else 13f
  }
}
