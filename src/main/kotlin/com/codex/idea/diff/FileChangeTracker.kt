package com.codex.idea.diff

import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import java.io.File
import java.util.concurrent.ConcurrentHashMap

// 文件变更追踪器（suggest 模式核心）
// 在 Codex 运行前快照文件内容，运行后对比变更，支持 revert
@Service(Service.Level.PROJECT)
class FileChangeTracker(private val project: Project) {

  private val log = Logger.getInstance(FileChangeTracker::class.java)

  // 快照：文件路径 -> 原始内容
  private val snapshots = ConcurrentHashMap<String, String>()

  // 本次 Codex 运行中变更的文件列表
  private val changedFilePaths = mutableListOf<String>()

  // Git stash ref（用于 Git 项目的高效回退）
  private var gitStashRef: String? = null

  data class FileDiff(
    val absolutePath: String,
    val relativePath: String,
    val originalContent: String,
    val modifiedContent: String
  )

  // 在 Codex 运行前调用，创建快照
  fun snapshotBeforeRun() {
    snapshots.clear()
    changedFilePaths.clear()
    gitStashRef = null

    val basePath = project.basePath ?: return
    val gitDir = File(basePath, ".git")

    if (gitDir.exists()) {
      // Git 项目：使用 git stash create 创建临时快照（不影响工作区）
      try {
        val process = ProcessBuilder("git", "stash", "create")
          .directory(File(basePath))
          .redirectErrorStream(true)
          .start()
        val ref = process.inputStream.bufferedReader().readText().trim()
        process.waitFor()
        // 如果返回空，说明工作区干净，使用 HEAD
        gitStashRef = ref.ifBlank { "HEAD" }
        log.info("Git snapshot ref: $gitStashRef")
      } catch (e: Exception) {
        log.warn("Git stash create failed, falling back to file snapshot", e)
        snapshotFiles(basePath)
      }
    } else {
      // 非 Git 项目：直接缓存文件内容
      snapshotFiles(basePath)
    }
  }

  // 非 Git 项目的文件快照
  private fun snapshotFiles(basePath: String) {
    File(basePath).walkTopDown()
      .filter { it.isFile }
      .filter { it.length() < 2_000_000 } // 跳过大文件
      .filter { !it.path.contains(".idea") }
      .filter { !it.path.contains(".git") }
      .filter { !it.path.contains("node_modules") }
      .filter { !it.path.contains("build") }
      .forEach { file ->
        try {
          snapshots[file.absolutePath] = file.readText(Charsets.UTF_8)
        } catch (_: Exception) {
          // 跳过二进制文件等
        }
      }
    log.info("Snapshotted ${snapshots.size} files")
  }

  // 记录 Codex 变更的文件
  fun trackFileChange(filePath: String) {
    val basePath = project.basePath ?: return
    val absolutePath = if (File(filePath).isAbsolute) {
      filePath
    } else {
      File(basePath, filePath).absolutePath
    }
    if (!changedFilePaths.contains(absolutePath)) {
      changedFilePaths.add(absolutePath)
    }
  }

  // 获取所有变更文件的 diff
  fun getFileDiffs(): List<FileDiff> {
    val basePath = project.basePath ?: return emptyList()
    val diffs = mutableListOf<FileDiff>()

    // 如果 JSONL 事件中有记录变更文件，优先使用
    val filesToCheck = if (changedFilePaths.isNotEmpty()) {
      changedFilePaths
    } else {
      // 否则检测所有快照文件的变更
      snapshots.keys.toList()
    }

    for (path in filesToCheck) {
      val file = File(path)
      val original = getOriginalContent(path, basePath)
      val modified = if (file.exists()) {
        try {
          file.readText(Charsets.UTF_8)
        } catch (_: Exception) { continue }
      } else {
        "" // 文件被删除
      }

      if (original != modified) {
        val relativePath = try {
          File(path).relativeTo(File(basePath)).path
        } catch (_: Exception) {
          File(path).name
        }
        diffs.add(FileDiff(path, relativePath, original ?: "", modified))
      }
    }

    return diffs
  }

  // 获取文件的原始内容
  private fun getOriginalContent(absolutePath: String, basePath: String): String? {
    // 优先从 Git 获取
    val ref = gitStashRef
    if (ref != null) {
      try {
        val relativePath = File(absolutePath).relativeTo(File(basePath)).path
          .replace("\\", "/")
        val process = ProcessBuilder("git", "show", "$ref:$relativePath")
          .directory(File(basePath))
          .redirectErrorStream(false)
          .start()
        val content = process.inputStream.bufferedReader().readText()
        val exitCode = process.waitFor()
        if (exitCode == 0) return content
      } catch (_: Exception) {
        // 可能是新文件，Git 中不存在
      }
    }

    // 从内存快照获取
    return snapshots[absolutePath]
  }

  // 回退单个文件
  fun revertFile(absolutePath: String) {
    val basePath = project.basePath ?: return
    val original = getOriginalContent(absolutePath, basePath)
    if (original != null) {
      File(absolutePath).writeText(original, Charsets.UTF_8)
      log.info("Reverted: $absolutePath")
    } else {
      // 新文件，删除
      val file = File(absolutePath)
      if (file.exists()) {
        file.delete()
        log.info("Deleted new file: $absolutePath")
      }
    }
  }

  // 回退所有变更
  fun revertAll() {
    val diffs = getFileDiffs()
    for (diff in diffs) {
      revertFile(diff.absolutePath)
    }
    log.info("Reverted all ${diffs.size} files")
  }

  // 清理快照数据
  fun clear() {
    snapshots.clear()
    changedFilePaths.clear()
    gitStashRef = null
  }
}
