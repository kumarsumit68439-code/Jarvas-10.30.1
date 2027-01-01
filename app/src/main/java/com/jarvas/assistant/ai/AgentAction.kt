package com.jarvas.assistant.ai

import org.json.JSONArray
import org.json.JSONObject

sealed class AgentAction(val needsConfirmation: Boolean = false) {
    data class OpenApp(val name: String) : AgentAction()
    data class OpenSettings(val panel: String) : AgentAction()
    data class Search(val app: String, val query: String) : AgentAction()
    data class MediaControl(val command: String) : AgentAction()
    data class Scroll(val down: Boolean) : AgentAction()
    data class Navigate(val target: String) : AgentAction()
    data class TapText(val label: String) : AgentAction(false)
    data class TypeText(val text: String) : AgentAction(false)
    data class Dial(val number: String) : AgentAction(true)
    data class ComposeMessage(val number: String, val body: String) : AgentAction(true)
}

object ToolSchema {
    private fun tool(name: String, desc: String, vararg params: String) = JSONObject()
        .put("type", "function")
        .put("function", JSONObject().put("name", name).put("description", desc)
            .put("parameters", JSONObject().put("type", "object")
                .put("properties", JSONObject().also { o -> params.forEach { o.put(it, JSONObject().put("type", "string")) } })
                .put("required", JSONArray(params.toList()))))

    fun all() = JSONArray(listOf(
        tool("open_app", "Open any app (youtube, instagram, snapchat, spotify, camera, etc.)", "name"),
        tool("open_settings", "panel: wifi, bluetooth, location, display, apps", "panel"),
        tool("search", "Search video, channel or music inside youtube, instagram, spotify", "app", "query"),
        tool("media_control", "command: play, pause, next, previous, like", "command"),
        tool("scroll", "direction: up or down", "direction"),
        tool("navigate", "target: back, home or recents", "target"),
        tool("tap_text", "Tap a visible button or text on screen (e.g. Like, Subscribe, Post, Delete)", "label"),
        tool("type_text", "Type text into search or caption box", "text"),
        tool("dial", "Open dialer", "number"),
        tool("compose_message", "Draft SMS", "number", "body")
    ))

    fun parse(name: String, argsJson: String): AgentAction? = runCatching {
        val a = JSONObject(argsJson.ifBlank { "{}" })
        fun s(key: String) = a.getString(key).trim().also { require(it.isNotEmpty() && it.length <= 1000) }
        when (name) {
            "open_app" -> AgentAction.OpenApp(s("name"))
            "open_settings" -> AgentAction.OpenSettings(s("panel").lowercase())
            "search" -> AgentAction.Search(s("app"), s("query"))
            "media_control" -> AgentAction.MediaControl(s("command").lowercase())
            "scroll" -> AgentAction.Scroll(s("direction").lowercase() == "down")
            "navigate" -> AgentAction.Navigate(s("target").lowercase())
            "tap_text" -> AgentAction.TapText(s("label"))
            "type_text" -> AgentAction.TypeText(s("text"))
            "dial" -> AgentAction.Dial(s("number"))
            "compose_message" -> AgentAction.ComposeMessage(s("number"), s("body"))
            else -> null
        }
    }.getOrNull()
}
