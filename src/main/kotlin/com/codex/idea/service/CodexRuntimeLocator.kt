package com.codex.idea.service

import java.io.File

object CodexRuntimeLocator {

  data class Candidate(
    val path: String,
    val source: String
  )

  data class RuntimeInfo(
    val candidates: List<Candidate>,
    val authDetected: Boolean,
    val apiKeyDetected: Boolean,
    val authFilePath: String?,
    val preferred: Candidate?
  ) {
    val isAvailable: Boolean get() = preferred != null
    val hasCredentials: Boolean get() = authDetected || apiKeyDetected
  }

  fun detect(configuredCliPath: String = ""): RuntimeInfo {
    val candidates = LinkedHashMap<String, Candidate>()

    configuredCliPath.trim()
      .takeIf { it.isNotEmpty() }
      ?.let { path -> addCandidate(candidates, path, "自定义路径") }

    detectVsCodeBundledCodex().forEach { path ->
      addCandidate(candidates, path, "VS Code 扩展内置 Codex")
    }

    detectPathCandidates().forEach { path ->
      addCandidate(candidates, path, "系统环境中的 Codex")
    }

    detectCommonWindowsCandidates().forEach { path ->
      addCandidate(candidates, path, "常见安装位置")
    }

    val authFile = File(userHome(), ".codex/auth.json").takeIf { it.exists() }
    val apiKeyDetected = !System.getenv("OPENAI_API_KEY").isNullOrBlank()

    return RuntimeInfo(
      candidates = candidates.values.toList(),
      authDetected = authFile != null,
      apiKeyDetected = apiKeyDetected,
      authFilePath = authFile?.absolutePath,
      preferred = candidates.values.firstOrNull()
    )
  }

  private fun addCandidate(
    target: LinkedHashMap<String, Candidate>,
    rawPath: String,
    source: String
  ) {
    val normalized = rawPath.trim().trim('"')
    if (normalized.isEmpty()) return

    val file = File(normalized)
    if (!file.exists() || file.isDirectory) return

    target.putIfAbsent(file.absolutePath, Candidate(file.absolutePath, source))
  }

  private fun detectVsCodeBundledCodex(): List<String> {
    val extensionsDir = File(userHome(), ".vscode/extensions")
    if (!extensionsDir.exists()) return emptyList()

    val matches = extensionsDir.listFiles()
      ?.filter { it.isDirectory && it.name.startsWith("openai.chatgpt-") }
      ?.sortedByDescending { it.lastModified() }
      ?: emptyList()

    val relativePath = when {
      isWindows() -> "bin/windows-x86_64/codex.exe"
      isMac() -> "bin/darwin-aarch64/codex"
      else -> "bin/linux-x86_64/codex"
    }

    return matches.mapNotNull { dir ->
      File(dir, relativePath).takeIf { it.exists() }?.absolutePath
    }
  }

  private fun detectPathCandidates(): List<String> {
    val command = if (isWindows()) {
      listOf("where.exe", "codex")
    } else {
      listOf("which", "-a", "codex")
    }

    return try {
      val process = ProcessBuilder(command)
        .redirectErrorStream(true)
        .start()
      val output = process.inputStream.bufferedReader().readLines()
      process.waitFor()

      output.asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .sortedWith(compareBy<String> { priorityForPath(it) }.thenBy { it.lowercase() })
        .toList()
    } catch (_: Exception) {
      emptyList()
    }
  }

  private fun detectCommonWindowsCandidates(): List<String> {
    if (!isWindows()) return emptyList()

    val home = userHome()
    val localAppData = System.getenv("LOCALAPPDATA").orEmpty()
    val appData = System.getenv("APPDATA").orEmpty()

    return listOf(
      "$home\\.nvmd\\bin\\codex.exe",
      "$home\\.nvmd\\bin\\codex.cmd",
      "$appData\\npm\\codex.cmd",
      "$localAppData\\Programs\\Codex\\codex.exe"
    )
  }

  private fun priorityForPath(path: String): Int {
    val lower = path.lowercase()
    return when {
      lower.contains(".vscode\\extensions\\openai.chatgpt-") -> 0
      lower.endsWith("codex.exe") -> 1
      lower.contains("\\node\\") -> 2
      lower.endsWith("codex.cmd") -> 3
      lower.contains("\\.nvmd\\") -> 4
      else -> 5
    }
  }

  private fun userHome(): String = System.getProperty("user.home")

  private fun isWindows(): Boolean = System.getProperty("os.name").contains("Windows", ignoreCase = true)

  private fun isMac(): Boolean = System.getProperty("os.name").contains("Mac", ignoreCase = true)
}
