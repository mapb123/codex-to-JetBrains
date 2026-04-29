package com.codex.idea.ui

import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.content.ContentFactory

// Codex Chat ToolWindow 工厂
class CodexToolWindowFactory : ToolWindowFactory, DumbAware {

  // 存储每个项目的 ChatPanel 引用，方便 Action 调用
  companion object {
    private val panels = mutableMapOf<Project, ChatPanel>()

    fun getChatPanel(project: Project): ChatPanel? = panels[project]
  }

  override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
    val chatPanel = ChatPanel(project)
    panels[project] = chatPanel

    val content = ContentFactory.getInstance().createContent(
      chatPanel, "", false
    )
    toolWindow.contentManager.addContent(content)

    toolWindow.title = "Codex"
    toolWindow.setTitleActions(emptyList())
  }
}
