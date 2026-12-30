package ai.antigem.ui.claude

import ai.antigem.data.local.CustomProviderSpec
import ai.antigem.data.local.CustomProviderType
import ai.antigem.data.local.OpenagentCustomProviders
import ai.antigem.data.local.OpenagentKeyVault
import ai.antigem.ui.components.AppToastHelper
import ai.antigem.ui.components.ChatToastType
import ai.antigem.ui.settings.components.SettingsActions
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.antigem.data.agent.claude.ClaudeAccountManager
import ai.antigem.ui.components.ClaudeAccent
import ai.antigem.i18n.L

/**
 * Claude sign-in: the bridge starts the CLI's OAuth flow. The browser link redirects to the CLI's local callback
 * (works when the bridge runs on this phone); the code option works everywhere (paste the code Claude shows).
 */
@Composable
fun ClaudeLoginDialog(account: ClaudeAccountManager, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val login by account.login.collectAsState()
    val busy by account.isBusy.collectAsState()
    val status by account.status.collectAsState()
    var useCode by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var openedFor by remember { mutableStateOf<String?>(null) }
    var apiKeyInput by remember { mutableStateOf("") }
    var selectedBaseUrl by remember { mutableStateOf(CustomProviderType.ANTHROPIC_COMPAT.defaultBaseUrl) }
    var selectedModel by remember { mutableStateOf("claude-sonnet-4-20250514") }

    fun open(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    // close once signed in
    LaunchedEffect(status?.auth?.loggedIn, login) {
        if (login == null && status?.auth?.loggedIn == true && openedFor != null) onDismiss()
    }
    // open the browser automatically when the flow starts
    LaunchedEffect(login?.login_id) {
        val l = login ?: return@LaunchedEffect
        if (openedFor != l.login_id && l.automatic_url.isNotBlank()) {
            openedFor = l.login_id
            open(l.automatic_url)
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (login != null) account.cancelLogin()
            onDismiss()
        },
        shape = RoundedCornerShape(18.dp),
        title = { Text(L.claude.login.signInToClaudeCode, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val l = login
                if (l == null) {
                    Text(
                        "Sign in with a free Claude account, Pro/Max subscription, or your own API key (Anthropic, OpenRouter, or custom endpoint).",
                        fontSize = 13.5.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
                    )
                    Button(
                        onClick = { account.startLogin("claudeai") },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = ClaudeAccent)
                    ) {
                        androidx.compose.material3.Icon(Icons.Outlined.WorkspacePremium, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Claude Account Sign In / Free Plan")
                    }
                    OutlinedButton(
                        onClick = { open("https://claude.ai/login?returnTo=%2Fsettings") },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        androidx.compose.material3.Icon(Icons.Outlined.OpenInBrowser, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Create Free Claude Account (Web)")
                    }
                    OutlinedButton(onClick = { account.startLogin("console") }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        androidx.compose.material3.Icon(Icons.Outlined.Key, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(L.claude.login.anthropicConsoleApiBilling)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Or paste an API Key directly (no Pro/Max plan required):",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ClaudeAccent
                    )
                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        singleLine = true,
                        label = { Text("API Key (sk-ant-... or OpenRouter/Universal)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = selectedBaseUrl,
                        onValueChange = { selectedBaseUrl = it },
                        singleLine = true,
                        label = { Text("Base URL") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = selectedModel,
                        onValueChange = { selectedModel = it },
                        singleLine = true,
                        label = { Text("Model ID") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    SettingsActions {
                        TextButton(onClick = { open("https://console.anthropic.com/settings/keys") }) {
                            Text("Get API Key", fontSize = 12.sp)
                        }
                        Button(
                            onClick = {
                                val trimmed = apiKeyInput.trim()
                                if (trimmed.isNotEmpty()) {
                                    OpenagentKeyVault.setKey(context, "ANTHROPIC_API_KEY", trimmed)
                                    val isOpenRouter = trimmed.startsWith("sk-or-") || selectedBaseUrl.contains("openrouter", ignoreCase = true)
                                    val providerType = if (isOpenRouter) CustomProviderType.OPENROUTER else CustomProviderType.ANTHROPIC_COMPAT
                                    OpenagentCustomProviders.save(
                                        context,
                                        CustomProviderSpec(
                                            id = "claude_free_api",
                                            displayName = if (isOpenRouter) "Claude via OpenRouter" else "Claude API Key",
                                            type = providerType,
                                            baseUrl = selectedBaseUrl.trim().ifBlank { providerType.defaultBaseUrl },
                                            modelId = selectedModel.trim().ifBlank { "claude-sonnet-4-20250514" },
                                            targetClis = setOf("claude")
                                        ),
                                        trimmed
                                    )
                                    account.refreshStatus()
                                    AppToastHelper.showToast("API key saved for Claude Code", ChatToastType.SUCCESS)
                                    onDismiss()
                                }
                            },
                            enabled = apiKeyInput.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = ClaudeAccent)
                        ) { Text("Save API Key", fontSize = 12.sp) }
                    }
                    if (busy) Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp).clearAndSetSemantics { }, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(L.common.starting, fontSize = 12.5.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp).clearAndSetSemantics { }, strokeWidth = 2.dp, color = ClaudeAccent)
                        Spacer(Modifier.width(10.dp))
                        Text(L.claude.login.waitingForYouToApproveIn, fontSize = 13.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    OutlinedButton(onClick = { open(l.automatic_url) }, modifier = Modifier.fillMaxWidth()) {
                        androidx.compose.material3.Icon(Icons.Outlined.OpenInBrowser, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(L.claude.login.openTheSignInPageAgain)
                    }
                    Spacer(Modifier.height(2.dp))
                    if (!useCode) {
                        TextButton(onClick = {
                            useCode = true
                            open(l.manual_url)
                        }) { Text(L.claude.login.browserCantReturnToTheApp, fontSize = 12.5.sp) }
                    } else {
                        Text(
                            L.claude.login.afterApprovingClaudeShowsACode,
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
                        )
                        OutlinedTextField(
                            value = code,
                            onValueChange = { code = it },
                            singleLine = true,
                            placeholder = { Text("code#state") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        SettingsActions {
                            OutlinedButton(onClick = { open(l.manual_url) }) { Text(L.claude.login.openCodePage, fontSize = 12.sp) }
                            Button(
                                onClick = { account.submitCode(code.trim()) },
                                enabled = code.isNotBlank(),
                                colors = ButtonDefaults.buttonColors(containerColor = ClaudeAccent)
                            ) { Text(L.claude.login.submitCode, fontSize = 12.sp) }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = {
                if (login != null) account.cancelLogin()
                onDismiss()
            }) { Text(if (login != null) L.claude.login.cancelSignIn else L.common.close) }
        }
    )
}
