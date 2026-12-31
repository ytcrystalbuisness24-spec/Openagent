package ai.antigem.data.plugins

import kotlinx.serialization.Serializable

@Serializable
enum class MarketplaceAgent(val cliKey: String, val label: String) {
    CODEX("codex", "Codex CLI"),
    CLAUDE("claude", "Claude Code"),
    AGY("agy", "Antigravity"),
    OPENCODE("opencode", "OpenCode"),
    DSH("dsh", "DeepSeek"),
    CURSOR("cursor", "Cursor CLI")
}

@Serializable
enum class UnifiedPluginKind(val label: String) {
    PLUGIN("Plugin"),
    SKILL("SKILL.md"),
    MCP("MCP Server"),
    WORKFLOW("Workflow")
}

@Serializable
data class UnifiedPluginEntry(
    val id: String,
    val name: String,
    val author: String = "",
    val version: String = "latest",
    val description: String = "",
    val category: String = "",
    val agents: List<MarketplaceAgent> = emptyList(),
    val kind: UnifiedPluginKind = UnifiedPluginKind.PLUGIN,
    val marketplace: String = "",
    val repoUrl: String = "",
    val installSpec: String = "",
    val installCommand: String = "",
    val installCount: Long = 0L,
    val stars: Int = 0,
    val isOfficial: Boolean = false,
    val archSupport: String = "arm64,x86_64",
    val tags: List<String> = emptyList(),
    val mcpCommandOrUrl: String = "",
    val isMcpUrl: Boolean = false
) {
    fun formattedPopularity(): String = when {
        installCount >= 1_000_000 -> String.format("%.1fM installs", installCount / 1_000_000.0)
        installCount >= 1_000 -> String.format("%.1fk installs", installCount / 1_000.0)
        installCount > 0 -> "$installCount installs"
        stars >= 1_000 -> String.format("%.1fk ★", stars / 1_000.0)
        stars > 0 -> "$stars ★"
        else -> ""
    }
}

sealed class PluginInstallState {
    data object Idle : PluginInstallState()
    data class Installing(val statusText: String) : PluginInstallState()
    data object Installed : PluginInstallState()
    data class Failed(val error: String, val logs: String) : PluginInstallState()
}
