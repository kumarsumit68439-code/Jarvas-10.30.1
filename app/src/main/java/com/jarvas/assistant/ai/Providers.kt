package com.jarvas.assistant.ai

enum class Provider(val title: String, val baseUrl: String, val keyUrl: String, val models: List<String>) {
    GROQ("Groq (Free & Fast)", "https://groq.com", "https://groq.com",
        listOf("llama-3.3-70b-versatile", "llama-3.1-8b-instant", "mixtral-8x7b-32768", "gemma2-9b-it")),
    GEMINI("Google Gemini (Free)", "https://googleapis.com", "https://google.com",
        listOf("gemini-2.5-flash", "gemini-2.0-flash", "gemini-1.5-flash")),
    OPENROUTER("OpenRouter (:free)", "https://openrouter.ai", "https://openrouter.ai",
        listOf("meta-llama/llama-3.3-70b-instruct:free", "deepseek/deepseek-r1:free", "deepseek/deepseek-chat:free",
            "qwen/qwen-2.5-72b-instruct:free", "mistralai/mistral-7b-instruct:free")),
    HUGGINGFACE("Hugging Face (Free)", "https://huggingface.co", "https://huggingface.co",
        listOf("meta-llama/Llama-3.2-3B-Instruct", "Qwen/Qwen2.5-72B-Instruct", "mistralai/Mistral-7B-Instruct-v0.3")),
    NVIDIA("NVIDIA NIM (Free)", "https://nvidia.com", "https://nvidia.com",
        listOf("meta/llama-3.1-70b-instruct", "meta/llama-3.1-8b-instruct")),
    HUB("API Hub (Custom/Proxy)", "https://cloud.run", "", listOf("claude-3-5-sonnet-20241022", "gpt-4o-mini")),
    CUSTOM("Custom OpenAI Endpoint", "", "", emptyList());

    val editableUrl get() = this == HUB || this == CUSTOM
    companion object {
        fun detectFromKey(key: String): Provider? = when {
            key.trim().startsWith("gsk_") -> GROQ
            key.trim().startsWith("AIza") -> GEMINI
            key.trim().startsWith("sk-or-") -> OPENROUTER
            key.trim().startsWith("hf_") -> HUGGINGFACE
            key.trim().startsWith("nvapi-") -> NVIDIA
            else -> null
        }
    }
}
data class ProviderConfig(val provider: Provider, val baseUrl: String, val apiKey: String, val model: String)
