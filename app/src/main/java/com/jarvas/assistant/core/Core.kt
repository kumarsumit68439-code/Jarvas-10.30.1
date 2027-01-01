package com.jarvas.assistant.core

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import com.jarvas.assistant.ai.AgentAction
import com.jarvas.assistant.service.JarvasAccessibilityService
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay

object Offline {
    fun parse(input: String): AgentAction? {
        val t = input.lowercase().trim().removePrefix("jarvas ").removePrefix("jarvis ").removePrefix("hey jarvas ").trim()
        fun m(p: String) = Regex(p).matchEntire(t)?.groupValues
        m("(?:search|play) (.+) on (youtube|spotify|instagram)")?.let { return AgentAction.Search(it[2], it[1]) }
        m("(youtube|spotify|instagram) (?:par|pe|mein) (.+?) (?:search|play|chalao)(?: karo)?")?.let { return AgentAction.Search(it[1], it[2]) }
        if (m("(?:play|resume)(?: video| song| music)?|video chalao|play karo") != null) return AgentAction.MediaControl("play")
        if (m("(?:pause|stop)(?: video| song| music)?|video roko|pause karo") != null) return AgentAction.MediaControl("pause")
        if (m("(?:next|skip)(?: video| song| reel)?|next karo|agla video") != null) return AgentAction.MediaControl("next")
        if (m("(?:previous|prev)(?: video| song)?|pichhla video") != null) return AgentAction.MediaControl("previous")
        if (m("(?:like|video like|reel like)(?: karo)?") != null) return AgentAction.MediaControl("like")
        m("(?:tap|click) (.+)|(.+?) par click karo")?.let { return AgentAction.TapText(it[1].ifEmpty { it[2] }) }
        m("(?:open )?(wifi|wi-fi|bluetooth|location|display|apps|all) settings?(?: kholo| on karo)?")?.let {
            return AgentAction.OpenSettings(it[1].replace("-", ""))
        }
        if (m("(?:open )?camera(?: kholo| on karo)?") != null) return AgentAction.OpenApp("camera")
        if (m("scroll (down|neeche)|neeche scroll karo") != null) return AgentAction.Scroll(true)
        if (m("scroll (up|upar)|upar scroll karo") != null) return AgentAction.Scroll(false)
        if (m("(go )?back|peeche( jao)?") != null) return AgentAction.Navigate("back")
        if (m("(go )?home|home jao") != null) return AgentAction.Navigate("home")
        m("(?:open|launch|start|chalu karo) (.+)|(.+?) (?:kholo|open karo|chalu karo|खोलो)")?.let {
            val appName = it[1].ifEmpty { it[2] }.trim()
            if (appName.isNotEmpty()) return AgentAction.OpenApp(appName)
        }
        return null
    }

    fun info(c: Context, input: String): String? {
        val t = input.lowercase()
        return when {
            Regex("\\b(time|samay|kitne baje)\\b").containsMatchIn(t) -> "Abhi samay hai " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
            "battery" in t -> "Phone ki battery ${c.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)} percent hai"
            "torch" in t || "flashlight" in t -> runCatching {
                val cam = c.getSystemService(CameraManager::class.java)
                val on = !Regex("\\b(off|band)\\b").containsMatchIn(t)
                cam.setTorchMode(cam.cameraIdList[0], on)
                if (on) "Flashlight on kar di hai" else "Flashlight band kar di hai"
            }.getOrDefault("Flashlight available nahi hai")
            else -> null
        }
    }
}

class Executor(private val c: Context) {
    private fun start(i: Intent) = runCatching { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

    private fun sendMediaKey(code: Int): Boolean {
        val am = c.getSystemService(AudioManager::class.java)
        val now = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0))
        return true
    }

    private fun openApp(name: String): Boolean {
        val n = name.lowercase().trim()
        if (n == "camera") return start(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)) || start(Intent(MediaStore.ACTION_IMAGE_CAPTURE))
        if (n == "settings" || n == "setting") return start(Intent(Settings.ACTION_SETTINGS))
        val known = mapOf("youtube" to "com.google.android.youtube", "instagram" to "com.instagram.android",
            "snapchat" to "com.snapchat.android", "spotify" to "com.spotify.music", "whatsapp" to "com.whatsapp", "chrome" to "com.android.chrome")
        known[n]?.let { pkg -> c.packageManager.getLaunchIntentForPackage(pkg)?.let { if (start(it)) return true } }
        val pm = c.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.loadLabel(pm).toString().lowercase() to it.activityInfo.packageName }
        val hit = apps.firstOrNull { it.first == n } ?: apps.firstOrNull { it.first.startsWith(n) } ?: apps.firstOrNull { n in it.first } ?: return false
        return pm.getLaunchIntentForPackage(hit.second)?.let { start(it) } ?: false
    }

    suspend fun run(a: AgentAction): String {
        val ok = when (a) {
            is AgentAction.OpenApp -> openApp(a.name)
            is AgentAction.OpenSettings -> start(Intent(when (a.panel) {
                "wifi" -> Settings.ACTION_WIFI_SETTINGS; "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS; "display" -> Settings.ACTION_DISPLAY_SETTINGS
                "apps" -> Settings.ACTION_APPLICATION_SETTINGS; else -> Settings.ACTION_SETTINGS
            }))
            is AgentAction.Search -> {
                val q = Uri.encode(a.query)
                when (a.app.lowercase()) {
                    "youtube" -> start(Intent(Intent.ACTION_VIEW, Uri.parse("https://youtube.com")).setPackage("com.google.android.youtube")) ||
                        start(Intent(Intent.ACTION_VIEW, Uri.parse("https://youtube.com")))
                    "instagram" -> start(Intent(Intent.ACTION_VIEW, Uri.parse("https://instagram.com{a.query.replace(" ", "")}/")).setPackage("com.instagram.android")) ||
                        openApp("instagram")
                    "spotify" -> start(Intent(Intent.ACTION_SEARCH).setPackage("com.spotify.music").putExtra(SearchManager.QUERY, a.query))
                    else -> start(Intent(Intent.ACTION_VIEW, Uri.parse("https://google.com")))
                }
            }
            is AgentAction.MediaControl -> when (a.command) {
                "play" -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
                "pause" -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
                "next" -> (JarvasAccessibilityService.instance?.scroll(true) == true) || sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                "previous" -> (JarvasAccessibilityService.instance?.scroll(false) == true) || sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                "like" -> JarvasAccessibilityService.instance?.tap("Like") ?: false
                else -> false
            }
            is AgentAction.Dial -> start(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(a.number))))
            is AgentAction.ComposeMessage -> start(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(a.number))).putExtra("sms_body", a.body))
            else -> screen(a)
        }
        delay(600)
        return when (a) {
            is AgentAction.OpenApp -> if (ok) "${a.name} open kar diya hai" else "${a.name} app nahi mila"
            is AgentAction.Search -> if (ok) "${a.app} par ${a.query} search kar diya hai" else "Search failed"
            is AgentAction.MediaControl -> if (ok) "${a.command} command execute kar di hai" else "Accessibility on karein"
            else -> if (ok) "Ho gaya" else "Action complete nahi ho paya"
        }
    }

    private suspend fun screen(a: AgentAction): Boolean {
        val s = JarvasAccessibilityService.instance ?: return false
        if (a is AgentAction.Navigate) return s.navigate(a.target)
        return when (a) {
            is AgentAction.Scroll -> s.scroll(a.down)
            is AgentAction.TapText -> s.tap(a.label)
            is AgentAction.TypeText -> s.type(a.text)
            else -> false
        }
    }
}
