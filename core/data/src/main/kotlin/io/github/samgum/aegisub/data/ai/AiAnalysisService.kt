package io.github.samgum.aegisub.data.ai

import android.os.Build
import io.github.samgum.aegisub.data.settings.UserSettings
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.sgmy.AssTagProtector
import io.github.samgum.aegisub.domain.sgmy.ChineseConverter
import io.github.samgum.aegisub.domain.time.SubTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToLong

/**
 * SGMY AI 字幕分析、多行批量翻译、多行智能校对与 Whisper 语音打轴全套服务
 * （完整复刻 samgum/Aegisub `ai_client.cpp`、`dialog_ai_analysis.cpp`、`dialog_ai_translate.cpp`、`dialog_ai_review.cpp`、`dialog_ai_timing.cpp`）：
 * - 内置与桌面 SGMY 对齐的 OpenAI 兼容服务商预设
 * - API Key 默认仅驻留内存会话（`sessionApiKey`），绝不落盘明文泄漏；本地端点（Ollama / LM Studio / whisper.cpp）免 Key 直连
 * - 支持 `aiThinking` 深度推理控制，自动提取 `reasoning_content` 并彻底剥离 `<think>...</think>`，绝不污染字幕正文
 * - 支持 `fetchModels` 动态拉取模型列表
 * - 支持 `translateBatch`（基于 [AssTagProtector] 确定性 `⟦i⟧` 占位保护的分块 JSON 批量字幕翻译与 4 种合并模式）
 * - 支持 `reviewBatch`（多行字幕校对审阅，输出可逐条采纳的 [AiReviewIssue] 列表并无损保留 ASS 标签）
 * - 支持 `transcribeAudioWhisper`（`multipart/form-data` 调用 `/audio/transcriptions` `verbose_json`，支持逐词 `{\kf}` 卡拉OK打轴）
 *
 * @author 伤感咩吖
 */
@Singleton
class AiAnalysisService @Inject constructor() {

    data class ProviderPreset(
        val name: String,
        val baseUrl: String,
        val defaultModel: String,
    )

    enum class TaskMode {
        GRAMMAR_ANALYSIS,
        TRANSLATE_LINE,
        POLISH_SUBTITLE,
    }

    /**
     * 可预期失败的类别。UI 层按 [AiTaskException.kind] 映射为本地化字符串资源（保持枚举项集合不变以保证既有 exhaustive when 兼容）。
     */
    enum class ErrorKind { NO_API_KEY, EMPTY_INPUT, EMPTY_RESPONSE }

    class AiTaskException(val kind: ErrorKind, message: String) : Exception(message)

    enum class BatchMergeMode {
        REPLACE,
        BILINGUAL_BOTTOM,
        BILINGUAL_TOP,
        DUPLICATE_TRACK,
    }

    data class BatchTranslateOptions(
        val sourceLang: String = "Auto-detect",
        val targetLang: String = "",
        val glossary: String = "",
        val instructions: String = "",
        val batchSize: Int = 20,
        val contextWindow: Int = 3,
        val mergeMode: BatchMergeMode = BatchMergeMode.REPLACE,
        val selectedIds: Set<Long> = emptySet(),
        val preserveAssTags: Boolean = true,
        val duplicateStyle: String? = null,
    )

    data class BatchTranslateResult(
        val events: List<AssEvent>,
        val translatedCount: Int,
        val skippedCount: Int,
    )

    data class AiReviewIssue(
        val eventId: Long,
        val rowNumber: Int,
        val originalText: String,
        val suggestedText: String,
        val reason: String,
    )

    data class BatchReviewOptions(
        val language: String = "",
        val instructions: String = "",
        val batchSize: Int = 25,
        val selectedIds: Set<Long> = emptySet(),
    )

    data class WhisperTranscribeOptions(
        val model: String = "whisper-1",
        val fileName: String = "audio.wav",
        val language: String = "",
        val prompt: String = "",
        val wordKaraoke: Boolean = true,
        val timeOffsetMs: Long = 0L,
        val style: String = "Default",
    )

