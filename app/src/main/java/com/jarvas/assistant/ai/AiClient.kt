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
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(false) // never forward the key to another address
        .build()

    private fun request(c: ProviderConfig, path: String): Request.Builder {
        val url = (c.baseUrl.trimEnd('/') + path).toHttpUrl()
        require(url.isHttps) { "Only https endpoints are allowed" }
        return Request.Builder().url(url).header("Authorization", "Bearer ${c.apiKey}")
    }

    private fun execute(r: Request): JSONObject = http.newCall(r).execute().use {
        if (!it.isSuccessful) throw IOException(when (it.code) {
            401, 403 -> "API key was rejected"
            404 -> "Model or endpoint not found"
            429 -> "Rate limit reached, try again later"
            else -> "Provider error ${it.code}"
        })
        JSONObject(it.body!!.string())
    }

    suspend fun models(c: ProviderConfig): List<String> = withContext(Dispatchers.IO) {
        val data = execute(request(c, "/models").build()).getJSONArray("data")
        List(data.length()) { data.getJSONObject(it).getString("id") }.sorted()
    }

    /** history holds {role, content} objects. Only the last 10 are sent. */
    suspend fun chat(c: ProviderConfig, history: List<JSONObject>, jpegBase64: String? = null): AiReply = withContext(Dispatchers.IO) {
        val system = JSONObject().put("role", "system").put("content",
            "You are Jarvas, a phone assistant. Reply briefly in the user's language " +
            "(English, Hindi or Hinglish). Use tools only for actions the user asked for.")
        val body = JSONObject()
            .put("model", c.model)
            .put("messages", JSONArray(listOf(system) + withImage(history.takeLast(10), jpegBase64)))
            .put("stream", false)
        // No tools with images: text seen on screen must never trigger actions
        if (jpegBase64 == null) body.put("tools", ToolSchema.all()).put("tool_choice", "auto")
        if (c.provider == Provider.HUB) body.put("provider", "claude")
        val msg = execute(request(c, "/chat/completions")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build())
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
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", h.last().getString("content")))
            .put(JSONObject().put("type", "image_url")
                .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$img")))
        return h.dropLast(1) + JSONObject().put("role", "user").put("content", content)
    }
}
