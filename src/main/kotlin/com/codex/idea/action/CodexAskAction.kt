package com.codex.idea.action

import com.codex.idea.ui.CodexToolWindowFactory
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.wm.ToolWindowManager

// 快捷键 Action：打开 Codex 聊天窗口
class CodexAskAction : AnAction() {

  override fun actionPerformed(e: AnActionEvent) {
    val project = e.project ?: return
    val toolWindow = ToolWindowManager.getInstance(project)
      .getToolWindow("Codex") ?: return

    // 激活并聚焦 Codex ToolWindow
    toolWindow.show {
      CodexToolWindowFactory.getChatPanel(project)?.requestFocusInWindow()
    }
  }

  override fun update(e: AnActionEvent) {
    e.presentation.isEnabledAndVisible = e.project != null
  }
}
