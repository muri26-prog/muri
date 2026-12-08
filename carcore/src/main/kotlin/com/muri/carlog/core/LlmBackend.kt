package com.muri.carlog.core

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.models.messages.Base64ImageSource
import com.anthropic.models.messages.Base64PdfSource
import com.anthropic.models.messages.ContentBlockParam
import com.anthropic.models.messages.DocumentBlockParam
import com.anthropic.models.messages.ImageBlockParam
import com.anthropic.models.messages.Message
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.TextBlockParam
import com.anthropic.models.messages.WebSearchTool20260209
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.net.HttpURLConnection
import java.net.URI
import java.time.Duration
import java.util.Base64

/** One AI provider: sends a system prompt, scanned pages and a user prompt, returns the reply text. */
interface LlmBackend {
    val name: String

    suspend fun ask(system: String, pages: List<Attachment>, prompt: String, webSearches: Int, maxTokens: Long): String
}

/** Anthropic Messages API through the official Java SDK. */
class AnthropicBackend(apiKey: String, private val model: String = DEFAULT_MODEL) : LlmBackend {
    override val name = "Claude"

    private val client: AnthropicClient = AnthropicOkHttpClient.builder()
        .apiKey(apiKey)
        .timeout(Duration.ofMinutes(8))
        .build()

    override suspend fun ask(
        system: String, pages: List<Attachment>, prompt: String, webSearches: Int, maxTokens: Long,
    ): String = withContext(Dispatchers.IO) {
        val blocks = pages.map(::block) + ContentBlockParam.ofText(TextBlockParam.builder().text(prompt).build())
        val builder = MessageCreateParams.builder()
            .model(model)
            .maxTokens(maxTokens)
            .system(system)
            .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.MEDIUM).build())
            .addUserMessageOfBlockParams(blocks)
        if (webSearches > 0) builder.addTool(WebSearchTool20260209.builder().maxUses(webSearches.toLong()).build())
        if (model in FALLBACK_MODELS) {
            // On a safety-classifier refusal the API retries on a suitable model instead of stopping.
            builder.putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
            builder.putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
        }
        var response: Message = client.messages().create(builder.build())
        var continuations = 0
        while (response.stopReason().orElse(null) == StopReason.PAUSE_TURN && continuations < 4) {
            builder.addMessage(response)
            response = client.messages().create(builder.build())
            continuations++
        }
        if (response.stopReason().orElse(null) == StopReason.REFUSAL) {
            throw IllegalStateException("Claude je zahtevo zavrnil.")
        }
        response.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("\n")
    }

    private fun block(page: Attachment): ContentBlockParam {
        val data = Base64.getEncoder().encodeToString(page.bytes)
        return if (page.mimeType == "application/pdf") {
            ContentBlockParam.ofDocument(
                DocumentBlockParam.builder()
                    .source(Base64PdfSource.builder().data(data).mediaType(JsonValue.from("application/pdf")).build())
                    .build(),
            )
        } else {
            val type = when (page.mimeType) {
                "image/png" -> Base64ImageSource.MediaType.IMAGE_PNG
                "image/webp" -> Base64ImageSource.MediaType.IMAGE_WEBP
                else -> Base64ImageSource.MediaType.IMAGE_JPEG
            }
            ContentBlockParam.ofImage(
                ImageBlockParam.builder().source(Base64ImageSource.builder().data(data).mediaType(type).build()).build(),
            )
        }
    }

    companion object {
        const val DEFAULT_MODEL = "claude-opus-5-5"
        private val FALLBACK_MODELS = setOf("claude-opus-5-5", "claude-opus-5", "claude-fable-5-1", "claude-sonnet-5-5")
    }
}

/**
 * OpenAI Responses API (POST /v1/responses) over plain HTTPS: images as base64 data URLs,
 * PDFs as input_file, optional built-in web search tool.
 */
class OpenAiBackend(private val apiKey: String, private val model: String = DEFAULT_MODEL) : LlmBackend {
    override val name = "ChatGPT"

    override suspend fun ask(
        system: String, pages: List<Attachment>, prompt: String, webSearches: Int, maxTokens: Long,
    ): String = withContext(Dispatchers.IO) {
        val body = requestBody(model, system, pages, prompt, webSearches, maxTokens)
        val conn = (URI(ENDPOINT).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 8 * 60_000 // web search and long documents can take minutes
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $apiKey")
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IllegalStateException("OpenAI $code: ${errorMessage(text)}")
            outputText(text)
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        /** Editable in Settings: OpenAI renames and retires models often. */
        const val DEFAULT_MODEL = "gpt-5.5"
        private const val ENDPOINT = "https://api.openai.com/v1/responses"
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        fun requestBody(
            model: String, system: String, pages: List<Attachment>, prompt: String, webSearches: Int, maxTokens: Long,
        ): String = buildJsonObject {
            put("model", model)
            put("instructions", system)
            // Reasoning models spend part of the budget on thinking, so allow more than the visible reply needs.
            put("max_output_tokens", maxTokens * 2)
            putJsonArray("input") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        pages.forEachIndexed { i, page ->
                            val data = Base64.getEncoder().encodeToString(page.bytes)
                            addJsonObject {
                                if (page.mimeType == "application/pdf") {
                                    put("type", "input_file")
                                    put("filename", "dokument_${i + 1}.pdf")
                                    put("file_data", "data:application/pdf;base64,$data")
                                } else {
                                    put("type", "input_image")
                                    put("image_url", "data:${page.mimeType};base64,$data")
                                    put("detail", "high")
                                }
                            }
                        }
                        addJsonObject {
                            put("type", "input_text")
                            put("text", prompt)
                        }
                    }
                }
            }
            if (webSearches > 0) {
                putJsonArray("tools") { addJsonObject { put("type", "web_search") } }
            }
        }.toString()

        /** Joins every output_text part of every message item in the response's output array. */
        fun outputText(responseJson: String): String {
            val root = json.parseToJsonElement(responseJson) as? JsonObject ?: return ""
            val output = root["output"] as? JsonArray ?: return ""
            val text = output.mapNotNull { it as? JsonObject }
                .filter { (it["type"] as? JsonPrimitive)?.content == "message" }
                .flatMap { (it["content"] as? JsonArray).orEmpty() }
                .mapNotNull { it as? JsonObject }
                .filter { (it["type"] as? JsonPrimitive)?.content == "output_text" }
                .mapNotNull { (it["text"] as? JsonPrimitive)?.content }
                .joinToString("\n")
            if (text.isBlank() && (root["status"] as? JsonPrimitive)?.content == "incomplete") {
                throw IllegalStateException("ChatGPT ni dokončal odgovora (omejitev dolžine). Poskusite znova.")
            }
            return text
        }

        fun errorMessage(body: String): String = runCatching {
            val err = (json.parseToJsonElement(body) as JsonObject)["error"] as JsonObject
            (err["message"] as JsonPrimitive).content
        }.getOrDefault(body.take(300))
    }
}
