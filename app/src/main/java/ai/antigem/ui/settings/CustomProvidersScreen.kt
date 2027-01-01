package ai.antigem.ui.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Api
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.antigem.data.agent.agy.AgyProvider
import ai.antigem.data.local.CustomProviderSpec
import ai.antigem.data.local.CustomProviderTestResult
import ai.antigem.data.local.CustomProviderType
import ai.antigem.data.local.OpenagentCustomProviders
import ai.antigem.data.local.OpenagentKeyVault
import androidx.compose.material3.ButtonDefaults
import ai.antigem.i18n.L
import ai.antigem.ui.settings.connections.ConnectionCard
import ai.antigem.ui.settings.connections.ConnectionColumn
import ai.antigem.ui.settings.search.SearchableSetting
import kotlinx.coroutines.launch

private val CLI_TARGETS = listOf(
    "opencode" to "OpenCode",
    "codex" to "Codex",
    "claude" to "Claude Code",
    "deepseek" to "DeepSeek",
    "kilo" to "Kilo Code",
    "antigravity" to "Antigravity"
)

private data class BuiltInProviderPreset(
    val label: String,
    val type: CustomProviderType,
    val baseUrl: String,
    val defaultModel: String
)

private val BUILT_IN_PRESETS = listOf(
    BuiltInProviderPreset("Google Gemini", CustomProviderType.GOOGLE_COMPAT, "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash"),
    BuiltInProviderPreset("OpenAI", CustomProviderType.OPENAI_COMPAT, "https://api.openai.com/v1", "gpt-4o"),
    BuiltInProviderPreset("Anthropic", CustomProviderType.ANTHROPIC_COMPAT, "https://api.anthropic.com/v1", "claude-sonnet-4-20250514"),
    BuiltInProviderPreset("OpenRouter", CustomProviderType.OPENROUTER, "https://openrouter.ai/api/v1", "anthropic/claude-sonnet-4"),
    BuiltInProviderPreset("DeepSeek", CustomProviderType.DEEPSEEK, "https://api.deepseek.com/v1", "deepseek-chat"),
    BuiltInProviderPreset("xAI (Grok)", CustomProviderType.OPENAI_COMPAT, "https://api.x.ai/v1", "grok-3"),
    BuiltInProviderPreset("Groq", CustomProviderType.OPENAI_COMPAT, "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
    BuiltInProviderPreset("Mistral AI", CustomProviderType.OPENAI_COMPAT, "https://api.mistral.ai/v1", "mistral-large-latest"),
    BuiltInProviderPreset("Cohere", CustomProviderType.OPENAI_COMPAT, "https://api.cohere.ai/compatibility/v1", "command-a-03-2025"),
    BuiltInProviderPreset("Perplexity", CustomProviderType.OPENAI_COMPAT, "https://api.perplexity.ai", "sonar-pro"),
    BuiltInProviderPreset("Together AI", CustomProviderType.OPENAI_COMPAT, "https://api.together.xyz/v1", "meta-llama/Llama-3.3-70B-Instruct-Turbo"),
    BuiltInProviderPreset("Fireworks AI", CustomProviderType.OPENAI_COMPAT, "https://api.fireworks.ai/inference/v1", "accounts/fireworks/models/deepseek-v3"),
    BuiltInProviderPreset("Cerebras", CustomProviderType.OPENAI_COMPAT, "https://api.cerebras.ai/v1", "llama-3.3-70b"),
    BuiltInProviderPreset("SambaNova", CustomProviderType.OPENAI_COMPAT, "https://api.sambanova.ai/v1", "Meta-Llama-3.3-70B-Instruct"),
    BuiltInProviderPreset("NVIDIA NIM", CustomProviderType.OPENAI_COMPAT, "https://integrate.api.nvidia.com/v1", "meta/llama-3.1-70b-instruct"),
    BuiltInProviderPreset("GitHub Models", CustomProviderType.OPENAI_COMPAT, "https://models.inference.ai.azure.com", "gpt-4o"),
    BuiltInProviderPreset("Hugging Face", CustomProviderType.OPENAI_COMPAT, "https://router.huggingface.co/v1", "Qwen/Qwen2.5-Coder-32B-Instruct"),
    BuiltInProviderPreset("SiliconFlow", CustomProviderType.OPENAI_COMPAT, "https://api.siliconflow.cn/v1", "deepseek-ai/DeepSeek-V3"),
    BuiltInProviderPreset("Moonshot (Kimi)", CustomProviderType.OPENAI_COMPAT, "https://api.moonshot.ai/v1", "moonshot-v1-128k"),
    BuiltInProviderPreset("Zhipu GLM", CustomProviderType.OPENAI_COMPAT, "https://open.bigmodel.cn/api/paas/v4", "glm-4-plus"),
    BuiltInProviderPreset("Alibaba Qwen", CustomProviderType.OPENAI_COMPAT, "https://dashscope-intl.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
    BuiltInProviderPreset("Azure OpenAI", CustomProviderType.OPENAI_COMPAT, "https://YOUR_RESOURCE.openai.azure.com/openai/v1", "gpt-4o"),
    BuiltInProviderPreset("Ollama (Local)", CustomProviderType.CUSTOM, "http://localhost:11434/v1", "qwen2.5-coder:7b"),
    BuiltInProviderPreset("LM Studio (Local)", CustomProviderType.CUSTOM, "http://127.0.0.1:1234/v1", "local-model"),
    BuiltInProviderPreset("vLLM (Local)", CustomProviderType.CUSTOM, "http://127.0.0.1:8000/v1", "default")
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CustomProvidersScreen(onOpenAgyProvider: (() -> Unit)? = null) {
    val context = LocalContext.current
    val rev by OpenagentCustomProviders.revision.collectAsState()
    val agyState by AgyProvider.state.collectAsState()
    val providers = remember(rev) { OpenagentCustomProviders.list(context) }
    var syncTick by remember { mutableStateOf(0) }
    val syncStatus = remember(rev, syncTick, agyState.saved, agyState.enabled) {
        OpenagentCustomProviders.cliSyncStatus(context)
    }
    var editing by remember { mutableStateOf<CustomProviderSpec?>(null) }

    ConnectionColumn {
        SearchableSetting(SettingsSection.CUSTOM_PROVIDERS, L.customProviders.title) {
            ConnectionCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Outlined.Api, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
                    Column(Modifier.weight(1f)) {
                        Text(L.customProviders.title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        Text(L.customProviders.subtitle, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Button(
                    onClick = {
                        editing = CustomProviderSpec(
                            id = "",
                            displayName = "",
                            type = CustomProviderType.OPENAI_COMPAT,
                            baseUrl = CustomProviderType.OPENAI_COMPAT.defaultBaseUrl,
                            modelId = "",
                            targetClis = OpenagentCustomProviders.DEFAULT_ALL_CLI_TARGETS
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(L.customProviders.addProvider)
                }
            }
        }

        // Antigravity Official Auth & Quota Separation Card
        ConnectionCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Outlined.Cloud, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                Column(Modifier.weight(1f)) {
                    Text("Antigravity Auth & Quota Separation", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                    Text(
                        when {
                            agyState.enabled -> "Active: Gemini API Key (Google AI Studio billing — 5h & 7d Google Account quota untouched)"
                            agyState.saved -> "Active: Google Account (5h & 7d rolling quota) · Gemini API Key saved & ready"
                            else -> "Active: Google Account (5h & 7d rolling quota) · Add a Gemini API key to separate billing"
                        },
                        fontSize = 11.5.sp,
                        color = if (agyState.enabled) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (onOpenAgyProvider != null) {
                OutlinedButton(onClick = onOpenAgyProvider, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        if (agyState.enabled) "Switch Antigravity Auth / Manage Key" else "Open Antigravity Key & Quota Mode",
                        fontSize = 12.sp
                    )
                }
            }
        }

        // Live CLI Config Sync Status Card
        ConnectionCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Live CLI Sync Status", fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    OpenagentCustomProviders.syncAllToCliConfigs(context)
                    syncTick++
                    Toast.makeText(context, "Synced custom providers across all CLIs", Toast.LENGTH_SHORT).show()
                }) {
                    Icon(Icons.Outlined.Refresh, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Re-Sync All", fontSize = 11.5.sp)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                syncStatus.forEach { (cliName, ready) ->
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (ready) Color(0xFF10B981).copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            "$cliName: ${if (ready) "Ready" else "Pending"}",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (ready) Color(0xFF059669) else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        if (providers.isEmpty()) {
            ConnectionCard {
                Text(L.customProviders.emptyHint, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            providers.forEach { spec ->
                val hasKey = !OpenagentCustomProviders.getApiKey(context, spec).isNullOrBlank()
                ConnectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(spec.displayName.ifBlank { spec.type.label }, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                            Text("${spec.type.label} · ${spec.baseUrl}", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (spec.modelId.isNotBlank()) {
                                Text("Model: ${spec.modelId} · Context: ${spec.contextLength}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(
                                "${if (hasKey) "Keystore Encrypted" else "No Key"} · CLIs: ${spec.targetClis.joinToString(", ").ifBlank { "none" }}",
                                fontSize = 11.sp,
                                color = if (hasKey) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = spec.enabled,
                            onCheckedChange = { enabled ->
                                OpenagentCustomProviders.save(context, spec.copy(enabled = enabled))
                            }
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { editing = spec }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Outlined.Edit, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Edit & Test", fontSize = 12.sp)
                        }
                        IconButton(onClick = {
                            OpenagentCustomProviders.delete(context, spec.id)
                            Toast.makeText(context, "Removed ${spec.displayName}", Toast.LENGTH_SHORT).show()
                        }) {
                            Icon(Icons.Outlined.DeleteOutline, L.customProviders.delete, tint = MaterialTheme.colorScheme.error)
                        }
                    }
                    if (spec.type == CustomProviderType.GOOGLE_COMPAT && hasKey && "antigravity" in spec.targetClis) {
                        OutlinedButton(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                val key = OpenagentCustomProviders.getApiKey(context, spec).orEmpty()
                                if (key.isNotBlank()) {
                                    AgyProvider.save(key)
                                    Toast.makeText(context, "Key synced to Antigravity Hub", Toast.LENGTH_SHORT).show()
                                    onOpenAgyProvider?.invoke()
                                }
                            }
                        ) {
                            Icon(Icons.Outlined.Cloud, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Use This Key in Antigravity Hub", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        ConnectionCard {
            var confirmClearAll by remember { mutableStateOf(false) }
            OutlinedButton(
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                onClick = { confirmClearAll = true }
            ) {
                Icon(Icons.Outlined.DeleteOutline, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Clear All API Keys & Reset Local Data", fontSize = 12.5.sp)
            }
            if (confirmClearAll) {
                AlertDialog(
                    onDismissRequest = { confirmClearAll = false },
                    title = { Text("Clear All API Keys & Reset Local Data?") },
                    text = { Text("Deletes all encrypted API keys, custom providers, and resets local CLI session credentials.") },
                    confirmButton = {
                        Button(
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            onClick = {
                                confirmClearAll = false
                                OpenagentKeyVault.clearAll(context)
                                OpenagentCustomProviders.clearAll(context)
                                Toast.makeText(context, "All API keys and custom providers cleared", Toast.LENGTH_LONG).show()
                            }
                        ) { Text("Clear & Reset") }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmClearAll = false }) { Text(L.common.cancel) }
                    }
                )
            }
        }
    }

    editing?.let { initial ->
        CustomProviderEditorDialog(
            initial = initial,
            onDismiss = { editing = null },
            onSave = { updated, apiKey, syncAgy ->
                OpenagentCustomProviders.save(context, updated, apiKey)
                val syncedAgy = syncAgy && updated.type == CustomProviderType.GOOGLE_COMPAT &&
                    "antigravity" in updated.targetClis && apiKey.isNotBlank() && AgyProvider.supported()
                if (syncedAgy) {
                    AgyProvider.save(apiKey)
                }
                Toast.makeText(
                    context,
                    if (syncedAgy) "${updated.displayName} saved & linked to Antigravity Hub"
                    else "${updated.displayName} saved in Keystore",
                    Toast.LENGTH_SHORT
                ).show()
                editing = null
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomProviderEditorDialog(
    initial: CustomProviderSpec,
    onDismiss: () -> Unit,
    onSave: (CustomProviderSpec, String, Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initial.displayName) }
    var type by remember { mutableStateOf(initial.type) }
    var baseUrl by remember { mutableStateOf(initial.baseUrl) }
    var apiKey by remember {
        mutableStateOf(
            if (initial.id.isNotBlank()) OpenagentCustomProviders.getApiKey(context, initial).orEmpty() else ""
        )
    }
    var modelId by remember { mutableStateOf(initial.modelId) }
    var contextLen by remember { mutableStateOf(initial.contextLength.toString()) }
    var headersRaw by remember {
        mutableStateOf(initial.customHeaders.entries.joinToString("\n") { "${it.key}: ${it.value}" })
    }
    var targetClis by remember { mutableStateOf(initial.targetClis) }
    var syncToAgy by remember { mutableStateOf(true) }
    var presetQuery by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<CustomProviderTestResult?>(null) }

    fun parseHeaders(): Map<String, String> = headersRaw.lines()
        .mapNotNull { line ->
            val idx = line.indexOf(':')
            if (idx <= 0) null else line.substring(0, idx).trim() to line.substring(idx + 1).trim()
        }.toMap()

    fun buildSpec(): CustomProviderSpec = initial.copy(
        displayName = name.ifBlank { type.label },
        type = type,
        baseUrl = baseUrl.trim(),
        modelId = modelId.trim(),
        contextLength = contextLen.toIntOrNull()?.coerceIn(1024, 2_000_000) ?: 128_000,
        customHeaders = parseHeaders(),
        targetClis = targetClis
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id.isBlank()) L.customProviders.addProvider else initial.displayName) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Global & Local Provider Presets (${BUILT_IN_PRESETS.size} + Any Custom URL)", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                OutlinedTextField(
                    value = presetQuery,
                    onValueChange = { presetQuery = it },
                    label = { Text("Search provider presets (e.g. OpenRouter, DeepSeek, Mistral, Ollama)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                val filteredPresets = remember(presetQuery) {
                    val q = presetQuery.trim()
                    if (q.isEmpty()) BUILT_IN_PRESETS
                    else BUILT_IN_PRESETS.filter { it.label.contains(q, true) || it.baseUrl.contains(q, true) || it.defaultModel.contains(q, true) }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    filteredPresets.forEach { preset ->
                        FilterChip(
                            selected = name == preset.label && baseUrl == preset.baseUrl,
                            onClick = {
                                name = preset.label
                                type = preset.type
                                baseUrl = preset.baseUrl
                                modelId = preset.defaultModel
                            },
                            label = { Text(preset.label, fontSize = 11.sp) }
                        )
                    }
                }
                Text(L.customProviders.providerType, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CustomProviderType.entries.forEach { t ->
                        FilterChip(
                            selected = type == t,
                            onClick = {
                                val oldDefault = type.defaultBaseUrl
                                type = t
                                if (baseUrl.isBlank() || baseUrl == oldDefault) {
                                    baseUrl = t.defaultBaseUrl
                                }
                            },
                            label = { Text(t.label, fontSize = 11.sp) }
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(L.customProviders.providerName) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text(L.customProviders.baseUrl) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text(L.customProviders.apiKey) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = modelId,
                    onValueChange = { modelId = it },
                    label = { Text(L.customProviders.modelId) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = contextLen,
                    onValueChange = { contextLen = it.filter(Char::isDigit) },
                    label = { Text(L.customProviders.contextLength) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = headersRaw,
                    onValueChange = { headersRaw = it },
                    label = { Text(L.customProviders.customHeaders) },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(L.customProviders.targetClis, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val allSelected = OpenagentCustomProviders.DEFAULT_ALL_CLI_TARGETS.all { it in targetClis }
                    FilterChip(
                        selected = allSelected,
                        onClick = {
                            targetClis = if (allSelected) emptySet() else OpenagentCustomProviders.DEFAULT_ALL_CLI_TARGETS
                        },
                        label = { Text("All CLIs", fontSize = 11.sp, fontWeight = FontWeight.SemiBold) }
                    )
                    CLI_TARGETS.forEach { (id, label) ->
                        val selected = id in targetClis
                        FilterChip(
                            selected = selected,
                            onClick = {
                                targetClis = if (selected) targetClis - id else targetClis + id
                            },
                            label = { Text(label, fontSize = 11.sp) }
                        )
                    }
                }
                if (type == CustomProviderType.GOOGLE_COMPAT && "antigravity" in targetClis && apiKey.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Link to Antigravity Hub", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "Separate billing from Google 5h & 7d account quota",
                                fontSize = 10.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = syncToAgy, onCheckedChange = { syncToAgy = it })
                    }
                }
                OutlinedButton(
                    enabled = !testing,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        scope.launch {
                            testing = true
                            testResult = OpenagentCustomProviders.testConnection(context, buildSpec(), apiKey)
                            testing = false
                        }
                    }
                ) {
                    if (testing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Outlined.NetworkCheck, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (testing) L.customProviders.testing else L.customProviders.testConnection)
                }
                testResult?.let { r ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (r.ok) Color(0xFF10B981).copy(alpha = 0.14f) else MaterialTheme.colorScheme.errorContainer
                    ) {
                        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                r.message,
                                fontSize = 12.sp,
                                color = if (r.ok) Color(0xFF059669) else MaterialTheme.colorScheme.onErrorContainer
                            )
                            if (r.discoveredModels.isNotEmpty() && modelId.isBlank()) {
                                TextButton(onClick = { modelId = r.discoveredModels.first() }) {
                                    Text("Use ${r.discoveredModels.first()}", fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = baseUrl.startsWith("http://") || baseUrl.startsWith("https://"),
                onClick = { onSave(buildSpec(), apiKey, syncToAgy) }
            ) { Text(L.customProviders.save) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(L.common.cancel) }
        }
    )
}
