package ai.antigem.features.btw

import ai.antigem.data.agent.local.PlayDirectCloudClient
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class BtwSideCardState(
    val visible: Boolean = false,
    val question: String = "",
    val answer: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    val collapsed: Boolean = false
)

/**
 * Native `/btw <question>` side-question handler. Queries the configured model without mutating or
 * polluting the main agent's message history or context window, displaying a collapsible overlay.
 */
object BtwSideQuestionManager {
    private val _state = MutableStateFlow(BtwSideCardState())
    val state: StateFlow<BtwSideCardState> = _state.asStateFlow()

    private var activeJob: Job? = null

    fun parseQuestion(text: String): String? {
        val trimmed = text.trimStart()
        if (!trimmed.startsWith("/btw", ignoreCase = true)) return null
        val rest = trimmed.drop(4)
        if (rest.isNotEmpty() && !rest[0].isWhitespace()) return null
        return rest.trim()
    }

    fun ask(
        context: Context,
        scope: CoroutineScope,
        question: String,
        recentContextSummary: String
    ) {
        if (question.isBlank()) {
            _state.value = BtwSideCardState(
                visible = true,
                question = "/btw",
                error = "Type a quick side-question after `/btw `, e.g. `/btw what does this regex do?`"
            )
            return
        }
        activeJob?.cancel()
        _state.value = BtwSideCardState(
            visible = true,
            question = question,
            answer = "",
            loading = true,
            error = null,
            collapsed = false
        )
        val app = context.applicationContext
        activeJob = scope.launch(Dispatchers.IO) {
            val route = PlayDirectCloudClient.resolveRoute(app)
            if (route == null) {
                _state.value = _state.value.copy(
                    loading = false,
                    error = "No API key or custom provider configured yet. Add any API key in Settings → Custom Providers & Quotas to use instant /btw side-questions."
                )
                return@launch
            }
            val sysPrompt = buildString {
                appendLine("You are Openagent's quick /btw side-assistant. Answer the user's side-question concisely and accurately without modifying project files.")
                if (recentContextSummary.isNotBlank()) {
                    appendLine("Current conversation context summary:")
                    appendLine(recentContextSummary.take(1600))
                }
            }
            val acc = StringBuilder()
            runCatching {
                PlayDirectCloudClient.streamReply(
                    route = route,
                    systemPrompt = sysPrompt,
                    history = listOf("user" to question)
                ) { delta ->
                    acc.append(delta)
                    _state.value = _state.value.copy(answer = acc.toString(), loading = true)
                }
            }.onSuccess { full ->
                _state.value = _state.value.copy(answer = full.ifBlank { acc.toString() }, loading = false)
            }.onFailure { err ->
                _state.value = _state.value.copy(loading = false, error = err.message ?: "Side-question failed")
            }
        }
    }

    fun toggleCollapse() {
        _state.value = _state.value.copy(collapsed = !_state.value.collapsed)
    }

    fun dismiss() {
        activeJob?.cancel()
        _state.value = BtwSideCardState()
    }
}
