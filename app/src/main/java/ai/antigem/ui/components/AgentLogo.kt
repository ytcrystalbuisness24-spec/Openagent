package ai.antigem.ui.components

import ai.antigem.R
import ai.antigem.domain.model.AgentKind
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource

/** Android painter supplier for shared [AgentLogo] in [AgentBrand.kt] using original CLI icons. */
internal val AndroidAgentLogoPainter = AgentLogoPainter { agent, onDark ->
    val logo = when (agent) {
        AgentKind.AGY -> R.drawable.agent_logo_antigravity
        AgentKind.CLAUDE -> R.drawable.agent_logo_claude_code
        AgentKind.OPENCODE -> if (onDark) {
            R.drawable.agent_logo_opencode_on_dark
        } else {
            R.drawable.agent_logo_opencode_on_light
        }
        AgentKind.CODEX -> R.drawable.agent_logo_codex
        AgentKind.DSH -> R.drawable.agent_logo_deepseek_harness
        AgentKind.CURSOR -> R.drawable.agent_logo_cursor
        AgentKind.LOCAL -> null
    }
    logo?.let { painterResource(it) }
}
