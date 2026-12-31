package ai.antigem.data.agent.cursor

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import ai.antigem.data.agent.AgentChatBackend
import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.data.agent.queue.PendingMessage
import ai.antigem.data.agent.queue.QueueDelivery
import ai.antigem.data.agent.queue.QueueTurn
import ai.antigem.data.local.Constants
import ai.antigem.data.local.LocalEnvironmentManager
import ai.antigem.data.local.OpenagentCustomProviders
import ai.antigem.data.local.OpenagentFreeCliCatalog
import ai.antigem.data.local.OpenagentKeyVault
import ai.antigem.data.local.TermuxExecutionPolicy
import ai.antigem.data.local.destroyForciblyCompat
import ai.antigem.data.local.isAliveCompat
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.AiModel
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.Conversation
import ai.antigem.domain.model.MessageRole
import ai.antigem.domain.model.ModelFamily
import ai.antigem.domain.model.TokenUsage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.UUID

enum class CursorState(val label: String) {
    CHECKING("Checking…"),
    TERMUX_REQUIRED("Linux environment needed"),
    NOT_INSTALLED("Not installed"),
    READY("Ready"),
    ERROR("Error");

    val isBlocking: Boolean
        get() = this == TERMUX_REQUIRED || this == NOT_INSTALLED || this == ERROR
}

@Serializable
data class CursorStoredMessage(
    val id: String,
    val role: String,
    val content: String,
    val createdAt: Long = System.currentTimeMillis(),
    val modelId: String? = null,
    val durationMs: Long = 0L,
    val error: Boolean = false
)

@Serializable
data class CursorStoredChat(
    val id: String,
    val title: String,
    val modelId: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val archived: Boolean = false,
    val workspaceDir: String = "",
    val messages: List<CursorStoredMessage> = emptyList()
)

class CursorChatStore(context: Context) {
    private val dir = File(context.applicationContext.filesDir, "cursor_chats").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun file(id: String) = File(dir, id.replace(Regex("[^A-Za-z0-9_.-]"), "_") + ".json")

    fun list(): List<CursorStoredChat> = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
        .mapNotNull { f -> runCatching { json.decodeFromString(CursorStoredChat.serializer(), f.readText()) }.getOrNull() }
        .sortedByDescending { it.updatedAt }

    fun load(id: String): CursorStoredChat? = file(id).takeIf { it.isFile }?.let { f ->
        runCatching { json.decodeFromString(CursorStoredChat.serializer(), f.readText()) }.getOrNull()
    }

    fun save(chat: CursorStoredChat) {
        val f = file(chat.id)
        val tmp = File(f.path + ".tmp")
        tmp.writeText(json.encodeToString(CursorStoredChat.serializer(), chat))
        tmp.renameTo(f)
    }

    fun delete(id: String) {
        file(id).delete()
    }

    fun clearAll() {
        dir.listFiles().orEmpty().forEach { it.delete() }
    }
}

/**
 * 100% real Cursor CLI backend running `cursor-agent` (or `agent`) directly inside the built-in
 * Termux Linux environment with injected API keys / Custom Providers and live stdout/stderr streaming.
 */
