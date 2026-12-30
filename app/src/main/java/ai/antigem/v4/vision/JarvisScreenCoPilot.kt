package ai.antigem.v4.vision

import ai.antigem.data.agent.local.PlayDirectCloudClient
import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

data class ScreenCoPilotState(
    val enabled: Boolean = false,
    val analyzing: Boolean = false,
    val lastGuidance: String = "",
    val framesAnalyzed: Int = 0,
    val mediaProjectionConsented: Boolean = false
)

/**
 * Jarvis Live Screen Co-Pilot: manages consented screen capture state, compresses keyframes,
 * and dispatches multimodal analysis requests to the active vision-capable model route.
 */
object JarvisScreenCoPilot {

    private val _state = MutableStateFlow(ScreenCoPilotState())
    val state: StateFlow<ScreenCoPilotState> = _state.asStateFlow()

    fun setEnabled(enabled: Boolean) {
        _state.value = _state.value.copy(enabled = enabled)
    }

    fun onProjectionConsentGranted(granted: Boolean) {
        _state.value = _state.value.copy(mediaProjectionConsented = granted, enabled = granted)
    }

    fun compressKeyframe(bitmap: Bitmap): String {
        val scaled = if (bitmap.width > 1080) {
            val h = (bitmap.height * (1080f / bitmap.width)).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, 1080, h, true)
        } else bitmap
        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 72, baos)
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    suspend fun analyzeScreenContext(
        context: Context,
        voiceQuestion: String,
        screenSummaryOrBase64: String
    ): Result<String> = withContext(Dispatchers.IO) {
        _state.value = _state.value.copy(analyzing = true)
        runCatching {
            val route = PlayDirectCloudClient.resolveRoute(context)
                ?: error("Configure an API key in Custom Providers or Openagent Key Vault to analyze screen keyframes.")
            val prompt = buildString {
                appendLine("Screen Co-Pilot voice query: $voiceQuestion")
                if (screenSummaryOrBase64.isNotBlank()) {
                    appendLine("Active UI context / compressed keyframe payload length: ${screenSummaryOrBase64.length} chars")
                    if (screenSummaryOrBase64.length <= 2000) appendLine(screenSummaryOrBase64)
                }
            }
            val reply = PlayDirectCloudClient.streamReply(
                route = route,
                systemPrompt = "You are Jarvis Live Screen Co-Pilot. Give clear, concise step-by-step guidance or UI action instructions.",
                history = listOf("user" to prompt)
            ) {}
            _state.value = _state.value.copy(
                analyzing = false,
                lastGuidance = reply,
                framesAnalyzed = _state.value.framesAnalyzed + 1
            )
            reply
        }.onFailure { err ->
            _state.value = _state.value.copy(analyzing = false, lastGuidance = err.message ?: "Co-Pilot error")
        }
    }
}
