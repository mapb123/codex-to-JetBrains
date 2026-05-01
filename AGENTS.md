# 项目信息

## 项目定位

- 这是一个 JetBrains IDE 插件项目，插件名为 `Codex for JetBrains`。
- 目标是在 IntelliJ IDEA / JetBrains 平台内接入 Codex CLI，提供聊天、代码解释、图片附件、文件/选区引用、变更审查和原生 Diff 查看能力。
- 插件 ID 是 `com.codex.idea`，主包名也是 `com.codex.idea`。
- Gradle 根项目名是 `codex-idea`。

## 技术栈

- 构建系统：Gradle Kotlin DSL。
- 语言：Kotlin JVM，当前源码全部在 `src/main/kotlin` 下。
- JDK 工具链：17。
- Kotlin 插件版本：`1.9.25`。
- IntelliJ Gradle 插件版本：`1.17.4`。
- 目标 IDE 平台：IntelliJ IDEA Community `2024.1`，`sinceBuild=241`。
- UI 技术：JetBrains Swing UI 组件、IntelliJ Platform OpenAPI。
- JSON 解析：`com.google.gson`，用于解析 Codex CLI JSONL 输出。
- 仓库目前没有单独的测试目录。

## 构建与运行

- Windows 构建入口：`gradlew.bat`。
- 常用命令：
  - `.\gradlew.bat build`
  - `.\gradlew.bat runIde`
- `buildSearchableOptions`、`instrumentCode`、`verifyPluginConfiguration`、`runPluginVerifier` 当前都被禁用。
- Maven 仓库优先使用阿里云镜像，随后回退到 Maven Central / Gradle Plugin Portal。
- `gradle.properties` 配置了本地代理 `127.0.0.1:7890`。

## 插件注册

- 插件描述文件：`src/main/resources/META-INF/plugin.xml`。
- 右侧 ToolWindow：
  - id：`Codex`
  - factory：`com.codex.idea.ui.CodexToolWindowFactory`
  - anchor：`right`
- Settings 页面：
  - 路径：`Settings > Tools > Codex`
  - configurable：`CodexSettingsConfigurable`
- 服务：
  - 应用级服务：`CodexSettings`
  - 项目级服务：`CodexProcessManager`
  - 项目级服务：`FileChangeTracker`
- 动作：
  - `Codex.Ask`：打开 Codex 工具窗口，默认快捷键 `Alt+C`。
  - `Codex.Explain`：对当前选中代码生成解释提示词。
  - `Codex.ExplainPopup`：编辑器右键菜单中的代码解释入口。

## 目录结构

- `src/main/kotlin/com/codex/idea/action`：IDE Action。
- `src/main/kotlin/com/codex/idea/diff`：文件变更追踪、Diff 展示和回滚。
- `src/main/kotlin/com/codex/idea/model`：聊天消息和 Codex 事件模型。
- `src/main/kotlin/com/codex/idea/service`：Codex CLI 定位、进程管理、JSONL 事件解析。
- `src/main/kotlin/com/codex/idea/settings`：持久化设置和 Settings UI。
- `src/main/kotlin/com/codex/idea/ui`：ToolWindow 主界面、聊天气泡、自动换行布局。

## 核心类说明

### action

- `CodexAskAction`：打开并聚焦 `Codex` ToolWindow。
- `CodexExplainAction`：读取编辑器选区，将选中代码包装成中文解释提示词，然后发送到聊天面板。

### settings

- `CodexSettings`：
  - 持久化到 `codex-idea.xml`。
  - 保存 CLI 路径、默认模型、推理强度、超时时间。
  - 模型预设包括 `gpt-5.5`、`gpt-5`、`gpt-5-mini`、`gpt-5.4`、`gpt-5.4-mini`、`gpt-5.3-codex`、`gpt-5.2`。
  - 空字符串代表使用 Codex CLI 默认模型或默认推理强度。
- `CodexSettingsConfigurable`：
  - 提供 CLI 路径选择、模型选择/编辑、推理强度选择、超时秒数输入。

### service

- `CodexRuntimeLocator`：
  - 负责发现可用 Codex CLI。
  - 优先级：用户自定义路径、VS Code 扩展内置 Codex、系统 PATH、Windows 常见安装路径。
  - 检测认证方式：`~/.codex/auth.json` 或 `OPENAI_API_KEY`。
