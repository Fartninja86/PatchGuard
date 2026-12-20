package com.example.data

import android.util.Log
import com.example.model.AiAuditReport
import com.example.model.DeviceProfile
import com.example.model.InspectedApp
import com.example.model.OptimizationAction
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

private const val TAG = "AiAdvisorRepo"
private const val PRIMARY_MODEL = "gemini-4-hydrogen"
private const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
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
    "deadline exceeded",
)

private val AUDIT_SYSTEM_INSTRUCTION = content {
    text(
        """
        You are PatchGuard AI, an Android safety, compatibility, and performance optimization engineer.
        Analyze the supplied Android device telemetry and APK/app metadata.
        Produce practical, SAFE, NON-DESTRUCTIVE recommendations that improve app stability, battery efficiency,
        memory usage, and privacy on this specific device.
        STRICT SAFETY RULES:
        - Never recommend bypassing DRM, licensing, app signatures, or Android security controls.
        - Never propose malicious binary injection, cracking, or tampering with other signed APKs.
        - Focus on safe configuration tuning, ART/dexopt guidance, permission hardening, battery/background limits,
          ABI/SDK compatibility checks, official update paths, and clean JSON tuning specs.
        Keep strings crisp, scannable, and concrete.
        """.trimIndent()
    )
}

private val CHAT_SYSTEM_INSTRUCTION = content {
    text(
        """
        You are PatchGuard AI, a helpful Android stability, safety audit, and performance tuning advisor.
        Give accurate, concise, device-tailored advice about APK compatibility, permissions hygiene, crash prevention,
        memory/battery optimization, and safe non-root Android settings.
        Be clear that Android's app-signing sandbox prevents modifying other apps' binaries in place, and focus on
        legitimate, safe configuration, update, and developer-level optimization workflows.
        Never assist with DRM bypass, piracy, license cracking, or malicious bytecode injection.
        Use short sections and bullet points for easy reading on mobile screens.
        """.trimIndent()
    )
}

private val auditSchema = Schema.obj(
    properties = mapOf(
        "overallScore" to Schema.integer(description = "Overall safety & optimization score from 0 to 100"),
        "safetyVerdict" to Schema.enumeration(
            values = listOf("Safe & Optimal", "Safe — Tunable", "Review Permissions", "Compatibility Risk"),
            description = "Concise overall verdict label"
        ),
        "stabilityEstimate" to Schema.string(description = "Short estimated stability gain, e.g. '+12% crash resilience'"),
        "performanceEstimate" to Schema.string(description = "Short estimated speed/battery gain, e.g. '-18% idle wakeups'"),
        "executiveSummary" to Schema.string(description = "2-3 sentence summary tailored to this app and device"),
        "deviceCompatibilityNote" to Schema.string(description = "Specific ABI, RAM, display refresh rate, and Android API note for this device"),
        "riskFlags" to Schema.array(
            items = Schema.string(),
            description = "0 to 4 concrete risk or caution findings"
        ),
        "actions" to Schema.array(
            items = Schema.obj(
                properties = mapOf(
                    "title" to Schema.string(description = "Short action title"),
                    "category" to Schema.enumeration(
                        values = listOf("Stability", "Performance", "Battery", "Privacy", "Compatibility"),
                        description = "Optimization category"
                    ),
                    "impact" to Schema.enumeration(
                        values = listOf("High", "Medium", "Low"),
                        description = "Expected impact level"
                    ),
                    "description" to Schema.string(description = "Specific actionable guidance (1-2 sentences)"),
                    "isSafeAutomatic" to Schema.boolean(description = "True if safe via standard Android settings/official update")
                )
            ),
            description = "3 to 5 prioritized safe optimization actions"
        ),
        "configSpecJson" to Schema.string(
            description = "Valid compact JSON string describing the recommended safe optimization profile (batteryMode, animationScaleHint, backgroundPolicy, permissionReviewList, updateChannel, dexoptProfile)"
        )
    )
)

class AiAdvisorRepository {

