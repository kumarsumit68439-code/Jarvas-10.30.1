package com.jarvas.assistant.ai

enum class Provider(val title: String, val baseUrl: String, val keyUrl: String, val models: List<String>) {
    HUB("API Hub (xgpt10)", "https://xgpt10.cloud.run/api/v1", "",
        listOf("claude-sonnet-5-6", "claude-3-5-sonnet-20241022")),
    ANTHROPIC("Anthropic Claude", "https://api.anthropic.com/v1", "https://platform.claude.com/settings/keys",
        listOf("claude-sonnet-5-6", "claude-opus-5-6", "claude-haiku-5-5")),
    GEMINI("Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "https://aistudio.google.com/apikey",
        listOf("gemini-3.8-flash", "gemini-3.1-flash-lite", "gemini-4-argon")),
    GROQ("Groq", "https://api.groq.com/openai/v1", "https://console.groq.com/keys",
        listOf("openai/gpt-oss-20b", "openai/gpt-oss-120b")),
    OPENROUTER("OpenRouter Free", "https://openrouter.ai/api/v1", "https://openrouter.ai/keys",
        listOf("meta-llama/llama-3.3-70b-instruct:free", "deepseek/deepseek-r1:free", "deepseek/deepseek-chat:free",
            "qwen/qwen-2.5-72b-instruct:free", "mistralai/mistral-7b-instruct:free")),
    HUGGINGFACE("Hugging Face", "https://router.huggingface.co/v1", "https://huggingface.co/settings/tokens",
        listOf("meta-llama/Llama-3.2-3B-Instruct", "mistralai/Mistral-7B-Instruct-v0.3",
            "Qwen/Qwen2.5-72B-Instruct", "deepseek-ai/DeepSeek-R1-Distill-Qwen-32B")),
    NVIDIA("NVIDIA NIM", "https://integrate.api.nvidia.com/v1", "https://build.nvidia.com", emptyList()),
    CUSTOM("Custom", "", "", emptyList());

    val editableUrl get() = this == HUB || this == CUSTOM
}

data class ProviderConfig(val provider: Provider, val baseUrl: String, val apiKey: String, val model: String)