class CursorChatBackend(
    private val application: Application,
    private val backendScope: CoroutineScope,
    private val store: ChatSessionStore
) : AgentChatBackend {

    companion object {
        private const val TAG = "CursorChatBackend"
        private const val PREF_NAME = "cursor_cli_prefs"
        private const val KEY_MODEL = "selected_model"
        private const val KEY_BINARY_PATH = "binary_path"
        private const val NEW_PREFIX = "new_cursor_"
        private const val CHAT_PREFIX = "cursor_"

        private val ANSI_REGEX = Regex("\\u001B\\[[0-9;?]*[ -/]*[@-~]|\\u001B\\][^\\u0007]*\\u0007")
        private val URL_REGEX = Regex("https://[^\\s\"'<>\\u001B]+")

        private val DEFAULT_MODELS = listOf(
            AiModel(
                id = "auto",
                displayName = "Auto (Cursor Default)",
                family = ModelFamily.CLAUDE,
                description = "Uses Cursor's automatic model routing",
                isDefault = true
            ),
            AiModel(
                id = "claude-4-sonnet",
                displayName = "Claude 4 Sonnet",
                family = ModelFamily.CLAUDE,
                description = "Anthropic Claude 4 Sonnet via Cursor CLI"
            ),
            AiModel(
                id = "gpt-5",
                displayName = "GPT-5",
                family = ModelFamily.GEMINI,
                description = "OpenAI GPT-5 via Cursor CLI"
            ),
            AiModel(
                id = "gemini-2.5-pro",
                displayName = "Gemini 2.5 Pro",
                family = ModelFamily.GEMINI,
                description = "Google Gemini 2.5 Pro via Cursor CLI"
            ),
            AiModel(
                id = "deepseek-chat",
                displayName = "DeepSeek Chat",
                family = ModelFamily.GEMINI,
                description = "DeepSeek Chat / Custom OpenAI-compatible"
            )
        )

        fun stripAnsi(raw: String): String = raw.replace(ANSI_REGEX, "").replace("\r", "")
    }

    override val kind = AgentKind.CURSOR

    private val chats = CursorChatStore(application)
    private val prefs = application.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    override val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()
    override val currentConversation: StateFlow<Conversation?> = store.currentConversation.asStateFlow()
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    override val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()
    private val _isStreaming = MutableStateFlow(false)
    override val isStreaming: StateFlow<Boolean> = _isStreaming.asStateFlow()
    private val _queueTurn = MutableStateFlow<QueueTurn?>(null)
    override val queueTurn: StateFlow<QueueTurn?> = _queueTurn.asStateFlow()
    private val _isLoadingConversation = MutableStateFlow(false)
    override val isLoadingConversation: StateFlow<Boolean> = _isLoadingConversation.asStateFlow()
    private val _conversationError = MutableStateFlow<String?>(null)
    override val conversationError: StateFlow<String?> = _conversationError.asStateFlow()

    private val _state = MutableStateFlow(CursorState.CHECKING)
    val state: StateFlow<CursorState> = _state.asStateFlow()
    private val _installedVersion = MutableStateFlow<String?>(null)
    val installedVersion: StateFlow<String?> = _installedVersion.asStateFlow()
    private val _authStatus = MutableStateFlow<String?>(null)
    val authStatus: StateFlow<String?> = _authStatus.asStateFlow()
    private val _isInstalling = MutableStateFlow(false)
    val isInstalling: StateFlow<Boolean> = _isInstalling.asStateFlow()
    private val _installLogs = MutableStateFlow<List<String>>(emptyList())
    val installLogs: StateFlow<List<String>> = _installLogs.asStateFlow()
    private val _availableModels = MutableStateFlow<List<AiModel>>(DEFAULT_MODELS)
    val availableModels: StateFlow<List<AiModel>> = _availableModels.asStateFlow()
    private val _selectedModelId = MutableStateFlow(prefs.getString(KEY_MODEL, "auto") ?: "auto")
    val selectedModelId: StateFlow<String> = _selectedModelId.asStateFlow()

    private var chat: CursorStoredChat? = null
    @Volatile private var openId: String? = null
    @Volatile private var streamingId: String? = null
    @Volatile private var activeProcess: Process? = null
    private var turnJob: Job? = null

    fun start() {
        reloadList()
        refreshStatus()
    }

    fun detach() {
        openId = null
        chat = null
        syncStreaming()
        _isLoadingConversation.value = false
        _messages.value = emptyList()
        _conversationError.value = null
    }

    private fun syncStreaming() {
        _isStreaming.value = streamingId != null && streamingId == openId
    }

    private fun reloadList() {
        backendScope.launch(Dispatchers.IO) {
            _conversations.value = chats.list().map { it.toConversation() }
        }
    }

    private fun CursorStoredChat.toConversation() = Conversation(
        id = id,
        title = title,
        modelId = modelId,
        sessionId = id,
        createdAt = createdAt,
        updatedAt = updatedAt,
        agent = AgentKind.CURSOR,
        archived = archived
    )

    private fun CursorStoredMessage.toChatMessage(convId: String) = ChatMessage(
        id = id,
        conversationId = convId,
        role = if (role == "user") MessageRole.USER else MessageRole.ASSISTANT,
        content = content,
        createdAt = createdAt,
        modelId = modelId,
        tokenUsage = if (durationMs > 0L) TokenUsage(durationMs = durationMs) else null
    )

    private fun combinedEnv(): MutableMap<String, String> {
        val env = LocalEnvironmentManager.termuxShellPaths(application).toMutableMap()
        val files = LocalEnvironmentManager.termuxFilesDir(application).path
        val home = "$files/home"
        val currentPath = env["PATH"].orEmpty()
        env["PATH"] = "$home/.local/bin:$home/bin:$currentPath"
        env["TERM"] = "xterm-256color"
        env["COLORTERM"] = "truecolor"
        env["LANG"] = "en_US.UTF-8"
        env["LC_ALL"] = "en_US.UTF-8"
        val vault = OpenagentKeyVault.exportEnvMap(application)
        env.putAll(vault)
        env.putAll(OpenagentCustomProviders.exportEnvMap(application, vault))
        return env
    }

    private suspend fun resolveBinaryPath(): String? {
        val env = combinedEnv()
        val result = LocalEnvironmentManager.executeCommand(
            command = "command -v cursor-agent || command -v agent || ls -1 \"\$HOME/.local/bin/cursor-agent\" \"\$HOME/.local/bin/agent\" 2>/dev/null | head -n 1",
            context = application,
            customEnv = env,
            timeoutSeconds = 10
        )
        val found = result.output.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.contains("not found") }
        if (!found.isNullOrBlank()) {
            prefs.edit().putString(KEY_BINARY_PATH, found).apply()
            return found
        }
        val home = env["HOME"].orEmpty()
        return listOf("$home/.local/bin/cursor-agent", "$home/.local/bin/agent")
            .firstOrNull { File(it).canExecute() }
    }

    fun refreshStatus() {
        backendScope.launch(Dispatchers.IO) {
            _state.value = CursorState.CHECKING
            if (!LocalEnvironmentManager.isTermuxInstalled(application) ||
                TermuxExecutionPolicy.isAppDataExecutionBlocked(application)
            ) {
                _state.value = CursorState.TERMUX_REQUIRED
                _installedVersion.value = null
                _authStatus.value = null
                refreshModelCatalog()
                return@launch
            }
            val bin = resolveBinaryPath()
            if (bin == null) {
                _state.value = CursorState.NOT_INSTALLED
                _installedVersion.value = null
                _authStatus.value = null
                refreshModelCatalog()
                return@launch
            }
            val env = combinedEnv()
            val verRes = LocalEnvironmentManager.executeCommand(
                command = "\"$bin\" --version 2>&1 || true",
                context = application,
                customEnv = env,
                timeoutSeconds = 10
            )
            _installedVersion.value = stripAnsi(verRes.output).trim().ifBlank { "installed" }

            val statusRes = LocalEnvironmentManager.executeCommand(
                command = "\"$bin\" status 2>&1 || true",
                context = application,
                customEnv = env,
                timeoutSeconds = 10
            )
            val statusClean = stripAnsi(statusRes.output).trim()
            val keyHint = when {
                !env["CURSOR_API_KEY"].isNullOrBlank() -> "CURSOR_API_KEY set"
                !env["OPENAI_API_KEY"].isNullOrBlank() && !env["OPENAI_BASE_URL"].isNullOrBlank() -> "Custom OpenAI-compatible provider ready"
                else -> null
            }
            _authStatus.value = listOfNotNull(statusClean.takeIf { it.isNotBlank() }, keyHint)
                .joinToString(" • ")
                .ifBlank { "Ready (sign in with Cursor OAuth or add API key)" }
            _state.value = CursorState.READY
            refreshModelCatalog()
        }
    }

    private fun refreshModelCatalog() {
        val customEntries = OpenagentCustomProviders.list(application)
            .filter { p -> p.enabled && p.modelId.isNotBlank() && ("cursor" in p.targetClis || "all" in p.targetClis) }
            .map { p ->
                AiModel(
                    id = p.modelId.trim(),
                    displayName = "${p.modelId.trim()} (${p.displayName})",
                    family = ModelFamily.CLAUDE,
                    description = "Custom provider: ${p.baseUrl}"
                )
            }
        val merged = (customEntries + DEFAULT_MODELS).distinctBy { it.id }
        _availableModels.value = merged
    }

    fun selectModel(modelId: String) {
        _selectedModelId.value = modelId
        prefs.edit().putString(KEY_MODEL, modelId).apply()
        val c = chat
        if (c != null) {
            val updated = c.copy(modelId = modelId)
            chat = updated
            backendScope.launch(Dispatchers.IO) {
                chats.save(updated)
                reloadList()
            }
            store.currentConversation.value = updated.toConversation()
        } else {
            store.currentConversation.value?.takeIf { it.agent == AgentKind.CURSOR }?.let {
                store.currentConversation.value = it.copy(modelId = modelId)
            }
        }
    }

    fun installCursorCli() {
        if (_isInstalling.value) return
        backendScope.launch(Dispatchers.IO) {
            _isInstalling.value = true
            _installLogs.value = listOf("$ ${Constants.CURSOR_INSTALL_COMMAND}")
            if (!LocalEnvironmentManager.isTermuxInstalled(application)) {
                _installLogs.value = _installLogs.value + "Error: Install the built-in Termux Linux environment first."
                _isInstalling.value = false
                refreshStatus()
                return@launch
            }
            val env = combinedEnv()
            val result = LocalEnvironmentManager.executeCommand(
                command = "mkdir -p \"\$HOME/.local/bin\" && ${Constants.CURSOR_INSTALL_COMMAND}",
                context = application,
                customEnv = env,
                timeoutSeconds = 240,
                onOutputLine = { rawLine ->
                    val clean = stripAnsi(rawLine).trimEnd()
                    if (clean.isNotBlank()) {
                        _installLogs.value = (_installLogs.value + clean).takeLast(120)
                    }
                }
            )
            _installLogs.value = (_installLogs.value + "[install finished with exit ${result.exitCode}]").takeLast(120)
            _isInstalling.value = false
            refreshStatus()
        }
    }

    fun launchOAuthLogin(context: Context, onStatus: (String) -> Unit = {}) {
        backendScope.launch(Dispatchers.IO) {
            val bin = resolveBinaryPath()
            if (bin == null) {
                withContext(Dispatchers.Main) { onStatus("Install Cursor CLI first.") }
                return@launch
            }
            val env = combinedEnv()
            env["NO_OPEN_BROWSER"] = "1"
            var openedBrowser = false
            withContext(Dispatchers.Main) { onStatus("Starting Cursor OAuth login…") }
            val result = LocalEnvironmentManager.executeCommand(
                command = "\"$bin\" login 2>&1",
                context = application,
                customEnv = env,
                timeoutSeconds = 90,
                onOutputLine = { line ->
                    val clean = stripAnsi(line)
                    val url = URL_REGEX.find(clean)?.value
                    if (url != null && !openedBrowser) {
                        openedBrowser = true
                        backendScope.launch(Dispatchers.Main) {
                            onStatus("Complete login in browser: $url")
                            runCatching<Unit> {
                                OpenagentFreeCliCatalog.openUrlInAppBrowser(context, url)
                            }.onFailure {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        }
                    }
                }
            )
            if (!openedBrowser) {
                val url = URL_REGEX.find(stripAnsi(result.output))?.value
                if (url != null) {
                    withContext(Dispatchers.Main) {
                        onStatus("Complete login in browser: $url")
                        OpenagentFreeCliCatalog.openUrlInAppBrowser(context, url)
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        onStatus(stripAnsi(result.output).lineSequence().lastOrNull().orEmpty().ifBlank { "Cursor login exit ${result.exitCode}" })
                    }
                }
            }
            refreshStatus()
        }
    }

    fun clearAllLocalData() {
        stopStreaming()
        chats.clearAll()
        prefs.edit().clear().apply()
        chat = null
        _conversations.value = emptyList()
        _messages.value = emptyList()
        _installLogs.value = emptyList()
        startNewChat()
    }

    // ------------------------------------------------------------------ chats

    fun loadMessages(id: String): List<ChatMessage> =
        chats.load(id)?.messages?.map { it.toChatMessage(id) }.orEmpty()

    override fun startNewChat(draft: Conversation?) {
        val id = draft?.id ?: NEW_PREFIX + UUID.randomUUID()
        chat = null
        openId = id
        val modelId = draft?.modelId?.takeIf { it.isNotBlank() } ?: _selectedModelId.value
        _selectedModelId.value = modelId
        store.currentConversation.value = draft ?: Conversation(
            id = id,
            title = "New Chat",
            modelId = modelId,
            sessionId = id,
            agent = AgentKind.CURSOR
        )
        syncStreaming()
        _isLoadingConversation.value = false
        _messages.value = emptyList()
        _conversationError.value = null
        refreshStatus()
    }

    override fun selectConversation(id: String) {
        openId = id
        chat = null
        _messages.value = emptyList()
        _conversationError.value = null
        _isLoadingConversation.value = true
        _conversations.value.find { it.id == id }?.let { conv ->
            store.currentConversation.value = conv
            if (conv.modelId.isNotBlank()) _selectedModelId.value = conv.modelId
        }
        syncStreaming()
        backendScope.launch(Dispatchers.IO) {
            val loaded = chats.load(id)
            if (openId != id) return@launch
            if (loaded == null) {
                startNewChat()
                return@launch
            }
            chat = loaded
            store.currentConversation.value = loaded.toConversation()
            if (loaded.modelId.isNotBlank()) _selectedModelId.value = loaded.modelId
            emitMessages()
            _isLoadingConversation.value = false
        }
    }

    override fun deleteConversation(id: String) {
        backendScope.launch(Dispatchers.IO) {
            chats.delete(id)
            reloadList()
        }
        if (openId == id) startNewChat()
    }

    override fun forkConversation(id: String) {
        backendScope.launch(Dispatchers.IO) {
            val src = chats.load(id) ?: return@launch
            val now = System.currentTimeMillis()
            val copy = src.copy(
                id = CHAT_PREFIX + UUID.randomUUID(),
                title = "${src.title} (fork)",
                createdAt = now,
                updatedAt = now
            )
            chats.save(copy)
            reloadList()
            selectConversation(copy.id)
        }
    }

    override fun retryConnections() {
        refreshStatus()
    }

    override fun onAppForegrounded() {
        refreshStatus()
    }

    // ------------------------------------------------------------------ streaming PTY execution

    override fun sendMessage(content: String, delivery: QueueDelivery?) {
        val text = content.trim()
        if (text.isEmpty()) return
        if (streamingId != null) {
            delivery?.rejected()
            _conversationError.value = "Wait for the current Cursor CLI turn to finish or press Stop."
            return
        }
        val conv = store.currentConversation.value?.takeIf { it.agent == AgentKind.CURSOR } ?: return
        if (delivery == null) store.attachments.value = emptyList()

        val now = System.currentTimeMillis()
        val base = chat ?: CursorStoredChat(
            id = if (conv.id.startsWith(NEW_PREFIX)) CHAT_PREFIX + conv.id.removePrefix(NEW_PREFIX) else conv.id,
            title = text.lineSequence().firstOrNull()?.take(48)?.ifBlank { "Cursor Chat" } ?: "Cursor Chat",
            modelId = _selectedModelId.value,
            createdAt = now,
            updatedAt = now,
            workspaceDir = LocalEnvironmentManager.getHomeDir(application).absolutePath
        )
        val userMsg = CursorStoredMessage(
            id = UUID.randomUUID().toString(),
            role = "user",
            content = text,
            createdAt = now
        )
        val updatedChat = base.copy(
            messages = base.messages + userMsg,
            updatedAt = now,
            modelId = _selectedModelId.value
        )
        runTurn(updatedChat, delivery)
    }

    private fun runTurn(updatedChat: CursorStoredChat, delivery: QueueDelivery?) {
        chat = updatedChat
        openId = updatedChat.id
        streamingId = updatedChat.id
        _conversationError.value = null
        chats.save(updatedChat)
        reloadList()
        store.currentConversation.value = updatedChat.toConversation()
        syncStreaming()

        val userText = updatedChat.messages.lastOrNull()?.content.orEmpty()
        val model = _selectedModelId.value.trim()
        val assistantMsgId = UUID.randomUUID().toString()
        val streamBuilder = StringBuilder()

        fun publishStream(streaming: Boolean) {
            if (openId != updatedChat.id) return
            val baseMsgs = updatedChat.messages.map { it.toChatMessage(updatedChat.id) }
            val liveMsg = ChatMessage(
                id = assistantMsgId,
                conversationId = updatedChat.id,
                role = MessageRole.ASSISTANT,
                content = streamBuilder.toString(),
                isStreaming = streaming,
                modelId = model
            )
            _messages.value = if (streaming || streamBuilder.isNotEmpty()) baseMsgs + liveMsg else baseMsgs
        }

        publishStream(streaming = true)

        turnJob = backendScope.launch(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            var failed = false
            try {
                if (!LocalEnvironmentManager.isTermuxInstalled(application) ||
                    TermuxExecutionPolicy.isAppDataExecutionBlocked(application)
                ) {
                    streamBuilder.append("Built-in Termux Linux environment is required to execute Cursor CLI.")
                    failed = true
                } else {
                    val bin = resolveBinaryPath()
                    if (bin == null) {
                        streamBuilder.append("Cursor CLI (`cursor-agent`) is not installed. Open Settings -> Cursor CLI to install.")
                        failed = true
                    } else {
                        val env = combinedEnv()
                        val homeDir = File(env.getValue("HOME")).apply { mkdirs() }
                        val tmpDir = File(env.getValue("TMPDIR")).apply { mkdirs() }
                        val promptFile = File(tmpDir, "cursor_prompt_${UUID.randomUUID()}.txt")
                        promptFile.writeText(userText)

                        val shellBin = File(LocalEnvironmentManager.getBinDir(application), "bash")
                            .takeIf { it.exists() }?.absolutePath
                            ?: File(LocalEnvironmentManager.getBinDir(application), "sh")
                                .takeIf { it.exists() }?.absolutePath
                            ?: "/system/bin/sh"

                        val modelArg = if (model.isNotBlank() && model != "auto" && model != "default") {
                            "--model \"$model\" "
                        } else {
                            ""
                        }
                        val cmd = "\"$bin\" -p $modelArg\"\$(cat '${promptFile.absolutePath}')\""
                        val pb = ProcessBuilder(shellBin, "-c", cmd)
                        pb.directory(homeDir)
                        pb.environment().putAll(env)
                        pb.redirectErrorStream(true)

                        val proc = pb.start()
                        activeProcess = proc
                        delivery?.accepted()

                        val reader = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8))
                        while (isActive) {
                            val line = reader.readLine() ?: break
                            val clean = stripAnsi(line)
                            if (streamBuilder.isNotEmpty()) streamBuilder.append('\n')
                            streamBuilder.append(clean)
                            publishStream(streaming = true)
                        }
                        val exit = proc.waitFor()
                        activeProcess = null
                        runCatching { promptFile.delete() }
                        if (exit != 0 && streamBuilder.isBlank()) {
                            streamBuilder.append("Cursor CLI exited with code $exit. Check authentication in Settings -> Cursor CLI.")
                            failed = true
                        }
                    }
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    Log.w(TAG, "Cursor CLI run failed", e)
                    if (streamBuilder.isNotEmpty()) streamBuilder.append("\n\n")
                    streamBuilder.append("Error: ${e.message ?: "Cursor CLI execution failed"}")
                    failed = true
                }
            } finally {
                activeProcess?.let { p ->
                    if (p.isAliveCompat) runCatching { p.destroyForciblyCompat() }
                }
                activeProcess = null
                val duration = System.currentTimeMillis() - startedAt
                val finalContent = streamBuilder.toString().trim().ifEmpty { "(stopped)" }
                val finalStored = updatedChat.copy(
                    messages = updatedChat.messages + CursorStoredMessage(
                        id = assistantMsgId,
                        role = "assistant",
                        content = finalContent,
                        createdAt = System.currentTimeMillis(),
                        modelId = model,
                        durationMs = duration,
                        error = failed
                    ),
                    updatedAt = System.currentTimeMillis()
                )
                chats.save(finalStored)
                if (chat?.id == finalStored.id) chat = finalStored
                if (streamingId == updatedChat.id) streamingId = null
                syncStreaming()
                reloadList()
                emitMessages()
                store.onTurnEnded(AgentKind.CURSOR, finalStored.id, failed, false)
            }
        }
    }

    private fun emitMessages() {
        val c = chat ?: return
        if (openId != c.id) return
        _messages.value = c.messages.map { it.toChatMessage(c.id) }
    }

    override fun stopStreaming() {
        turnJob?.cancel()
        activeProcess?.let { p ->
            if (p.isAliveCompat) runCatching { p.destroyForciblyCompat() }
        }
        activeProcess = null
        streamingId = null
        syncStreaming()
        emitMessages()
    }

    override suspend fun interruptForQueue(turn: QueueTurn, message: PendingMessage): Boolean {
        stopStreaming()
        return true
    }
}
