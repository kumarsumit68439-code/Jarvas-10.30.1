package com.jarvas.assistant.ai

import org.json.JSONArray
import org.json.JSONObject

/** Shared by the online and offline engines. Anything not listed here cannot run. */
sealed class AgentAction(val needsConfirmation: Boolean = false) {
    data class OpenApp(val name: String) : AgentAction()
    data class OpenSettings(val panel: String) : AgentAction()
    data class Search(val app: String, val query: String) : AgentAction()
    data class Scroll(val down: Boolean) : AgentAction()
    data class Navigate(val target: String) : AgentAction()
    // Taps and typing can send, buy or delete, so the user always approves them
    data class TapText(val label: String) : AgentAction(true)
    data class TypeText(val text: String) : AgentAction(true)
    data class Dial(val number: String) : AgentAction(true)
    data class ComposeMessage(val number: String, val body: String) : AgentAction(true)
}

object ToolSchema {
    private fun tool(name: String, desc: String, vararg params: String) = JSONObject()
        .put("type", "function")
        .put("function", JSONObject().put("name", name).put("description", desc)
            .put("parameters", JSONObject().put("type", "object")
                .put("properties", JSONObject().also { o ->
                    params.forEach { o.put(it, JSONObject().put("type", "string")) }
                })
                .put("required", JSONArray(params.toList()))))

    fun all() = JSONArray(listOf(
        tool("open_app", "Open an installed app", "name"),
        tool("open_settings", "panel: wifi, bluetooth, location, display or apps", "panel"),
        tool("search", "Search inside an app", "app", "query"),
        tool("scroll", "direction: up or down", "direction"),
        tool("navigate", "target: back, home or recents", "target"),
        tool("tap_text", "Tap a visible label", "label"),
        tool("type_text", "Type into the focused field", "text"),
        tool("dial", "Open the dialer", "number"),
        tool("compose_message", "Draft an SMS", "number", "body")
    ))

    fun parse(name: String, argsJson: String): AgentAction? = runCatching {
        val a = JSONObject(argsJson.ifBlank { "{}" })
        fun s(key: String) = a.getString(key).trim().also { require(it.isNotEmpty() && it.length <= 1000) }
        fun pick(key: String, vararg ok: String) = s(key).lowercase().also { require(it in ok) }
        fun phone() = s("number").also { require(it.matches(Regex("\\+?[0-9 ()-]{3,20}"))) }
        when (name) {
            "open_app" -> AgentAction.OpenApp(s("name"))
            "open_settings" -> AgentAction.OpenSettings(pick("panel", "wifi", "bluetooth", "location", "display", "apps"))
            "search" -> AgentAction.Search(s("app"), s("query"))
            "scroll" -> AgentAction.Scroll(pick("direction", "up", "down") == "down")
            "navigate" -> AgentAction.Navigate(pick("target", "back", "home", "recents"))
            "tap_text" -> AgentAction.TapText(s("label"))
            "type_text" -> AgentAction.TypeText(s("text"))
            "dial" -> AgentAction.Dial(phone())
            "compose_message" -> AgentAction.ComposeMessage(phone(), s("body"))
            else -> null
        }
    }.getOrNull()
}
