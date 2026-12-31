package ai.antigem.ui.cursor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.antigem.data.agent.cursor.CursorChatBackend
import ai.antigem.data.agent.cursor.CursorState
import ai.antigem.data.local.Constants
import ai.antigem.data.local.OpenagentKeyVault
import ai.antigem.ui.components.CursorAccent
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.agents.AgentCard
import ai.antigem.ui.settings.agents.AgentColumn
import ai.antigem.ui.settings.agents.AgentTarget
import ai.antigem.ui.settings.search.SearchableSetting

@Composable
fun CursorSettingsScreen(
    backend: CursorChatBackend,
    onOpenCustomProviders: () -> Unit,
    onOpenPluginHub: () -> Unit = {}
) {
    val context = LocalContext.current
    val state by backend.state.collectAsState()
    val version by backend.installedVersion.collectAsState()
    val authStatus by backend.authStatus.collectAsState()
    val isInstalling by backend.isInstalling.collectAsState()
    val installLogs by backend.installLogs.collectAsState()

    var apiKey by remember { mutableStateOf(OpenagentKeyVault.getKey(context, "CURSOR_API_KEY").orEmpty()) }
    var statusBanner by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        backend.refreshStatus()
    }

    AgentColumn {
        AgentTarget("Cursor CLI")

        SearchableSetting(
            SettingsSection.CURSOR,
            "Official cursor-agent binary",
            hint = "Install, update, OAuth login, and API key routing inside Termux Linux"
        ) {
            AgentCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = when (state) {
                                CursorState.READY -> "Installed (${version ?: "ready"})"
                                else -> state.label
                            },
                            fontWeight = FontWeight.SemiBold,
                            color = if (state == CursorState.READY) CursorAccent else MaterialTheme.colorScheme.onSurface
                        )
                        authStatus?.takeIf { it.isNotBlank() }?.let { status ->
                            Text(
                                text = status,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(onClick = { backend.refreshStatus() }) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh Cursor CLI status")
                    }
                }

                Spacer(Modifier.height(10.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { backend.installCursorCli() },
                        enabled = !isInstalling,
                        colors = ButtonDefaults.buttonColors(containerColor = CursorAccent)
                    ) {
                        if (isInstalling) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(Icons.Outlined.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.size(6.dp))
                        Text(if (state == CursorState.READY) "Reinstall / Update" else "Install Cursor CLI")
                    }

                    if (state == CursorState.READY) {
                        OutlinedButton(
                            onClick = {
                                backend.launchOAuthLogin(context) { msg ->
                                    statusBanner = msg
                                }
                            }
                        ) {
                            Icon(Icons.Outlined.Language, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Cursor OAuth Login")
                        }
                    }
                }

                Text(
                    text = "Installer command: ${Constants.CURSOR_INSTALL_COMMAND}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp)
                )

                statusBanner?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = CursorAccent,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }

                if (installLogs.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                            .padding(10.dp)
                    ) {
                        installLogs.takeLast(14).forEach { line ->
                            Text(
                                text = line,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        SearchableSetting(
            SettingsSection.CURSOR,
            "Cursor API Key (CURSOR_API_KEY)",
            hint = "Stored locally in Android Keystore and injected into PTY + Cursor chats"
        ) {
            AgentCard {
                Text("Cursor API Key & Custom Providers", fontWeight = FontWeight.SemiBold)
                Text(
                    text = "Sign in with your own Cursor Pro/Free account via OAuth above, set CURSOR_API_KEY below, or route through any Custom OpenAI-compatible provider.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("CURSOR_API_KEY") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            OpenagentKeyVault.setKey(context, "CURSOR_API_KEY", apiKey.trim())
                            backend.refreshStatus()
                            statusBanner = if (apiKey.isBlank()) "Cleared CURSOR_API_KEY" else "Saved CURSOR_API_KEY in Android Keystore"
                        }
                    ) {
                        Icon(Icons.Outlined.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Save Key")
                    }
                    OutlinedButton(onClick = onOpenCustomProviders) {
                        Text("Custom Providers (BYOK)")
                    }
                }
                TextButton(onClick = onOpenPluginHub) {
                    Text("Browse Plugins & Skills in Plugin Hub")
                }
            }
        }
    }
}
