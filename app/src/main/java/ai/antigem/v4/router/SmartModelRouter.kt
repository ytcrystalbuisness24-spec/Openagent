package ai.antigem.v4.router

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class RoutedTier(val label: String) {
    LOCAL_ON_DEVICE("Local On-Device LLM (Lightweight / Offline)"),
    CLOUD_CLI_API("Cloud CLI / High-Reasoning Model")
}

data class RouterDecision(
    val tier: RoutedTier,
    val reason: String
)

/**
 * Hybrid Smart Model Router: directs quick searches, regexes, summaries, or offline queries to
 * lightweight on-device weights, while escalating multi-file coding and reasoning to Cloud CLI/APIs.
 */
object SmartModelRouter {

    private const val PREFS = "openagent_smart_router"
    private const val KEY_ENABLED = "smart_router_enabled"

    private val _enabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _lastDecision = MutableStateFlow<RouterDecision?>(null)
    val lastDecision: StateFlow<RouterDecision?> = _lastDecision.asStateFlow()

    private val lightKeywords = setOf("regex", "summarize", "summary", "search", "grep", "find file", "format", "explain line")
    private val heavyKeywords = setOf("refactor", "architecture", "build", "apk", "multi-file", "debug", "implement", "gradle", "fix bug")

    fun init(context: Context) {
        _enabled.value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)
    }

    fun setEnabled(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, on).apply()
        _enabled.value = on
    }

    fun route(prompt: String, hasLocalModel: Boolean, isNetworkConnected: Boolean): RouterDecision {
        val lower = prompt.lowercase()
        val decision = when {
            !isNetworkConnected && hasLocalModel ->
                RouterDecision(RoutedTier.LOCAL_ON_DEVICE, "Offline mode — using local model")
            !_enabled.value ->
                RouterDecision(RoutedTier.CLOUD_CLI_API, "Smart router disabled — using primary CLI/API")
            hasLocalModel && prompt.length < 180 && lightKeywords.any { it in lower } && heavyKeywords.none { it in lower } ->
                RouterDecision(RoutedTier.LOCAL_ON_DEVICE, "Lightweight query routed locally")
            else ->
                RouterDecision(RoutedTier.CLOUD_CLI_API, "Complex reasoning / coding routed to Cloud CLI/API")
        }
        _lastDecision.value = decision
        return decision
    }
}