    companion object {
        val PRESETS = listOf(
            ProviderPreset("DeepSeek", "https://api.deepseek.com", "deepseek-chat"),
            ProviderPreset("OpenRouter", "https://openrouter.ai/api/v1", "deepseek/deepseek-chat"),
            ProviderPreset("Gemini (OpenAI 兼容)", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash"),
            ProviderPreset("阿里云百炼 (DashScope)", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
            ProviderPreset("自定义 OpenAI 兼容端点", "https://api.openai.com/v1", "gpt-4o-mini"),
        )

        fun isLocalEndpoint(baseUrl: String): Boolean {
            val lower = baseUrl.trim().lowercase(Locale.ROOT)
            return "://127.0.0.1" in lower ||
                "://localhost" in lower ||
                "://[::1]" in lower ||
                "://10.0.2.2" in lower
        }

        private fun stripKnownEndpointSuffix(baseUrl: String): String {
            var s = baseUrl.trim().trimEnd('/')
            for (suffix in listOf("/chat/completions", "/audio/transcriptions", "/models")) {
                if (s.endsWith(suffix, ignoreCase = true)) {
                    s = s.substring(0, s.length - suffix.length).trimEnd('/')
                }
            }
            return s
        }

        internal fun resolveChatEndpoint(baseUrl: String): String {
            val trimmed = baseUrl.trim().trimEnd('/')
            return if (trimmed.endsWith("/chat/completions", ignoreCase = true)) {
                trimmed
            } else {
                "${stripKnownEndpointSuffix(trimmed)}/chat/completions"
            }
        }

        internal fun resolveModelsEndpoint(baseUrl: String): String {
            val trimmed = baseUrl.trim().trimEnd('/')
            return if (trimmed.endsWith("/models", ignoreCase = true)) {
                trimmed
            } else {
                "${stripKnownEndpointSuffix(trimmed)}/models"
            }
        }

        internal fun resolveAudioTranscriptionsEndpoint(baseUrl: String): String {
            val trimmed = baseUrl.trim().trimEnd('/')
            return if (trimmed.endsWith("/audio/transcriptions", ignoreCase = true)) {
                trimmed
            } else {
                "${stripKnownEndpointSuffix(trimmed)}/audio/transcriptions"
            }
        }

        /**
         * 解析 OpenAI Whisper `verbose_json` 响应为 [AssEvent] 列表；当包含 `words` 且 [wordKaraoke] 为 true 时自动生成 `{\kf}` 逐词卡拉OK标签。
         */
        fun parseWhisperVerboseJson(
            rawJson: String,
            wordKaraoke: Boolean = true,
            timeOffsetMs: Long = 0L,
            style: String = "Default",
        ): List<AssEvent> {
            val root = JSONObject(rawJson)
            val topWords = parseTimedWords(root.optJSONArray("words"))
            val segArray = root.optJSONArray("segments")
            val out = mutableListOf<AssEvent>()

            if (segArray != null && segArray.length() > 0) {
                for (i in 0 until segArray.length()) {
                    val seg = segArray.optJSONObject(i) ?: continue
                    val startSec = seg.optDouble("start", 0.0).let { if (it.isFinite() && it >= 0.0) it else 0.0 }
                    val endSec = seg.optDouble("end", startSec + 2.0).let { if (it.isFinite() && it > startSec) it else startSec + 2.0 }
                    val segStartMs = (startSec * 1_000.0).roundToLong() + timeOffsetMs
                    val segEndMs = ((endSec * 1_000.0).roundToLong() + timeOffsetMs).coerceAtLeast(segStartMs + 50L)
                    val segText = seg.optString("text", "").trim()

                    val segWords = parseTimedWords(seg.optJSONArray("words")).ifEmpty {
                        if (topWords.isEmpty()) emptyList()
                        else topWords.filter { w ->
                            val wMid = (w.startMs + w.endMs) / 2L
                            wMid in (startSec * 1_000.0).roundToLong()..(endSec * 1_000.0).roundToLong()
                        }
                    }

                    val finalText = if (wordKaraoke && segWords.isNotEmpty()) {
                        buildKaraokeFromWords(segWords, segStartMs - timeOffsetMs, segEndMs - timeOffsetMs)
                    } else {
                        segText
                    }
                    if (finalText.isBlank()) continue

                    val rowIdx = out.size
                    out += AssEvent(
                        id = rowIdx.toLong(),
                        row = rowIdx,
                        start = SubTime.ofMillis(segStartMs.coerceAtLeast(0L)),
                        end = SubTime.ofMillis(segEndMs.coerceAtLeast(0L)),
                        style = style,
                        text = AssEvent.serializeText(finalText),
                    )
                }
                return out
            }

            if (wordKaraoke && topWords.isNotEmpty()) {
                val firstStart = topWords.first().startMs + timeOffsetMs
                val lastEnd = (topWords.last().endMs + timeOffsetMs).coerceAtLeast(firstStart + 100L)
                val kfText = buildKaraokeFromWords(topWords, topWords.first().startMs, topWords.last().endMs)
                if (kfText.isNotBlank()) {
                    out += AssEvent(
                        id = 0L,
                        row = 0,
                        start = SubTime.ofMillis(firstStart.coerceAtLeast(0L)),
                        end = SubTime.ofMillis(lastEnd.coerceAtLeast(0L)),
                        style = style,
                        text = AssEvent.serializeText(kfText),
                    )
                }
                return out
            }

            val fullText = root.optString("text", "").trim()
            if (fullText.isNotEmpty()) {
                val durSec = root.optDouble("duration", 5.0).let { if (it.isFinite() && it > 0.0) it else 5.0 }
                val startMs = timeOffsetMs.coerceAtLeast(0L)
                val endMs = (startMs + (durSec * 1_000.0).roundToLong()).coerceAtLeast(startMs + 200L)
                out += AssEvent(
                    id = 0L,
                    row = 0,
                    start = SubTime.ofMillis(startMs),
                    end = SubTime.ofMillis(endMs),
                    style = style,
                    text = AssEvent.serializeText(fullText),
                )
            }
            return out
        }

        private data class TimedWord(val word: String, val startMs: Long, val endMs: Long)

        private fun parseTimedWords(arr: JSONArray?): List<TimedWord> {
            if (arr == null || arr.length() == 0) return emptyList()
            val list = ArrayList<TimedWord>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val text = obj.optString("word", obj.optString("text", ""))
                if (text.isBlank()) continue
                val s = (obj.optDouble("start", 0.0).coerceAtLeast(0.0) * 1_000.0).roundToLong()
                val e = (obj.optDouble("end", s / 1_000.0 + 0.2) * 1_000.0).roundToLong().coerceAtLeast(s + 10L)
                list += TimedWord(text, s, e)
            }
            return list
        }

        private fun buildKaraokeFromWords(words: List<TimedWord>, segStartMs: Long, segEndMs: Long): String {
            val sb = StringBuilder()
            var cursorMs = minOf(segStartMs, words.first().startMs)
            for (i in words.indices) {
                val w = words[i]
                if (w.startMs > cursorMs + 20L) {
                    val gapCs = ((w.startMs - cursorMs) + 5L) / 10L
                    if (gapCs > 0L) sb.append("{\\kf").append(gapCs).append('}')
                }
                val nextStart = words.getOrNull(i + 1)?.startMs ?: maxOf(w.endMs, segEndMs)
                val endMs = minOf(maxOf(w.endMs, w.startMs + 20L), maxOf(w.endMs, nextStart))
                val durCs = (((endMs - w.startMs) + 5L) / 10L).coerceAtLeast(1L)
                val piece = if (i > 0 && !w.word.startsWith(" ") && w.word.first().code < 0x80 &&
                    words[i - 1].word.last().code < 0x80
                ) {
                    " ${w.word}"
                } else {
                    w.word
                }
                sb.append("{\\kf").append(durCs).append('}').append(piece)
                cursorMs = endMs
            }
            return sb.toString().trim()
        }
    }

    @Volatile
    var sessionApiKey: String = ""

    private val cache = ConcurrentHashMap<String, String>()

    private data class ChatCompletionReply(
        val content: String,
        val reasoning: String,
    )

    private fun resolveKeyOrFail(baseUrl: String, overrideApiKey: String?): String {
        val key = (overrideApiKey ?: sessionApiKey).trim()
        if (key.isEmpty() && !isLocalEndpoint(baseUrl)) {
            throw AiTaskException(ErrorKind.NO_API_KEY, "API Key missing (enter it in AI settings; kept in memory only)")
        }
        return key
    }

    private fun performChatCompletion(
        settings: UserSettings,
        apiKey: String,
        systemPrompt: String,
        userPrompt: String,
        readTimeoutMs: Int = 90_000,
    ): ChatCompletionReply {
        val endpoint = resolveChatEndpoint(settings.aiBaseUrl)
        val modelId = settings.aiModel.ifBlank { "deepseek-chat" }.trim()
        val lowerModel = modelId.lowercase(Locale.ROOT)
        val lowerUrl = settings.aiBaseUrl.lowercase(Locale.ROOT)
        val isOSeries = lowerModel.startsWith("o1") || lowerModel.startsWith("o3") || lowerModel.startsWith("o4") ||
            "/o1" in lowerModel || "/o3" in lowerModel || "/o4" in lowerModel

        var includeThinkingHints = settings.aiThinking
        var includeTemperature = !isOSeries
        var useMaxCompletionTokens = isOSeries

        var lastStatus = 0
        var lastBody = ""

        for (attempt in 0 until 2) {
            val payload = JSONObject().apply {
                put("model", modelId)
                if (includeTemperature) {
                    put("temperature", settings.aiTemperature.toDouble())
                }
                if (useMaxCompletionTokens) {
                    put("max_completion_tokens", settings.aiMaxTokens)
                } else {
                    put("max_tokens", settings.aiMaxTokens)
                }
                if (includeThinkingHints) {
                    when {
                        "deepseek.com" in lowerUrl -> put("thinking", JSONObject().put("type", "enabled"))
                        "dashscope.aliyuncs.com" in lowerUrl -> put("enable_thinking", true)
                        else -> put("reasoning_effort", "medium")
                    }
                }
                put(
                    "messages",
                    JSONArray().apply {
                        put(JSONObject().put("role", "system").put("content", systemPrompt))
                        put(JSONObject().put("role", "user").put("content", userPrompt))
                    },
                )
            }

            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20_000
                readTimeout = readTimeoutMs
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                if (apiKey.isNotEmpty()) {
                    setRequestProperty("Authorization", "Bearer $apiKey")
                }
            }

            val (code, rawResp) = try {
                conn.outputStream.use { os ->
                    os.write(payload.toString().toByteArray(StandardCharsets.UTF_8))
                }
                val statusCode = conn.responseCode
                val body = (if (statusCode in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
                statusCode to body
            } finally {
                conn.disconnect()
            }

            lastStatus = code
            lastBody = rawResp

            if (code in 200..299) {
                return extractChatReply(rawResp)
            }

            // 若网关不支持 thinking / reasoning_effort / temperature / max_tokens 字段，自动剥离兼容参数重试一次
            if ((code == 400 || code == 422) && attempt == 0) {
                val lowerErr = rawResp.lowercase(Locale.ROOT)
                var adjusted = false
                if (includeThinkingHints && ("thinking" in lowerErr || "reasoning" in lowerErr)) {
                    includeThinkingHints = false
                    adjusted = true
                }
                if (!useMaxCompletionTokens && "max_completion_tokens" in lowerErr) {
                    useMaxCompletionTokens = true
                    adjusted = true
                }
                if (includeTemperature && "temperature" in lowerErr) {
                    includeTemperature = false
                    adjusted = true
                }
                if (adjusted) continue
            }

            error("HTTP $code: ${rawResp.take(400)}")
        }

        error("HTTP $lastStatus: ${lastBody.take(400)}")
    }

    private fun extractChatReply(rawJson: String): ChatCompletionReply {
        val json = JSONObject(rawJson)
        val msg = json.optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("message")

        val reasoning = msg?.optString("reasoning_content", "")?.trim().orEmpty()
        var content = ""
        if (msg != null) {
            val contentAny = msg.opt("content")
            content = when (contentAny) {
                is String -> contentAny.trim()
                is JSONArray -> buildString {
                    for (i in 0 until contentAny.length()) {
                        val part = contentAny.optJSONObject(i)
                        val t = part?.optString("text", "").orEmpty()
                        if (t.isNotEmpty()) append(t)
                    }
                }.trim()
                else -> ""
            }
        }
        val strippedContent = AssTagProtector.stripThinkBlocks(content)
        if (strippedContent.isEmpty() && reasoning.isEmpty()) {
            throw AiTaskException(ErrorKind.EMPTY_RESPONSE, "AI returned empty content")
        }
        return ChatCompletionReply(
            content = strippedContent,
            reasoning = reasoning,
        )
    }

    suspend fun runTask(
        subtitleText: String,
        contextLines: List<String> = emptyList(),
        mode: TaskMode = TaskMode.GRAMMAR_ANALYSIS,
        settings: UserSettings,
        overrideApiKey: String? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        val key = try {
            resolveKeyOrFail(settings.aiBaseUrl, overrideApiKey)
        } catch (e: AiTaskException) {
            return@withContext Result.failure(e)
        }
        if (subtitleText.isBlank()) {
            return@withContext Result.failure(AiTaskException(ErrorKind.EMPTY_INPUT, "Subtitle line is empty"))
        }

        val contextKey = contextLines.joinToString("\u001F")
        val cacheKey = "${mode.name}|${settings.aiBaseUrl}|${settings.aiModel}|${settings.aiTargetLang}|${settings.aiThinking}|$contextKey|$subtitleText"
        if (settings.aiCacheSession) {
            cache[cacheKey]?.let { return@withContext Result.success(it) }
        }

        val protectedLine = if (mode == TaskMode.TRANSLATE_LINE) AssTagProtector.protect(subtitleText) else null

        val systemPrompt = when (mode) {
            TaskMode.GRAMMAR_ANALYSIS ->
                "You are an expert subtitle linguist and translator in Aegisub SGMY. " +
                    "Explain the grammar, vocabulary, idioms, tone, and natural ${settings.aiTargetLang} translation " +
                    "of the given subtitle line concisely and clearly in ${settings.aiTargetLang}."
            TaskMode.TRANSLATE_LINE ->
                "You are a professional subtitle translator in Aegisub SGMY. " +
                    "Translate the subtitle line into natural, concise ${settings.aiTargetLang} suitable for on-screen subtitles. " +
                    "Keep every placeholder token like ⟦0⟧, ⟦1⟧ verbatim in its proper position. " +
                    "Output ONLY the translated subtitle line without explanations."
            TaskMode.POLISH_SUBTITLE ->
                "You are a senior subtitle editor in Aegisub SGMY. " +
                    "Check for typos, awkward phrasing, punctuation issues, or excessive length, and provide a polished version " +
                    "plus a 1-sentence note in ${settings.aiTargetLang}. Preserve ASS {...} tags."
        }

        val targetInput = protectedLine?.maskedText ?: subtitleText
        val userPrompt = buildString {
            if (contextLines.isNotEmpty()) {
                appendLine("Surrounding context lines:")
                contextLines.forEach { appendLine("- $it") }
                appendLine()
            }
            append("Target subtitle line:\n$targetInput")
        }

        runCatching {
            val reply = performChatCompletion(settings, key, systemPrompt, userPrompt)
            val finalOutput = when {
                protectedLine != null -> {
                    val raw = reply.content.ifEmpty { throw AiTaskException(ErrorKind.EMPTY_RESPONSE, "AI returned empty translation") }
                    AssTagProtector.restore(raw, protectedLine)
                }
                reply.content.isNotEmpty() -> AssTagProtector.stripThinkBlocks(reply.content)
                mode == TaskMode.GRAMMAR_ANALYSIS && settings.aiThinking && reply.reasoning.isNotEmpty() -> reply.reasoning
                else -> throw AiTaskException(ErrorKind.EMPTY_RESPONSE, "AI returned empty content")
            }
            if (finalOutput.isEmpty()) {
                throw AiTaskException(ErrorKind.EMPTY_RESPONSE, "AI returned empty content")
            }
            if (settings.aiCacheSession) {
                cache[cacheKey] = finalOutput
            }
            finalOutput
        }
    }

    /** 拉取 OpenAI 兼容端点 `/models` 可用模型 ID 列表。 */
    suspend fun fetchModels(
        settings: UserSettings,
        overrideApiKey: String? = null,
    ): Result<List<String>> = fetchModels(
        baseUrl = settings.aiBaseUrl,
        apiKey = (overrideApiKey ?: sessionApiKey).trim(),
    )

    suspend fun fetchModels(
        baseUrl: String,
        apiKey: String = sessionApiKey,
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val key = apiKey.trim()
            if (key.isEmpty() && !isLocalEndpoint(baseUrl)) {
                throw AiTaskException(ErrorKind.NO_API_KEY, "API Key missing")
            }
            val url = resolveModelsEndpoint(baseUrl)
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 20_000
                setRequestProperty("Accept", "application/json")
                if (key.isNotEmpty()) {
                    setRequestProperty("Authorization", "Bearer $key")
                }
            }
            val (code, body) = try {
                val sc = conn.responseCode
                val text = (if (sc in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
                sc to text
            } finally {
                conn.disconnect()
            }
            if (code !in 200..299) {
                error("HTTP $code: ${body.take(400)}")
            }
            val root = JSONObject(body)
            val models = sortedSetOf<String>()
            val dataArr = root.optJSONArray("data")
            if (dataArr != null) {
                for (i in 0 until dataArr.length()) {
                    val id = dataArr.optJSONObject(i)?.optString("id", "")?.trim().orEmpty()
                    if (id.isNotEmpty()) models += id
                }
            }
            val geminiArr = root.optJSONArray("models")
            if (models.isEmpty() && geminiArr != null) {
                for (i in 0 until geminiArr.length()) {
                    val name = geminiArr.optJSONObject(i)?.optString("name", "")?.trim()?.removePrefix("models/").orEmpty()
                    if (name.isNotEmpty()) models += name
                }
            }
            models.toList()
        }
    }

    /**
     * 多行分块批量 AI 翻译（复刻 `dialog_ai_translate.cpp`）：
     * - 采用 JSON 数组 `[{"id":0,"text":"..."}]` 协议与 [AssTagProtector] `⟦i⟧` 标签确定性保护
     * - 支持术语表、上下文窗口、进度回调、中途取消，以及覆盖/双语上下/双轨 4 种合并输出模式
     */
    suspend fun translateBatch(
        events: List<AssEvent>,
        settings: UserSettings,
        options: BatchTranslateOptions = BatchTranslateOptions(),
        overrideApiKey: String? = null,
        onProgress: ((done: Int, total: Int) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null,
    ): Result<BatchTranslateResult> = withContext(Dispatchers.IO) {
        runCatching {
            val key = resolveKeyOrFail(settings.aiBaseUrl, overrideApiKey)
            val selectionOnly = options.selectedIds.isNotEmpty()
            val targetIndices = events.indices.filter { idx ->
                val e = events[idx]
                !e.comment && (!selectionOnly || e.id in options.selectedIds) && e.strippedText.isNotBlank()
            }
            if (targetIndices.isEmpty()) {
                return@runCatching BatchTranslateResult(events, translatedCount = 0, skippedCount = events.size)
            }

            val targetLang = options.targetLang.ifBlank { settings.aiTargetLang }.ifBlank { "Chinese" }
            val chunkSize = options.batchSize.coerceIn(1, 100)
            val ctxWindow = options.contextWindow.coerceIn(0, 10)
            val translatedByEventIdx = HashMap<Int, String>(targetIndices.size * 2)

            val systemPrompt = buildString {
                append("You are a professional subtitle translator in Aegisub SGMY. ")
                append("Translate each subtitle item from ${options.sourceLang} into natural, concise $targetLang. ")
                append("Preserve every placeholder token like ⟦0⟧, ⟦1⟧ verbatim in its corresponding grammatical position. ")
                append("Return ONLY a valid JSON array of objects [{\"id\": <number>, \"text\": \"<translated>\"}] with the exact same IDs.")
                if (options.glossary.isNotBlank()) {
                    append("\nGlossary / Terminology:\n").append(options.glossary.trim())
                }
                if (options.instructions.isNotBlank()) {
                    append("\nAdditional Instructions:\n").append(options.instructions.trim())
                }
            }

            var processed = 0
            val total = targetIndices.size
            onProgress?.invoke(0, total)

            for (chunk in targetIndices.chunked(chunkSize)) {
                ensureActive()
                if (isCancelled?.invoke() == true) throw CancellationException("Batch translation cancelled")

                val protectedList = chunk.map { idx ->
                    val ev = events[idx]
                    if (options.preserveAssTags) {
                        AssTagProtector.protect(ev.text)
                    } else {
                        AssTagProtector.ProtectedLine(ev.strippedText.trim(), emptyList())
                    }
                }

                val firstGlobal = chunk.first()
                val lastGlobal = chunk.last()
                val beforeCtx = ((firstGlobal - ctxWindow).coerceAtLeast(0) until firstGlobal)
                    .mapNotNull { i -> events[i].takeIf { !it.comment && it.strippedText.isNotBlank() }?.strippedText }
                val afterCtx = ((lastGlobal + 1)..(lastGlobal + ctxWindow).coerceAtMost(events.lastIndex))
                    .mapNotNull { i -> events[i].takeIf { !it.comment && it.strippedText.isNotBlank() }?.strippedText }

                val reqArray = JSONArray()
                chunk.indices.forEach { localIdx ->
                    reqArray.put(
                        JSONObject()
                            .put("id", localIdx)
                            .put("text", protectedList[localIdx].maskedText),
                    )
                }

                val userPrompt = buildString {
                    if (beforeCtx.isNotEmpty()) {
                        appendLine("Preceding context (for reference only, do NOT include in output):")
                        beforeCtx.forEach { appendLine("- $it") }
                        appendLine()
                    }
                    appendLine("Subtitle batch JSON to translate:")
                    appendLine(reqArray.toString())
                    if (afterCtx.isNotEmpty()) {
                        appendLine()
                        appendLine("Following context (for reference only, do NOT include in output):")
                        afterCtx.forEach { appendLine("- $it") }
                    }
                }

                val reply = performChatCompletion(settings, key, systemPrompt, userPrompt, readTimeoutMs = 120_000)
                val parsedMap = parseIdTextJsonMap(reply.content)

                chunk.forEachIndexed { localIdx, globalEventIdx ->
                    val rawTrans = parsedMap[localIdx]?.takeIf { it.isNotBlank() } ?: return@forEachIndexed
                    val restored = if (options.preserveAssTags) {
                        AssTagProtector.restore(rawTrans, protectedList[localIdx])
                    } else {
                        AssTagProtector.stripMarkdownFences(AssTagProtector.stripThinkBlocks(rawTrans))
                            .replace("\r\n", "\\N")
                            .replace("\r", "\\N")
                            .replace("\n", "\\N")
                            .trim()
                    }
                    if (restored.isNotEmpty()) {
                        translatedByEventIdx[globalEventIdx] = restored
                    }
                }

                processed += chunk.size
                onProgress?.invoke(processed, total)
            }

            var nextId = (events.maxOfOrNull { it.id } ?: 0L) + 1L
            val mergedEvents = ArrayList<AssEvent>(events.size + translatedByEventIdx.size)
            events.forEachIndexed { idx, ev ->
                val tr = translatedByEventIdx[idx]
                if (tr == null) {
                    mergedEvents += ev
                } else {
                    when (options.mergeMode) {
                        BatchMergeMode.REPLACE -> mergedEvents += ev.copy(text = tr)
                        BatchMergeMode.BILINGUAL_BOTTOM -> mergedEvents += ev.copy(text = "${ev.text}\\N$tr")
                        BatchMergeMode.BILINGUAL_TOP -> mergedEvents += ev.copy(text = "$tr\\N${ev.text}")
                        BatchMergeMode.DUPLICATE_TRACK -> {
                            mergedEvents += ev
                            mergedEvents += ev.copy(
                                id = nextId++,
                                style = options.duplicateStyle ?: ev.style,
                                text = tr,
                            )
                        }
                    }
                }
            }

            BatchTranslateResult(
                events = mergedEvents,
                translatedCount = translatedByEventIdx.size,
                skippedCount = events.size - translatedByEventIdx.size,
            )
        }
    }

    /**
     * 多行分块 AI 校对审阅（复刻 `dialog_ai_review.cpp`）：
     * 返回包含原文本、保留完整 ASS 特效标签的建议文本与修改原因的 [AiReviewIssue] 列表，供用户逐条或全部采纳。
     */
    suspend fun reviewBatch(
        events: List<AssEvent>,
        settings: UserSettings,
        options: BatchReviewOptions = BatchReviewOptions(),
        overrideApiKey: String? = null,
        onProgress: ((done: Int, total: Int) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null,
    ): Result<List<AiReviewIssue>> = withContext(Dispatchers.IO) {
        runCatching {
            val key = resolveKeyOrFail(settings.aiBaseUrl, overrideApiKey)
            val selectionOnly = options.selectedIds.isNotEmpty()
            val targetIndices = events.indices.filter { idx ->
                val e = events[idx]
                !e.comment && (!selectionOnly || e.id in options.selectedIds) && e.strippedText.isNotBlank()
            }
            if (targetIndices.isEmpty()) return@runCatching emptyList()

            val reviewLang = options.language.ifBlank { settings.aiTargetLang }.ifBlank { "Chinese" }
            val chunkSize = options.batchSize.coerceIn(1, 100)
            val issues = mutableListOf<AiReviewIssue>()

            val systemPrompt = buildString {
                append("You are a senior subtitle proofreader in Aegisub SGMY. ")
                append("Review the subtitle batch for typos, mistranslations, awkward phrasing, punctuation errors, or excessive line length. ")
                append("Preserve every placeholder token like ⟦0⟧, ⟦1⟧ verbatim. ")
                append("Return ONLY a valid JSON array [{\"id\": <number>, \"text\": \"<revised text>\", \"reason\": \"<concise reason in $reviewLang>\"}] ")
                append("containing ONLY lines that genuinely need correction (return [] if all lines are good).")
                if (options.instructions.isNotBlank()) {
                    append("\nAdditional Review Guidelines:\n").append(options.instructions.trim())
                }
            }

            var processed = 0
            val total = targetIndices.size
            onProgress?.invoke(0, total)

            for (chunk in targetIndices.chunked(chunkSize)) {
                ensureActive()
                if (isCancelled?.invoke() == true) throw CancellationException("Batch review cancelled")

                val protectedList = chunk.map { idx -> AssTagProtector.protect(events[idx].text) }
                val reqArray = JSONArray()
                chunk.indices.forEach { localIdx ->
                    reqArray.put(
                        JSONObject()
                            .put("id", localIdx)
                            .put("text", protectedList[localIdx].maskedText),
                    )
                }

                val reply = performChatCompletion(
                    settings = settings,
                    apiKey = key,
                    systemPrompt = systemPrompt,
                    userPrompt = "Subtitle lines JSON to proofread:\n$reqArray",
                    readTimeoutMs = 120_000,
                )

                for ((localIdx, suggestedRaw, reason) in parseReviewJsonItems(reply.content)) {
                    if (localIdx !in chunk.indices) continue
                    val globalIdx = chunk[localIdx]
                    val ev = events[globalIdx]
                    val restored = AssTagProtector.restore(suggestedRaw, protectedList[localIdx])
                    if (restored.isNotEmpty() && restored != ev.text) {
                        issues += AiReviewIssue(
                            eventId = ev.id,
                            rowNumber = globalIdx + 1,
                            originalText = ev.text,
                            suggestedText = restored,
                            reason = reason,
                        )
                    }
                }

                processed += chunk.size
                onProgress?.invoke(processed, total)
            }
            issues
        }
    }

    /** 将用户勾选采纳的 [AiReviewIssue] 批量应用到事件列表。 */
    fun applyReviewIssues(events: List<AssEvent>, accepted: List<AiReviewIssue>): List<AssEvent> {
        if (accepted.isEmpty()) return events
        val byId = accepted.associateBy { it.eventId }
        return events.map { ev ->
            val fix = byId[ev.id]
            if (fix != null) ev.copy(text = fix.suggestedText) else ev
        }
    }

    /**
     * AI 音频语音识别与自动打轴（复刻 `ai_client.cpp::TranscribeAudioWhisper` & `dialog_ai_timing.cpp`）：
     * 通过 `multipart/form-data` 调用 `<baseUrl>/audio/transcriptions` (`verbose_json`)，输出整句或 `{\kf}` 逐词卡拉OK [AssEvent]。
     */
    suspend fun transcribeAudioWhisper(
        audioBytes: ByteArray,
        settings: UserSettings,
        options: WhisperTranscribeOptions = WhisperTranscribeOptions(),
        overrideApiKey: String? = null,
    ): Result<List<AssEvent>> = withContext(Dispatchers.IO) {
        runCatching {
            if (audioBytes.isEmpty()) {
                throw AiTaskException(ErrorKind.EMPTY_INPUT, "Audio payload is empty")
            }
            val key = resolveKeyOrFail(settings.aiBaseUrl, overrideApiKey)
            val endpoint = resolveAudioTranscriptionsEndpoint(settings.aiBaseUrl)
            val boundary = "----AegisubSgmyBoundary" + UUID.randomUUID().toString().replace("-", "")
            val bodyBytes = buildMultipartWhisperBody(boundary, audioBytes, options)

            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 30_000
                readTimeout = 300_000
                doOutput = true
                setFixedLengthStreamingMode(bodyBytes.size)
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                setRequestProperty("Accept", "application/json")
                if (key.isNotEmpty()) {
                    setRequestProperty("Authorization", "Bearer $key")
                }
            }

            val (code, rawResp) = try {
                conn.outputStream.use { os -> os.write(bodyBytes) }
                val sc = conn.responseCode
                val resp = (if (sc in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
                sc to resp
            } finally {
                conn.disconnect()
            }

            if (code !in 200..299) {
                error("HTTP $code: ${rawResp.take(400)}")
            }
            parseWhisperVerboseJson(
                rawJson = rawResp,
                wordKaraoke = options.wordKaraoke,
                timeOffsetMs = options.timeOffsetMs,
                style = options.style,
            )
        }
    }

    private fun buildMultipartWhisperBody(
        boundary: String,
        audioBytes: ByteArray,
        options: WhisperTranscribeOptions,
    ): ByteArray {
        val crlf = "\r\n".toByteArray(StandardCharsets.UTF_8)
        val out = ByteArrayOutputStream(audioBytes.size + 1024)

        fun writeField(name: String, value: String) {
            out.write("--$boundary\r\n".toByteArray(StandardCharsets.UTF_8))
            out.write("Content-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
            out.write(value.toByteArray(StandardCharsets.UTF_8))
            out.write(crlf)
        }

        writeField("model", options.model.ifBlank { "whisper-1" })
        writeField("response_format", "verbose_json")
        if (options.language.isNotBlank()) writeField("language", options.language.trim())
        if (options.prompt.isNotBlank()) writeField("prompt", options.prompt.trim())
        if (options.wordKaraoke) {
            writeField("timestamp_granularities[]", "segment")
            writeField("timestamp_granularities[]", "word")
        }

        val safeFileName = options.fileName.ifBlank { "audio.wav" }.replace('"', '_')
        out.write("--$boundary\r\n".toByteArray(StandardCharsets.UTF_8))
        out.write(
            "Content-Disposition: form-data; name=\"file\"; filename=\"$safeFileName\"\r\n"
                .toByteArray(StandardCharsets.UTF_8),
        )
        out.write("Content-Type: application/octet-stream\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
        out.write(audioBytes)
        out.write(crlf)
        out.write("--$boundary--\r\n".toByteArray(StandardCharsets.UTF_8))
        return out.toByteArray()
    }

    private fun extractJsonArrayFromText(rawContent: String): JSONArray {
        val cleaned = AssTagProtector.stripMarkdownFences(AssTagProtector.stripThinkBlocks(rawContent))
        runCatching { return JSONArray(cleaned) }
        runCatching {
            val obj = JSONObject(cleaned)
            for (key in listOf("items", "translations", "revisions", "lines", "data")) {
                obj.optJSONArray(key)?.let { return it }
            }
        }
        val firstBracket = cleaned.indexOf('[')
        val lastBracket = cleaned.lastIndexOf(']')
        if (firstBracket >= 0 && lastBracket > firstBracket) {
            return JSONArray(cleaned.substring(firstBracket, lastBracket + 1))
        }
        return JSONArray()
    }

    private fun parseIdTextJsonMap(rawContent: String): Map<Int, String> {
        val arr = extractJsonArrayFromText(rawContent)
        val map = HashMap<Int, String>(arr.length() * 2)
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optInt("id", -1)
            val text = obj.optString("text", obj.optString("translation", ""))
            if (id >= 0 && text.isNotEmpty()) {
                map[id] = text
            }
        }
        return map
    }

    private fun parseReviewJsonItems(rawContent: String): List<Triple<Int, String, String>> {
        val arr = extractJsonArrayFromText(rawContent)
        val list = ArrayList<Triple<Int, String, String>>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optInt("id", -1)
            val text = obj.optString("text", obj.optString("suggested", ""))
            val reason = AssTagProtector.stripThinkBlocks(obj.optString("reason", obj.optString("note", ""))).trim()
            if (id >= 0 && text.isNotEmpty()) {
                list += Triple(id, text, reason)
            }
        }
        return list
    }
}

/**
 * Android 平台简繁转换桥接：
 * - API 29+ 使用 `ThreadLocal` 缓存系统原生 ICU `Transliterator` 实例，避免逐段重复初始化开销
 * - 支持全部 6 种 [ChineseConverter.Variant]（`S2T` / `T2S` / `S2TWP` / `TW2SP` / `S2HK` / `HK2S`），融合 ICU 字级转换与 OpenCC 地区术语前后处理
 * - 低版本系统或宿主机 JVM 单测自动回退到 [ChineseConverter.fallbackTransliterate]
 */
object PlatformChineseTransliterator {

    private val threadLocalIcuCache = ThreadLocal.withInitial { HashMap<String, Any>(4) }

    private fun icuTransliterateOrNull(text: String, id: String): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val cache = threadLocalIcuCache.get()!!
            val inst = cache.getOrPut(id) {
                android.icu.text.Transliterator.getInstance(id)
            } as android.icu.text.Transliterator
            inst.transliterate(text)
        }.getOrNull()
    }

    fun convert(text: String, toTraditional: Boolean): String {
        if (text.isEmpty()) return ""
        val id = if (toTraditional) "Simplified-Traditional" else "Traditional-Simplified"
        return icuTransliterateOrNull(text, id)
            ?: ChineseConverter.fallbackTransliterate(text, toTraditional)
    }

    fun convertVariant(text: String, variant: ChineseConverter.Variant): String =
        ChineseConverter.convertText(text, variant, ::convert)
}
