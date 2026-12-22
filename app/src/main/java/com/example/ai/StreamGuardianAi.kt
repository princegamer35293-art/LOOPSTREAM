package com.example.ai

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "StreamGuardianAi"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

enum class GuardianAutoAction {
    NONE,
    TEST_RTMPS,
    RESTART_STREAM,
    SKIP_VIDEO,
    LOWER_QUALITY_DATA_SAVER,
    REFRESH_BROADCAST,
    CLEAR_LOGS
}

data class GuardianDiagnosis(
    val severity: String,
    val summary: String,
    val rootCause: String,
    val autoAction: GuardianAutoAction,
    val recommendedSteps: List<String>
)

data class GuardianChatMessage(
    val isUser: Boolean,
    val text: String
)

object StreamGuardianAi {

    private val systemPrompt: Content = content {
        text(
            "You are LoopStream Pro's built-in AI Stream Guardian for an Android 24/7 YouTube Live RTMPS looping app. " +
                "Respond in clear, friendly Hinglish (Hindi written in English letters) mixed with exact technical terms. " +
                "Analyze live logs, bitrate, battery temperature, codec compatibility, YouTube broadcast status, and errors accurately. " +
                "Keep replies practical, concise, and actionable for a mobile-only creator."
        )
    }

    private val diagnosisSchema = Schema.obj(
        properties = mapOf(
            "severity" to Schema.enumeration(
                values = listOf("HEALTHY", "WARNING", "CRITICAL"),
                description = "Overall health level of the live stream."
            ),
            "summary" to Schema.string(
                description = "Short 1-2 sentence Hinglish summary of current stream health."
            ),
            "rootCause" to Schema.string(
                description = "Specific root cause found in logs/telemetry (or 'No issue detected')."
            ),
            "autoAction" to Schema.enumeration(
                values = GuardianAutoAction.entries.map { it.name },
                description = "Best single automatic fix action the app can execute safely right now."
            ),
            "recommendedSteps" to Schema.array(
                items = Schema.string(),
                description = "2 to 4 short actionable steps in Hinglish."
            )
        )
    )

    private fun diagnosisConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = diagnosisSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private fun chatConfig(level: ThinkingLevel) = generationConfig {
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryDiagnosisModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = diagnosisConfig(ThinkingLevel.LOW),
            systemInstruction = systemPrompt
        )
    }

    private val fallbackDiagnosisModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = diagnosisConfig(ThinkingLevel.MINIMAL),
            systemInstruction = systemPrompt
        )
    }

    private val primaryChatModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = chatConfig(ThinkingLevel.LOW),
            systemInstruction = systemPrompt
        )
    }

    private val fallbackChatModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = chatConfig(ThinkingLevel.MINIMAL),
            systemInstruction = systemPrompt
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun diagnoseStream(telemetrySnapshot: String): GuardianDiagnosis {
        val prompt = """
            Analyze this live Android YouTube RTMPS streaming snapshot and return a structured diagnosis with the best safe autoAction:

            $telemetrySnapshot

            Choose autoAction carefully:
            - REFRESH_BROADCAST if YouTube shows recording not available, broadcast stale/complete, or not visible live.
            - LOWER_QUALITY_DATA_SAVER if upload bitrate stalls/disconnects repeatedly or battery is very hot (>45C).
            - SKIP_VIDEO if current video fails/skips/has unsupported codec.
            - TEST_RTMPS if connection/DNS/socket errors appear.
            - RESTART_STREAM if state is ERROR/disconnected and playlist + key are valid.
            - CLEAR_LOGS only if no real issues exist and logs are noisy.
            - NONE if healthy or manual user action (like entering Stream Key or Google OAuth consent) is required.
        """.trimIndent()

        val rawJson = runWithFallback(primaryDiagnosisModel, fallbackDiagnosisModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString()
        }

        if (rawJson.isBlank()) {
            throw IllegalStateException("AI returned an empty diagnosis.")
        }

        val cleanedJson = rawJson.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val json = JSONObject(cleanedJson)
        val severity = json.optString("severity", "WARNING")
        val summary = json.optString("summary", "Diagnosis complete.")
        val rootCause = json.optString("rootCause", "Unknown")
        val actionStr = json.optString("autoAction", "NONE")
        val autoAction = try {
            GuardianAutoAction.valueOf(actionStr)
        } catch (_: Exception) {
            GuardianAutoAction.NONE
        }
        val stepsArr = json.optJSONArray("recommendedSteps")
        val steps = if (stepsArr != null) {
            (0 until stepsArr.length()).map { stepsArr.getString(it) }
        } else {
            emptyList()
        }

        return GuardianDiagnosis(
            severity = severity,
            summary = summary,
            rootCause = rootCause,
            autoAction = autoAction,
            recommendedSteps = steps
        )
    }

    suspend fun askGuardianStream(
        question: String,
        telemetrySnapshot: String,
        history: List<GuardianChatMessage>,
        onPartial: (String) -> Unit
    ): String {
        val chatHistory = history.takeLast(8).map { msg ->
            content(if (msg.isUser) "user" else "model") { text(msg.text) }
        }
        val enrichedPrompt = """
            User question: $question

            Current app telemetry & recent logs:
            $telemetrySnapshot
        """.trimIndent()

        return runWithFallback(primaryChatModel, fallbackChatModel) { model ->
            val chat = model.startChat(history = chatHistory)
            val buffer = StringBuilder()
            chat.sendMessageStream(enrichedPrompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onPartial(buffer.toString())
                }
            }
            buffer.toString()
        }
    }
}
