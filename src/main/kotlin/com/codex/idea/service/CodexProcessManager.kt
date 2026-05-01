package com.codex.idea.service

import com.codex.idea.model.CodexEvent
import com.codex.idea.settings.CodexSettings
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@Service(Service.Level.PROJECT)
class CodexProcessManager(private val project: Project) {

  private val log = Logger.getInstance(CodexProcessManager::class.java)
  private val currentProcess = AtomicReference<Process?>(null)
  private val currentThreadId = AtomicReference<String?>(null)
  private val running = AtomicBoolean(false)
  private val listeners = CopyOnWriteArrayList<(CodexEvent) -> Unit>()

  val isRunning: Boolean get() = running.get()
  val activeThreadId: String? get() = currentThreadId.get()

  fun addListener(listener: (CodexEvent) -> Unit) {
    listeners.add(listener)
  }

  fun removeListener(listener: (CodexEvent) -> Unit) {
    listeners.remove(listener)
  }

  fun execute(
    prompt: String,
    modelOverride: String? = null,
    imagePaths: List<String> = emptyList(),
    reasoningEffortOverride: String? = null
  ) {
    if (!running.compareAndSet(false, true)) {
      fireEvent(CodexEvent.Error("Codex 正在执行中，请稍候。"))
      return
    }

    val settings = service<CodexSettings>()
    val basePath = project.basePath
    if (basePath == null) {
      running.set(false)
      fireEvent(CodexEvent.Error("当前项目没有可用的工作目录。"))
      return
    }
    val runtimeInfo = CodexRuntimeLocator.detect(settings.cliPath)

    if (!runtimeInfo.isAvailable) {
      running.set(false)
      fireEvent(CodexEvent.Error(
        "未找到可用的 Codex CLI。插件会优先自动复用 VS Code 扩展内置 Codex，其次尝试系统环境中的 codex；如果都找不到，你也可以在设置里手动指定。"
      ))
      return
    }

    val selectedModel = CodexSettings.normalizeModelSelection(
      modelOverride?.trim().orEmpty().ifBlank { settings.model.trim() }
    )
    val selectedReasoningEffort = CodexSettings.normalizeReasoningSelection(
      reasoningEffortOverride?.trim().orEmpty().ifBlank { settings.reasoningEffort.trim() }
    )

    Thread({
      var turnCompletedReceived = false
      val timedOut = AtomicBoolean(false)
      try {
        val process = startProcess(
          runtimeInfo = runtimeInfo,
          basePath = basePath,
          prompt = prompt,
          selectedModel = selectedModel,
          selectedReasoningEffort = selectedReasoningEffort,
          imagePaths = imagePaths
        )
        if (process == null) {
          fireEvent(CodexEvent.Error(
            "Codex 启动失败。已尝试这些位置：${
              runtimeInfo.candidates.joinToString("、") { it.path }
            }"
          ))
          return@Thread
        }

        if (!running.get()) {
          process.destroyForcibly()
          return@Thread
        }
        currentProcess.set(process)
        process.outputStream.close()
        this.startTimeoutWatchdog(process, settings.timeoutSeconds, timedOut)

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

        BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
          reader.lineSequence().forEach { line ->
            if (!running.get()) return@forEach
            CodexEventParser.parse(line)?.let { event ->
              if (event is CodexEvent.ThreadStarted && !event.threadId.isNullOrBlank()) {
                currentThreadId.set(event.threadId)
              }
              if (event is CodexEvent.TurnCompleted) {
                turnCompletedReceived = true
              }
              fireEvent(event)
            }
          }
        }

        val exitCode = process.waitFor()
        log.info("Codex exited with code: $exitCode")

        if (exitCode != 0 && running.get() && !timedOut.get()) {
          fireEvent(CodexEvent.Error("Codex 已退出，状态码为 $exitCode。"))
        }

        if (running.get() && !turnCompletedReceived) {
          fireEvent(CodexEvent.TurnCompleted(summary = null))
        }
      } catch (e: Exception) {
        log.error("Codex execution failed", e)
        if (running.get()) {
          fireEvent(CodexEvent.Error("执行失败：${e.message}"))
          if (!turnCompletedReceived) {
            fireEvent(CodexEvent.TurnCompleted(summary = null))
          }
        } else {
          fireEvent(CodexEvent.Error("Codex 启动失败：${e.message}"))
        }
      } finally {
        running.set(false)
        currentProcess.set(null)
        fireEvent(CodexEvent.ExecutionFinished)
      }
    }, "codex-exec").start()
  }

  fun cancel() {
    running.set(false)
    currentProcess.get()?.let { process ->
      this.destroyProcessTree(process)
    }
    currentProcess.set(null)
    fireEvent(CodexEvent.Error("用户已停止本次执行。"))
    fireEvent(CodexEvent.TurnCompleted(summary = null))
  }

  fun clearSession() {
    currentThreadId.set(null)
  }

  private fun startProcess(
    runtimeInfo: CodexRuntimeLocator.RuntimeInfo,
    basePath: String,
    prompt: String,
    selectedModel: String,
    selectedReasoningEffort: String,
    imagePaths: List<String>
  ): Process? {
    for (candidate in runtimeInfo.candidates) {
      val existingThreadId = currentThreadId.get()
      val command = mutableListOf(candidate.path, "exec")

      if (!existingThreadId.isNullOrBlank()) {
        command.add("resume")
      }

      command.add("--json")
      command.add("--full-auto")

      if (existingThreadId.isNullOrBlank()) {
        command.add("-C")
        command.add(basePath)
      }

      if (selectedModel.isNotBlank()) {
        command.add("--model")
        command.add(selectedModel)
      }

      if (selectedReasoningEffort.isNotBlank()) {
        command.add("-c")
        command.add("model_reasoning_effort=\"$selectedReasoningEffort\"")
      }

      imagePaths.forEach { imagePath ->
        command.add("--image")
        command.add(imagePath)
      }

      if (!existingThreadId.isNullOrBlank()) {
        command.add(existingThreadId)
      }

      command.add(prompt)
      log.info("Starting Codex from ${candidate.source}: ${command.joinToString(" ")}")

      try {
        return ProcessBuilder(command)
          .directory(File(basePath))
          .redirectErrorStream(false)
          .start()
      } catch (e: Exception) {
        log.warn("Failed to start Codex from ${candidate.path}", e)
      }
    }

    return null
  }

  private fun startTimeoutWatchdog(
    process: Process,
    timeoutSeconds: Int,
    timedOut: AtomicBoolean
  ) {
    if (timeoutSeconds <= 0) return

    val timeoutThread = Thread({
      try {
        if (!process.waitFor(timeoutSeconds.toLong(), TimeUnit.SECONDS) && running.get()) {
          timedOut.set(true)
          running.set(false)
          this.fireEvent(CodexEvent.Error("本次执行超过 ${timeoutSeconds} 秒，已自动停止。"))
          this.destroyProcessTree(process)
          this.fireEvent(CodexEvent.TurnCompleted(summary = null))
        }
      } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
      } catch (e: Exception) {
        log.warn("Codex timeout watchdog failed", e)
      }
    }, "codex-timeout-watchdog")
    timeoutThread.isDaemon = true
    timeoutThread.start()
  }

  private fun destroyProcessTree(process: Process) {
    process.descendants().forEach { it.destroyForcibly() }
    process.destroyForcibly()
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
