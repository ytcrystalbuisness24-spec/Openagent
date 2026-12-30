package ai.antigem.data.plugins

import kotlinx.serialization.Serializable

@Serializable
enum class MarketplaceAgent(val cliKey: String, val label: String) {
    CODEX("codex", "Codex"),
    CLAUDE("claude", "CloudCode"),
    AGY("agy", "Antigravity"),
    DSH("dsh", "DeepSeek")
}

@Serializable
enum class UnifiedPluginKind(val label: String) {
    PLUGIN("Plugin"),
    SKILL("Skill"),
    MCP("MCP Server")
}

@Serializable
data class UnifiedPluginEntry(
    val id: String,
    val name: String,
    val author: String = "",
    val version: String = "latest",
    val description: String = "",
    val agents: List<MarketplaceAgent> = emptyList(),
    val kind: UnifiedPluginKind = UnifiedPluginKind.PLUGIN,
    val marketplace: String = "",
    val repoUrl: String = "",
    val installSpec: String = "",
    val stars: Int = 0,
    val tags: List<String> = emptyList(),
    val mcpCommandOrUrl: String = "",
    val isMcpUrl: Boolean = false
)

@Serializable
internal data class UnifiedPluginIndexCache(
    val updatedAtMs: Long = 0L,
    val items: List<UnifiedPluginEntry> = emptyList()
)

sealed class PluginInstallState {
    data object Idle : PluginInstallState()
    data class Installing(val statusText: String) : PluginInstallState()
    data object Installed : PluginInstallState()
    data class Failed(val error: String, val logs: String) : PluginInstallState()
}
