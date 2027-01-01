package com.jarvas.assistant.core

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.MediaStore
import android.provider.Settings
import com.jarvas.assistant.ai.AgentAction
import com.jarvas.assistant.service.JarvasAccessibilityService
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay

object Offline {
    fun parse(input: String): AgentAction? {
        val t = input.lowercase().trim().removePrefix("jarvas ").removePrefix("jarvis ").removePrefix("hey jarvas ").trim()
        fun m(p: String) = Regex(p).matchEntire(t)?.groupValues
        m("(?:search )(.+) on (youtube|spotify)")?.let { return AgentAction.Search(it[2], it[1]) }
        m("(youtube|spotify) (?:par|pe|mein) (.+?) search(?: karo)?")?.let { return AgentAction.Search(it[1], it[2]) }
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
            "torch" in t || "flashlight" in t || "light" in t -> runCatching {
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
                val pkg = mapOf("youtube" to "com.google.android.youtube", "spotify" to "com.spotify.music")[a.app.lowercase()]
                (pkg != null && start(Intent(Intent.ACTION_SEARCH).setPackage(pkg).putExtra(SearchManager.QUERY, a.query))) ||
                    start(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode("${a.query} ${a.app}"))))
            }
            is AgentAction.Dial -> start(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(a.number))))
            is AgentAction.ComposeMessage -> start(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(a.number))).putExtra("sms_body", a.body))
            else -> screen(a)
        }
        delay(800)
        return when (a) {
            is AgentAction.OpenApp -> if (ok) "${a.name} open kar diya hai" else "${a.name} app phone mein nahi mila"
            is AgentAction.OpenSettings -> if (ok) "${a.panel} settings open kar di hain" else "Settings open nahi ho payi"
            else -> if (ok) "Ho gaya" else "Action complete nahi ho paya"
        }
    }

    private suspend fun screen(a: AgentAction): Boolean {
        val s = JarvasAccessibilityService.instance ?: return false
        if (a is AgentAction.Navigate) return s.navigate(a.target)
        repeat(15) {
            val pkg = s.rootInActiveWindow?.packageName
            if (pkg != null && pkg != c.packageName) return when (a) {
                is AgentAction.Scroll -> s.scroll(a.down); is AgentAction.TapText -> s.tap(a.label); is AgentAction.TypeText -> s.type(a.text); else -> false
            }
            delay(400)
        }
        return false
    }
}
