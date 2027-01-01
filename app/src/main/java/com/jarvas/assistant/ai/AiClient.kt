package com.jarvas.assistant.ai

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class AiReply(val text: String, val actions: List<AgentAction>)

class AiClient {
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).followRedirects(true).build()

    private fun request(c: ProviderConfig, path: String): Request.Builder {
        val url = (c.baseUrl.trim().trimEnd('/') + path).toHttpUrl()
        require(url.isHttps) { "Only https endpoints are allowed" }
        val cleanKey = c.apiKey.trim().replace("\n", "").replace("\r", "")
        val b = Request.Builder().url(url).header("Authorization", "Bearer $cleanKey").header("Content-Type", "application/json")
        if (c.provider == Provider.OPENROUTER) b.header("HTTP-Referer", "https://github.com").header("X-Title", "Jarvas 10.30.1 Powered by Jilowa")
        return b
    }

    private fun execute(r: Request): JSONObject = http.newCall(r).execute().use { resp ->
        val raw = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
            val detail = runCatching { JSONObject(raw).optJSONObject("error")?.optString("message").orEmpty() }.getOrDefault("")
            throw IOException(when (resp.code) {
                401 -> "Invalid API Key (401): ${detail.ifBlank { "Key ya provider check karein" }}"
                403 -> "Access Denied (403): ${detail.ifBlank { "Permission/Region error" }}"
                404 -> "Model/URL Not Found (404): ${detail.ifBlank { "Live model select karein" }}"
                429 -> "Rate Limit (429): Free quota busy, thodi der baad try karein"
                else -> "Error ${resp.code}: ${detail.take(80)}"
            })
        }
        JSONObject(raw)
    }

    suspend fun models(c: ProviderConfig): List<String> = withContext(Dispatchers.IO) {
        val data = execute(request(c, "/models").build()).getJSONArray("data")
        List(data.length()) { data.getJSONObject(it).getString("id") }.sorted()
    }

    suspend fun chat(c: ProviderConfig, history: List<JSONObject>, jpegBase64: String? = null): AiReply = withContext(Dispatchers.IO) {
        val system = JSONObject().put("role", "system").put("content",
            "You are Jarvas 10.30.1 (Powered by Jilowa). Reply briefly in Hinglish, Hindi or English for voice TTS. Use tools immediately when asked to open apps, camera, settings, search, scroll or navigate.")
        val body = JSONObject().put("model", c.model.trim())
            .put("messages", JSONArray(listOf(system) + withImage(history.takeLast(10), jpegBase64))).put("stream", false)
        if (jpegBase64 == null) runCatching { body.put("tools", ToolSchema.all()).put("tool_choice", "auto") }
        val msg = execute(request(c, "/chat/completions").post(body.toString().toRequestBody("application/json".toMediaType())).build())
            .getJSONArray("choices").getJSONObject(0).getJSONObject("message")
        val calls = msg.optJSONArray("tool_calls") ?: JSONArray()
        val actions = (0 until calls.length()).mapNotNull {
            val f = calls.getJSONObject(it).getJSONObject("function")
            ToolSchema.parse(f.getString("name"), f.optString("arguments"))
        }.take(5)
        AiReply(if (msg.isNull("content")) "" else msg.optString("content"), actions)
    }

    private fun withImage(h: List<JSONObject>, img: String?): List<JSONObject> {
        if (img == null) return h
        val content = JSONArray().put(JSONObject().put("type", "text").put("text", h.last().getString("content")))
            .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$img")))
        return h.dropLast(1) + JSONObject().put("role", "user").put("content", content)
    }
}
