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

    if (isInsideGitRepo(basePath)) {
      // Git 项目：使用 git stash create 创建临时快照引用
      try {
        val process = ProcessBuilder("git", "stash", "create")
          .directory(File(basePath))
          .redirectErrorStream(false) // 绝对不能混入 stderr，否则警告信息会污染 ref
          .start()
        val ref = process.inputStream.bufferedReader().readText().trim()
        process.waitFor()
        // 如果返回空，说明工作区干净，使用 HEAD
        gitStashRef = ref.ifBlank { "HEAD" }
        log.info("Git snapshot ref: $gitStashRef")
        // Git 项目：只缓存未跟踪文件，避免全仓扫描
        snapshotUntrackedFiles(basePath)
      } catch (e: Exception) {
        log.warn("Git stash create failed", e)
        snapshotFiles(basePath)
      }
    } else {
      // 非 Git 项目：直接缓存所有文件内容
      snapshotFiles(basePath)
    }
  }

  // 使用 git rev-parse 检测是否在 Git 仓库中（支持子模块和 .git 在上级目录的场景）
  private fun isInsideGitRepo(basePath: String): Boolean {
    return try {
      val process = ProcessBuilder("git", "rev-parse", "--git-dir")
        .directory(File(basePath))
        .redirectErrorStream(true)
        .start()
      val exitCode = process.waitFor()
      process.inputStream.close()
      exitCode == 0
    } catch (_: Exception) {
      // git 命令不可用时，检查 .git 目录是否存在
      File(basePath, ".git").exists()
    }
  }

  // 完整文件快照
  private fun snapshotFiles(basePath: String) {
    File(basePath).walkTopDown()
      .filter(::shouldSnapshot)
      .forEach(::snapshotFile)
    log.info("Snapshotted ${snapshots.size} files")
  }

  // Git 项目中只缓存未跟踪文件，避免每轮发送都全仓扫描
  private fun snapshotUntrackedFiles(basePath: String) {
    val baseDir = File(basePath)
    collectGitRelativePaths(baseDir, listOf("git", "ls-files", "--others", "--exclude-standard"))
      .asSequence()
      .map { File(baseDir, it) }
      .filter(::shouldSnapshot)
      .forEach(::snapshotFile)
    log.info("Snapshotted ${snapshots.size} untracked files")
  }

  private fun shouldSnapshot(file: File): Boolean {
    if (!file.isFile || file.length() >= 2_000_000) return false
    val path = file.path.replace("\\", "/")
    return !path.contains("/.idea/")
      && !path.contains("/.git/")
      && !path.contains("/node_modules/")
      && !path.contains("/build/")
      && !path.contains("/target/")
      && !path.endsWith(".class")
      && !path.endsWith(".jar")
  }

  private fun snapshotFile(file: File) {
    try {
      snapshots[file.absolutePath] = file.readText(Charsets.UTF_8)
    } catch (_: Exception) {
      // 跳过二进制文件等
    }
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

    // 合并所有可能的变更文件来源
    val filesToCheck = linkedSetOf<String>()

    // 来源 1：JSONL 事件中记录的变更文件
    filesToCheck.addAll(changedFilePaths)

    // 来源 2：Git diff 检测到的变更文件
    if (gitStashRef != null) {
      filesToCheck.addAll(collectGitChangedFiles(basePath))
    }

    // 来源 3：如果前两个来源都没找到，则兜底检查所有快照文件
    if (filesToCheck.isEmpty()) {
      filesToCheck.addAll(snapshots.keys)
    }

    log.info("Checking ${filesToCheck.size} files for changes (events: ${changedFilePaths.size}, snapshots: ${snapshots.size})")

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

    log.info("Found ${diffs.size} changed files")
    return diffs
  }

  private fun collectGitChangedFiles(basePath: String): List<String> {
    val baseDir = File(basePath)
    val ref = gitStashRef ?: return emptyList()
    val changed = linkedSetOf<String>()

    fun addRelativePaths(command: List<String>) {
      collectGitRelativePaths(baseDir, command).forEach { relative ->
        changed.add(File(baseDir, relative).absolutePath)
      }
    }

    addRelativePaths(listOf("git", "diff", "--name-only", ref, "--"))
    addRelativePaths(listOf("git", "diff", "--name-only", "--cached", ref, "--"))
    addRelativePaths(listOf("git", "ls-files", "--others", "--exclude-standard"))
    addStatusPaths(baseDir, changed)

    return changed.toList()
  }

  private fun collectGitRelativePaths(baseDir: File, command: List<String>): List<String> {
    return try {
      val process = ProcessBuilder(command)
        .directory(baseDir)
        .redirectErrorStream(false) // 不要混入 stderr，避免将警告信息当作文件名
        .start()
      val lines = process.inputStream.bufferedReader().readLines()
      process.waitFor()
      lines.asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toList()
    } catch (e: Exception) {
      log.warn("Git path collection failed for command: ${command.joinToString(" ")}", e)
      emptyList()
    }
  }

  private fun addStatusPaths(baseDir: File, changed: LinkedHashSet<String>) {
    try {
      val process = ProcessBuilder("git", "status", "--porcelain")
        .directory(baseDir)
        .redirectErrorStream(false) // 不要混入 stderr
        .start()
      val lines = process.inputStream.bufferedReader().readLines()
      process.waitFor()

      lines.asSequence()
        .map { it.trim() }
        .filter { it.length >= 4 }
        .map { it.substring(3).trim() }
        .filter { it.isNotEmpty() }
        .forEach { relative ->
          changed.add(File(baseDir, relative).absolutePath)
        }
    } catch (e: Exception) {
      log.warn("Git status detection failed", e)
    }
  }

  // 获取文件的原始内容
  private fun getOriginalContent(absolutePath: String, basePath: String): String? {
    // 优先从内存快照获取（最快）
    val snapshot = snapshots[absolutePath]
    if (snapshot != null) return snapshot

    // 如果内存快照没有，且有 Git stash ref，再尝试从 Git 获取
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

    return null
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
