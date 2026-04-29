package com.codex.idea.diff

import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffDialogHints
import com.intellij.diff.DiffManager
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem

// 使用 IDEA 原生 Diff API 展示 Codex 的文件变更
object CodexDiffManager {

  // 展示所有变更文件的 diff 审查
  fun showDiffReview(project: Project, diffs: List<FileChangeTracker.FileDiff>) {
    if (diffs.isEmpty()) return

    ApplicationManager.getApplication().invokeLater {
      if (diffs.size == 1) {
        showSingleDiff(project, diffs[0])
      } else {
        showMultipleDiffs(project, diffs)
      }
    }
  }

  // 展示单文件 diff
  private fun showSingleDiff(project: Project, diff: FileChangeTracker.FileDiff) {
    val contentFactory = DiffContentFactory.getInstance()

    // 检测文件类型以获得语法高亮
    val fileType = FileTypeManager.getInstance()
      .getFileTypeByFileName(diff.relativePath)

    val originalContent = contentFactory.create(project, diff.originalContent, fileType)
    val modifiedContent = contentFactory.create(project, diff.modifiedContent, fileType)

    val request = SimpleDiffRequest(
      "Codex Changes: ${diff.relativePath}",
      originalContent,
      modifiedContent,
      "Original",
      "Codex Modified"
    )

    DiffManager.getInstance().showDiff(project, request)
  }

  // 展示多文件 diff（逐个弹出或用 chain）
  private fun showMultipleDiffs(project: Project, diffs: List<FileChangeTracker.FileDiff>) {
    val contentFactory = DiffContentFactory.getInstance()

    val requests = diffs.map { diff ->
      val fileType = FileTypeManager.getInstance()
        .getFileTypeByFileName(diff.relativePath)

      SimpleDiffRequest(
        "Codex: ${diff.relativePath}",
        contentFactory.create(project, diff.originalContent, fileType),
        contentFactory.create(project, diff.modifiedContent, fileType),
        "Original",
        "Codex Modified"
      )
    }

    // 使用 SimpleDiffRequestChain 将多个文件串联展示
    val chain = com.intellij.diff.chains.SimpleDiffRequestChain(requests)
    DiffManager.getInstance().showDiff(project, chain, DiffDialogHints.DEFAULT)
  }

  // 刷新 VFS 使 IDEA 感知文件变更
  fun refreshFiles(diffs: List<FileChangeTracker.FileDiff>) {
    ApplicationManager.getApplication().invokeLater {
      val paths = diffs.map { it.absolutePath }
      val files = paths.mapNotNull {
        LocalFileSystem.getInstance().refreshAndFindFileByPath(it.replace("\\", "/"))
      }
      LocalFileSystem.getInstance().refreshFiles(files, true, false, null)
    }
  }

  // 展示 Accept/Reject 对话框
  fun showAcceptRejectDialog(
    project: Project,
    fileCount: Int,
    onAccept: () -> Unit,
    onReject: () -> Unit
  ) {
    ApplicationManager.getApplication().invokeLater {
      val result = Messages.showYesNoCancelDialog(
        project,
        "Codex modified $fileCount file(s).\n\nDo you want to keep these changes?",
        "Codex Changes",
        "Accept All",
        "Reject All",
        "Review Diff",
        Messages.getQuestionIcon()
      )

      when (result) {
        Messages.YES -> onAccept()
        Messages.NO -> onReject()
        // Cancel = Review Diff，由调用方处理
      }
    }
  }
}