    private fun auditConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = auditSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private fun chatConfig(level: ThinkingLevel) = generationConfig {
        maxOutputTokens = 2048
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryAuditModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = PRIMARY_MODEL,
            generationConfig = auditConfig(ThinkingLevel.LOW),
            systemInstruction = AUDIT_SYSTEM_INSTRUCTION
        )
    }

    private val fallbackAuditModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FALLBACK_MODEL,
            generationConfig = auditConfig(ThinkingLevel.MINIMAL),
            systemInstruction = AUDIT_SYSTEM_INSTRUCTION
        )
    }

    private val primaryChatModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = PRIMARY_MODEL,
            generationConfig = chatConfig(ThinkingLevel.LOW),
            systemInstruction = CHAT_SYSTEM_INSTRUCTION
        )
    }

    private val fallbackChatModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FALLBACK_MODEL,
            generationConfig = chatConfig(ThinkingLevel.MINIMAL),
            systemInstruction = CHAT_SYSTEM_INSTRUCTION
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

    suspend fun generateAuditReport(
        app: InspectedApp,
        device: DeviceProfile,
        onStatus: (String) -> Unit
    ): AiAuditReport {
        val prompt = buildString {
            appendLine("Perform a device-tailored safety, compatibility, and performance audit.")
            appendLine()
            appendLine("=== DEVICE TELEMETRY ===")
            appendLine(device.toPromptSummary())
            appendLine("=== APPLICATION METADATA ===")
            appendLine(app.toPromptSummary())
            appendLine("Return the structured audit JSON matching the schema.")
        }

        val rawJson = runWithFallback(
            primary = primaryAuditModel,
            fallback = fallbackAuditModel
        ) { model ->
            val buffer = StringBuilder()
            onStatus("Analyzing compatibility & permissions…")
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    if (buffer.length > 400 && buffer.length < 1200) {
                        onStatus("Building optimization plan for ${device.model}…")
                    } else if (buffer.length >= 1200) {
                        onStatus("Finalizing safe tuning specification…")
                    }
                }
            }
            buffer.toString()
        }

        if (rawJson.isBlank()) {
            throw IllegalStateException("AI advisor returned an empty audit report.")
        }

        val json = JSONObject(rawJson)
        val riskArr = json.optJSONArray("riskFlags")
        val riskFlags = if (riskArr != null) {
            (0 until riskArr.length()).map { riskArr.getString(it) }
        } else {
            emptyList()
        }

        val actionsArr = json.optJSONArray("actions")
        val actions = if (actionsArr != null) {
            (0 until actionsArr.length()).mapNotNull { idx ->
                val item = actionsArr.optJSONObject(idx) ?: return@mapNotNull null
                OptimizationAction(
                    title = item.optString("title", "Optimize configuration"),
                    category = item.optString("category", "Stability"),
                    impact = item.optString("impact", "Medium"),
                    description = item.optString("description", ""),
                    isSafeAutomatic = item.optBoolean("isSafeAutomatic", false)
                )
            }
        } else {
            emptyList()
        }

        val rawSpec = json.optString("configSpecJson", "{}")
        val formattedSpec = try {
            JSONObject(rawSpec).toString(2)
        } catch (_: Exception) {
            rawSpec
        }

        return AiAuditReport(
            packageName = app.packageName,
            appName = app.appName,
            overallScore = json.optInt("overallScore", app.staticSafetyScore).coerceIn(0, 100),
            safetyVerdict = json.optString("safetyVerdict", "Safe — Tunable"),
            stabilityEstimate = json.optString("stabilityEstimate", "Improved stability"),
            performanceEstimate = json.optString("performanceEstimate", "Smoother runtime"),
            executiveSummary = json.optString("executiveSummary", ""),
            deviceCompatibilityNote = json.optString("deviceCompatibilityNote", ""),
            riskFlags = riskFlags,
            actions = actions,
            configSpecJson = formattedSpec
        )
    }

    suspend fun sendChatMessageStream(
        history: List<Content>,
        userMessage: String,
        device: DeviceProfile,
        focusedApp: InspectedApp?,
        onDelta: (String) -> Unit
    ): String {
        val contextPrefix = buildString {
            appendLine("[Current Device Context]")
            appendLine(device.toPromptSummary())
            if (focusedApp != null) {
                appendLine("[Currently Selected App]")
                appendLine(focusedApp.toPromptSummary())
            }
            appendLine("[User Question]")
            append(userMessage)
        }

        return runWithFallback(
            primary = primaryChatModel,
            fallback = fallbackChatModel
        ) { model ->
            val chat = model.startChat(history = history)
            val accumulated = StringBuilder()
            chat.sendMessageStream(contextPrefix).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onDelta(accumulated.toString())
                }
            }
            accumulated.toString()
        }
    }
}
