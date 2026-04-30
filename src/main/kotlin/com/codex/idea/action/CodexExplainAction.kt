package com.codex.idea.action

import com.codex.idea.ui.CodexToolWindowFactory
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.wm.ToolWindowManager

// 右键菜单 Action：选中代码后用 Codex 解释
class CodexExplainAction : AnAction() {

  override fun actionPerformed(e: AnActionEvent) {
    val project = e.project ?: return
    val editor = e.getData(CommonDataKeys.EDITOR) ?: return
    val selectedText = editor.selectionModel.selectedText

    if (selectedText.isNullOrBlank()) return

    // 获取文件名作为上下文
    val file = e.getData(CommonDataKeys.PSI_FILE)
    val fileName = file?.name ?: "未知文件"

    val prompt = "请解释 $fileName 中这段代码，说明它的作用、关键逻辑，以及可能存在的风险：\n```\n$selectedText\n```"

    // 激活 Codex ToolWindow 并发送提示词
    val toolWindow = ToolWindowManager.getInstance(project)
      .getToolWindow("Codex") ?: return

    toolWindow.show {
      CodexToolWindowFactory.getChatPanel(project)?.sendPrompt(prompt)
    }
  }

  override fun update(e: AnActionEvent) {
    val editor = e.getData(CommonDataKeys.EDITOR)
    val hasSelection = editor?.selectionModel?.hasSelection() == true
    e.presentation.isEnabledAndVisible = e.project != null && hasSelection
  }
}