- `CodexProcessManager`：
  - 项目级服务，负责启动、取消和维护 Codex CLI 会话。
  - 运行命令以 `codex exec` 为核心，并附加 `--json`、`--full-auto`。
  - 首轮使用 `-C <projectBasePath>`，后续有 thread id 时使用 `exec resume <threadId>`。
  - 支持模型覆盖、推理强度覆盖和 `--image` 图片参数。
  - stdout 按 JSONL 解析为 `CodexEvent`，stderr 写入 IDE 日志。
- `CodexEventParser`：
  - 支持多种 Codex JSONL 事件格式。
  - 可解析 thread started、turn completed、agent message、file change、command execution、error、usage。
  - 非 JSON 普通文本会作为流式 assistant 文本处理。

### diff

- `FileChangeTracker`：
  - Codex 运行前创建快照，运行后计算文件变更。
  - Git 项目中优先使用 `git stash create` 获取快照引用，并补充未跟踪文件快照。
  - 非 Git 项目中遍历项目文件快照。
  - 会跳过 `.idea`、`.git`、`node_modules`、`build`、`target`、`.class`、`.jar` 和大于等于 2MB 的文件。
  - 支持按文件回滚和全部回滚。
- `CodexDiffManager`：
  - 使用 IntelliJ 原生 Diff API 展示单文件或多文件 Diff。
  - 支持刷新 VFS。
  - 保留了 Accept/Reject 对话框能力，但当前主 UI 主要使用内联 Diff 摘要卡片。

### ui

- `CodexToolWindowFactory`：
  - 创建 `ChatPanel` 并注册到 ToolWindow。
  - 使用 companion object 保存每个 Project 的 `ChatPanel` 引用，方便 Action 调用。
- `ChatPanel`：
  - 插件主界面，包含标题栏、消息流、输入区、模型选择、推理强度选择、图片附件、文件/选区引用按钮。
  - Enter 发送，Shift+Enter 换行。
  - 支持拖放/粘贴图片，剪贴板图片会写入系统临时目录 `codex-jetbrains-clipboard`。
  - 支持将当前文件或选中代码以“路径 + 行号”的形式加入提示词。
  - 发送前调用 `FileChangeTracker.snapshotBeforeRun()`，结束后轮询差异并显示内联变更摘要。
  - 内联变更摘要支持查看 Diff 和撤销修改。
- `MessageBubble`：
  - 渲染用户、assistant、system、command、file change、error、status 等消息样式。
- `WrapLayout`：
  - 自定义可换行 FlowLayout，用于按钮、附件 chip、引用 chip 等横向流式布局。

## 运行流程

1. 用户通过 ToolWindow、快捷键或右键 Action 发起请求。
2. `ChatPanel` 收集输入文本、图片附件、文件引用和模型/推理强度。
3. `FileChangeTracker` 在运行前创建项目文件快照。
4. `CodexProcessManager` 定位 CLI 并启动 `codex exec --json --full-auto`。
5. `CodexEventParser` 将 Codex JSONL 输出转换为内部事件。
6. `ChatPanel` 根据事件更新聊天 UI、运行状态、usage 信息和文件变更记录。
7. Codex 结束后，`FileChangeTracker` 计算 diff。
8. UI 展示内联变更摘要，用户可以查看 IntelliJ 原生 Diff 或撤销本轮变更。

## 重要注意事项

- 当前源码内存在部分中文字符串乱码，处理 UI 文案或 XML 描述时要先确认文件编码和实际内容，避免扩大乱码范围。
- `build.gradle.kts` 当前没有显式声明 Gson 依赖，可能依赖 IntelliJ 平台自带库；如果构建失败，应优先检查依赖声明。
- `CodexSettings.timeoutSeconds` 当前被保存和展示，但 `CodexProcessManager` 中没有看到实际超时控制逻辑。
- `FileChangeTracker.revertFile()` 对新文件会调用 `file.delete()` 删除单个明确文件；不要改成批量递归删除。
- `CodexProcessManager.cancel()` 会强制销毁当前进程和子进程。
- `ChatPanel.setupEventListener()` 添加监听后没有对应移除逻辑，后续如处理面板生命周期要关注监听泄漏。

## 代码约定

- 搜索文件或文本必须优先使用 `rg`。
- 修改 Java 代码时必须使用 Lombok。
- 同类方法调用必须加 `this.` 前缀。
- 成员变量访问不要加 `this.`。
- 禁止批量删除文件或目录。
- 不要使用 `del /s`、`rd /s`、`rmdir /s`、`Remove-Item -Recurse`、`rm -rf`。
- 删除文件时只能一次删除一个明确路径的文件，例如 `Remove-Item "C:\path\to\file.txt"`。
- 如果需要批量删除文件，应停止操作并让用户手动删除。
