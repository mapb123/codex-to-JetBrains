package com.codex.idea.service

import com.codex.idea.model.CodexEvent
import com.codex.idea.settings.CodexSettings
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

// Codex CLI 进程管理器
@Service(Service.Level.PROJECT)
class CodexProcessManager(private val project: Project) {

  private val log = Logger.getInstance(CodexProcessManager::class.java)
  private val currentProcess = AtomicReference<Process?>(null)
  private val running = AtomicBoolean(false)
  private val listeners = CopyOnWriteArrayList<(CodexEvent) -> Unit>()

  val isRunning: Boolean get() = running.get()

  fun addListener(listener: (CodexEvent) -> Unit) {
    listeners.add(listener)
  }

  fun removeListener(listener: (CodexEvent) -> Unit) {
    listeners.remove(listener)
  }

  // 执行 Codex 任务
  fun execute(prompt: String, modelOverride: String? = null) {
    if (running.get()) {
      fireEvent(CodexEvent.Error("Codex is already running"))
      return
    }

    val settings = service<CodexSettings>()
    val cliPath = settings.cliPath.ifBlank { "codex" }
    val basePath = project.basePath ?: return

    // 构建命令
    val command = mutableListOf(
      cliPath, "exec",
      "--json",
      "--full-auto",
      "-C", basePath
    )

    // 添加模型参数
    val selectedModel = modelOverride?.trim().orEmpty().ifBlank { settings.model.trim() }
    if (selectedModel.isNotBlank()) {
      command.add("--model")
      command.add(selectedModel)
    }

    // 添加提示词
    command.add(prompt)

    log.info("Starting Codex: ${command.joinToString(" ")}")

    Thread({
      running.set(true)
      fireEvent(CodexEvent.ThreadStarted)
      try {
        val processBuilder = ProcessBuilder(command)
          .directory(java.io.File(basePath))
          .redirectErrorStream(false)

        val process = processBuilder.start()
        currentProcess.set(process)

        // 读取 stderr（后台）
        val stderrThread = Thread({
          BufferedReader(InputStreamReader(process.errorStream)).use { reader ->
            reader.lineSequence().forEach { line ->
              if (line.isNotBlank()) {
                log.warn("Codex stderr: $line")
              }
            }
          }
        }, "codex-stderr")
        stderrThread.isDaemon = true
        stderrThread.start()

        // 读取 stdout JSONL 事件流
        BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
          reader.lineSequence().forEach { line ->
            if (!running.get()) return@forEach
            val event = CodexEventParser.parse(line)
            if (event != null) {
              fireEvent(event)
            }
          }
        }

        val exitCode = process.waitFor()
        log.info("Codex exited with code: $exitCode")

        if (exitCode != 0 && running.get()) {
          fireEvent(CodexEvent.Error("Codex exited with code $exitCode"))
        }

        fireEvent(CodexEvent.TurnCompleted(summary = null))
      } catch (e: Exception) {
        if (running.get()) {
          log.error("Codex execution failed", e)
          fireEvent(CodexEvent.Error("Execution failed: ${e.message}"))
          fireEvent(CodexEvent.TurnCompleted(summary = null))
        }
      } finally {
        running.set(false)
        currentProcess.set(null)
      }
    }, "codex-exec").start()
  }

  // 取消当前执行
  fun cancel() {
    running.set(false)
    currentProcess.get()?.let { process ->
      process.descendants().forEach { it.destroyForcibly() }
      process.destroyForcibly()
    }
    currentProcess.set(null)
    fireEvent(CodexEvent.Error("Cancelled by user"))
    fireEvent(CodexEvent.TurnCompleted(summary = null))
  }

  private fun fireEvent(event: CodexEvent) {
    listeners.forEach { listener ->
      try {
        listener(event)
      } catch (e: Exception) {
        log.error("Event listener error", e)
      }
    }
  }
}
