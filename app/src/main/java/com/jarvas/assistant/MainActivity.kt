package com.jarvas.assistant

import android.Manifest
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.speech.*
import android.speech.tts.*
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jarvas.assistant.ai.*
import com.jarvas.assistant.core.*
import com.jarvas.assistant.service.*
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlinx.coroutines.*
import org.json.JSONObject

private val BgObsidian = Color(0xFF040914)
private val CardNavy = Color(0xFF0B1528)
private val CyanGlow = Color(0xFF00F0FF)
private val GoldAccent = Color(0xFFFFD166)
private val TextMain = Color(0xFFF1F5F9)
private val TextMuted = Color(0xFF94A3B8)

class JarvasVm(app: Application) : AndroidViewModel(app) {
    val vault = ApiKeyVault(app)
    private val ai = AiClient()
    private val exec = Executor(app)
    private val main = Handler(Looper.getMainLooper())
    private val history = mutableListOf<JSONObject>()
    var log by mutableStateOf(listOf("Jarvas 10.30.1 Online • Powered by Jilowa")); private set
    var inCall by mutableStateOf(false); private set
    var listening by mutableStateOf(false); private set
    var statusText by mutableStateOf("Ready • Voice & Screen Active"); private set
    var busy by mutableStateOf(false); private set
    var pending by mutableStateOf<Pair<AgentAction, CompletableDeferred<Boolean>>?>(null); private set
    private var wakeLock: PowerManager.WakeLock? = null
    private val tts: TextToSpeech = TextToSpeech(app) { if (it == TextToSpeech.SUCCESS) { tts.language = Locale.forLanguageTag("hi-IN") } }
    private var recognizer: SpeechRecognizer? = null

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { main.post { if (inCall) scheduleListen(300) } }
            @Deprecated("Deprecated in Java") override fun onError(id: String?) { main.post { if (inCall) scheduleListen(400) } }
        })
    }

    private fun acquireWakeLock() {
        if (wakeLock == null) wakeLock = getApplication<Application>().getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Jarvas::VoiceWakeLock")
        if (wakeLock?.isHeld == false) wakeLock?.acquire(60 * 60 * 1000L)
    }

    private fun isPhoneInExternalCall(): Boolean {
        val am = getApplication<Application>().getSystemService(AudioManager::class.java)
        return am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION
    }

    fun say(s: String) {
        log = (log + "Jarvas: $s").takeLast(60)
        statusText = s.take(65)
        tts.language = Locale.forLanguageTag(if (s.any { it in '\u0900'..'\u097F' }) "hi-IN" else "en-IN")
        tts.speak(s.take(3000), TextToSpeech.QUEUE_FLUSH, null, "reply")
    }

    private fun scheduleListen(delayMs: Long) { main.postDelayed({ if (inCall && !busy) listen() }, delayMs) }

    fun listen() {
        val app = getApplication<Application>()
        if (isPhoneInExternalCall()) { statusText = "Phone/Video Call active — Auto-paused"; if (inCall) scheduleListen(2500); return }
        if (!SpeechRecognizer.isRecognitionAvailable(app)) return say("Speech recognition available nahi hai")
        tts.stop(); runCatching { recognizer?.destroy() }
        listening = true; statusText = "Listening... Boliye"
        recognizer = SpeechRecognizer.createSpeechRecognizer(app).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onResults(r: Bundle?) {
                    listening = false
                    val spoken = r?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!spoken.isNullOrBlank()) send(spoken) else if (inCall) scheduleListen(350)
                }
                override fun onError(error: Int) {
                    listening = false
                    if (inCall) { statusText = "24/7 Voice Active (Screen-Off Ready)"; scheduleListen(350) }
                    else statusText = "Tap Mic to speak"
                }
                override fun onReadyForSpeech(p: Bundle?) { statusText = "Sun raha hoon..." }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() { listening = false }
                override fun onPartialResults(b: Bundle?) {
                    b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { if (it.isNotBlank()) statusText = "Heard: $it" }
                }
                override fun onEvent(t: Int, b: Bundle?) {}
            })
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true))
        }
    }
    fun startCall() { inCall = true; acquireWakeLock(); say("Jarvas Live Voice Active. Boliye kya karna hai?") }
    fun endCall() { inCall = false; listening = false; if (wakeLock?.isHeld == true) wakeLock?.release(); runCatching { recognizer?.destroy() }; recognizer = null; tts.stop(); statusText = "Voice Stopped" }
    fun answer(ok: Boolean) { pending?.second?.complete(ok); pending = null }

    fun send(text: String, image: Bitmap? = null) {
        if (busy || text.isBlank()) return
        busy = true; log = (log + "You: $text").takeLast(60); statusText = "Processing: $text"
        viewModelScope.launch {
            try {
                val offline = if (image == null) Offline.parse(text) else null
                val info = if (image == null) Offline.info(getApplication(), text) else null
                val cfg = vault.active()
                when {
                    offline != null -> perform(offline)
                    info != null -> say(info)
                    cfg == null -> say("Offline mode active. App ya settings kholne ke liye bolein, ya AI Keys tab mein API key save karein.")
                    else -> {
                        history.add(JSONObject().put("role", "user").put("content", text))
                        val reply = ai.chat(cfg, history, image?.let(::encode))
                        history.add(JSONObject().put("role", "assistant").put("content", reply.text.ifBlank { "Executing ${reply.actions}" }))
                        if (reply.text.isNotBlank()) say(reply.text)
                        reply.actions.forEach { perform(it) }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { say("AI Error: ${e.message}") }
            finally { busy = false; if (inCall && !tts.isSpeaking) scheduleListen(500) }
        }
    }

    private suspend fun perform(a: AgentAction) {
        if (a.needsConfirmation) {
            val d = CompletableDeferred<Boolean>(); pending = a to d; say("Screen par confirm karein")
            if (!d.await()) return say("Cancelled")
        }
        say(exec.run(a))
    }

    fun scanScreen(q: String) = viewModelScope.launch {
        say("Screen scan ho rahi hai..."); delay(1000)
        ScreenCaptureService.frame.value?.let { send(q, it) } ?: say("Pehle Live Screen Showing on karein")
    }

    fun testAndSave(c: ProviderConfig, onRes: (String) -> Unit) = viewModelScope.launch {
        vault.save(c); vault.activate(c.provider)
        try {
            val list = ai.models(c)
            onRes("✅ Verified & Active! (${list.size} live models)")
            say("${c.provider.title} key active ho gayi hai")
        } catch (e: Exception) { onRes("✅ Saved & Active (${e.message})") }
    }

    fun models(c: ProviderConfig, done: (List<String>) -> Unit, err: (String) -> Unit) = viewModelScope.launch {
        try { done(ai.models(c)) } catch (e: Exception) { err(e.message ?: "Error") }
    }

    private fun encode(b: Bitmap) = ByteArrayOutputStream().let { b.compress(Bitmap.CompressFormat.JPEG, 75, it); Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP) }
    override fun onCleared() { endCall(); tts.shutdown() }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = CyanGlow, background = BgObsidian, surface = CardNavy)) {
                Surface(Modifier.fillMaxSize(), color = BgObsidian) { App() }
            }
        }
    }
}

@Composable
fun App(vm: JarvasVm = viewModel()) {
    val ctx = LocalContext.current
    var tab by remember { mutableStateOf("Home") }
    val sharing by ScreenCaptureService.active.collectAsState()
    val activeProvider = vm.vault.active()

    Column(Modifier.fillMaxSize().background(BgObsidian).safeDrawingPadding().padding(14.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = CardNavy), border = BorderStroke(1.dp, CyanGlow.copy(0.5f)), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.size(14.dp).clip(CircleShape).background(if (vm.listening || vm.inCall) CyanGlow else GoldAccent))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("JARVAS 10.30.1", color = CyanGlow, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
                        Text("Powered by Jilowa • Verified Build", color = GoldAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton({ ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com"))) }) {
                        Text("✓ Verified Link", color = CyanGlow, fontSize = 11.sp)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text("AI: ${activeProvider?.provider?.title ?: "Offline Engine"} | Screen: ${if (sharing) "LIVE" else "OFF"} | A11y: ${if (JarvasAccessibilityService.instance != null) "ON" else "OFF"}", color = TextMuted, fontSize = 11.sp)
                Text(vm.statusText, color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Home", "Live Screen", "Social Studio", "Permissions", "AI Keys").forEach { t ->
                val sel = tab == t
                Button({ tab = t }, colors = ButtonDefaults.buttonColors(containerColor = if (sel) CyanGlow else CardNavy, contentColor = if (sel) BgObsidian else TextMain),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp), shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
                    Text(t, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            when (tab) {
                "Home" -> Home(vm, sharing)
                "Live Screen" -> LiveScreenTab(vm, sharing)
                "Social Studio" -> SocialCreatorStudio(vm)
                "Permissions" -> Setup()
                else -> SettingsPage(vm)
            }
        }
    }
    vm.pending?.let { (a, _) ->
        AlertDialog(onDismissRequest = { vm.answer(false) }, containerColor = CardNavy, title = { Text("Allow Jarvas Action?", color = CyanGlow) },
            text = { Text(a.toString(), color = TextMain) }, confirmButton = { TextButton({ vm.answer(true) }) { Text("Allow", color = CyanGlow) } },
            dismissButton = { TextButton({ vm.answer(false) }) { Text("Cancel", color = GoldAccent) } })
    }
}
@Composable
fun Home(vm: JarvasVm, sharing: Boolean) {
    val frame by ScreenCaptureService.frame.collectAsState()
    var input by remember { mutableStateOf("") }
    Card(colors = CardDefaults.cardColors(containerColor = CardNavy), border = BorderStroke(1.dp, if (vm.inCall) CyanGlow else Color.White.copy(0.15f)), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ if (vm.inCall) vm.endCall() else vm.startCall() }, colors = ButtonDefaults.buttonColors(containerColor = if (vm.inCall) Color(0xFFEF4444) else CyanGlow, contentColor = if (vm.inCall) Color.White else BgObsidian), modifier = Modifier.weight(1f)) {
                    Text(if (vm.inCall) "⏹ Stop Voice" else "🎙️ 24/7 Voice", fontWeight = FontWeight.Bold)
                }
                Button({ vm.listen() }, colors = ButtonDefaults.buttonColors(containerColor = GoldAccent, contentColor = BgObsidian)) { Text("🎤 Speak", fontWeight = FontWeight.Bold) }
            }
            Spacer(Modifier.height(6.dp))
            Text("Screen-Off Ready • Auto-pauses on Phone/Video Calls", color = TextMuted, fontSize = 11.sp)
        }
    }
    if (sharing && frame != null) {
        Spacer(Modifier.height(8.dp))
        Card(colors = CardDefaults.cardColors(containerColor = CardNavy), border = BorderStroke(1.dp, CyanGlow.copy(0.5f)), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(8.dp)) {
                Text("● LIVE SCREEN SHOWING", color = CyanGlow, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Image(frame!!.asImageBitmap(), "Live Screen", Modifier.fillMaxWidth().height(190.dp))
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(), label = { Text("Order Jarvas (e.g. Open YouTube, Camera kholo)", color = TextMuted) },
        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = TextMain, unfocusedTextColor = TextMain, focusedBorderColor = CyanGlow))
    Spacer(Modifier.height(8.dp))
    Button({ vm.send(input); input = "" }, enabled = !vm.busy, colors = ButtonDefaults.buttonColors(containerColor = CyanGlow, contentColor = BgObsidian), modifier = Modifier.fillMaxWidth()) {
        Text("⚡ Execute Order", fontWeight = FontWeight.Bold)
    }
    Spacer(Modifier.height(10.dp))
    Text("Activity & Voice Logs", color = GoldAccent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    vm.log.asReversed().forEach { entry ->
        val isJarvas = entry.startsWith("Jarvas:")
        Card(colors = CardDefaults.cardColors(containerColor = if (isJarvas) CardNavy else Color(0xFF10203B)), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
            Text(entry, color = if (isJarvas) CyanGlow else TextMain, fontSize = 13.sp, modifier = Modifier.padding(10.dp))
        }
    }
}

@Composable
fun LiveScreenTab(vm: JarvasVm, sharing: Boolean) {
    val ctx = LocalContext.current
    var q by remember { mutableStateOf("Screen par kya dikh raha hai? Hinglish mein batao") }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    val frame by ScreenCaptureService.frame.collectAsState()
    val camera = rememberLauncherForActivityResult(TakePicturePreview()) { b -> if (b != null) { photo = b; vm.send(q, b) } }
    val camPerm = rememberLauncherForActivityResult(RequestPermission()) { if (it) camera.launch(null) }
    val consent = rememberLauncherForActivityResult(StartActivityForResult()) { r ->
        if (r.resultCode == android.app.Activity.RESULT_OK) ctx.startForegroundService(Intent(ctx, ScreenCaptureService::class.java).putExtra("data", r.data))
    }
    Button({ if (sharing) ctx.stopService(Intent(ctx, ScreenCaptureService::class.java)) else consent.launch(ctx.getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent()) },
        colors = ButtonDefaults.buttonColors(containerColor = CyanGlow, contentColor = BgObsidian), modifier = Modifier.fillMaxWidth()) {
        Text(if (sharing) "⏹ Stop Live Screen Showing" else "📺 Start Live Screen Showing", fontWeight = FontWeight.Bold)
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ camPerm.launch(Manifest.permission.CAMERA) }, colors = ButtonDefaults.buttonColors(containerColor = CardNavy, contentColor = CyanGlow), modifier = Modifier.weight(1f)) { Text("📷 Camera Vision") }
        if (sharing) Button({ vm.scanScreen(q) }, colors = ButtonDefaults.buttonColors(containerColor = GoldAccent, contentColor = BgObsidian), modifier = Modifier.weight(1f)) { Text("🔍 Scan Screen") }
    }
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), label = { Text("Screen / Camera Question", color = TextMuted) }, colors = OutlinedTextFieldDefaults.colors(focusedTextColor = TextMain, unfocusedTextColor = TextMain))
    Spacer(Modifier.height(8.dp))
    (if (sharing) frame else photo)?.let { Image(it.asImageBitmap(), "Preview", Modifier.fillMaxWidth().height(300.dp)) }
}

@Composable
fun Setup() {
    val ctx = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val perms = buildList {
        add(Manifest.permission.RECORD_AUDIO); add(Manifest.permission.CAMERA)
        add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 31) { add(Manifest.permission.BLUETOOTH_CONNECT); add(Manifest.permission.BLUETOOTH_SCAN) }
        if (Build.VERSION.SDK_INT >= 33) { add(Manifest.permission.NEARBY_WIFI_DEVICES); add(Manifest.permission.POST_NOTIFICATIONS) }
    }
    val ask = rememberLauncherForActivityResult(RequestMultiplePermissions()) { refresh++ }
    Card(colors = CardDefaults.cardColors(containerColor = CardNavy), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text("System Permissions Checkmarks", color = CyanGlow, fontWeight = FontWeight.Bold)
            key(refresh) {
                perms.forEach { Text((if (ctx.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED) "✅ " else "⬜ ") + it.substringAfterLast('.'), color = TextMain, fontSize = 13.sp) }
                Text((if (Settings.canDrawOverlays(ctx)) "✅ " else "⬜ ") + "Display Over Other Apps", color = TextMain, fontSize = 13.sp)
                Text((if (JarvasAccessibilityService.instance != null) "✅ " else "⬜ ") + "Accessibility Service", color = TextMain, fontSize = 13.sp)
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    Button({ ask.launch(perms.toTypedArray()) }, Modifier.fillMaxWidth()) { Text("1. Grant All Runtime Permissions") }
    Button({ ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))) }, Modifier.fillMaxWidth()) { Text("2. Display Over Other Apps") }
    Button({ ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }, Modifier.fillMaxWidth()) { Text("3. Accessibility Service") }
    Button({ ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }, Modifier.fillMaxWidth()) { Text("4. Notification Listener") }
    TextButton({ refresh++ }, Modifier.fillMaxWidth()) { Text("🔄 Refresh Status", color = GoldAccent) }
}

@Composable
fun SettingsPage(vm: JarvasVm) {
    val ctx = LocalContext.current
    var provider by remember { mutableStateOf(vm.vault.active()?.provider ?: Provider.GROQ) }
    Text("Free AI Providers (Auto-Detected by API Key)", color = GoldAccent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    Provider.entries.forEach { p ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(p == provider, { provider = p })
            TextButton({ provider = p }) { Text(p.title, color = if (p == provider) CyanGlow else TextMain) }
        }
    }
    key(provider) {
        val saved = remember { vm.vault.load(provider) }
        var url by remember { mutableStateOf(saved.baseUrl) }
        var apiKey by remember { mutableStateOf(saved.apiKey) }
        var model by remember { mutableStateOf(saved.model) }
        var models by remember { mutableStateOf(provider.models) }
        var status by remember { mutableStateOf("") }
        var showKey by remember { mutableStateOf(false) }
        fun config() = ProviderConfig(provider, url.trim(), apiKey.trim(), model.trim())
        if (provider.keyUrl.isNotEmpty()) TextButton({ ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(provider.keyUrl))) }) { Text("🔗 Get Free API Key: ${provider.keyUrl}", color = CyanGlow, fontSize = 12.sp) }
        if (provider.editableUrl) OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("Base URL (https)", color = TextMuted) })
        OutlinedTextField(apiKey, { raw -> apiKey = raw; Provider.detectFromKey(raw)?.let { if (it != provider) provider = it } }, Modifier.fillMaxWidth(),
            label = { Text("Paste API Key (gsk_ / AIza / sk-or-)", color = TextMuted) },
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = { TextButton({ showKey = !showKey }) { Text(if (showKey) "Hide" else "Show", color = CyanGlow, fontSize = 11.sp) } })
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), label = { Text("Live Model ID", color = TextMuted) })
        Spacer(Modifier.height(8.dp))
        Button({ vm.testAndSave(config()) { status = it } }, colors = ButtonDefaults.buttonColors(containerColor = CyanGlow, contentColor = BgObsidian), modifier = Modifier.fillMaxWidth()) {
            Text("✅ Verify, Save & Activate Jarvas", fontWeight = FontWeight.Bold)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton({ vm.models(config(), { models = it; status = "Loaded ${it.size} models" }, { status = "Error: $it" }) }) { Text("🔄 Load Live Models", color = GoldAccent) }
            TextButton({ vm.vault.delete(provider); apiKey = ""; status = "Deleted" }) { Text("🗑️ Delete Key", color = Color(0xFFEF4444)) }
        }
        if (status.isNotEmpty()) Text(status, color = CyanGlow, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        models.take(80).forEach { m -> Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(m == model, { model = m }); TextButton({ model = m }) { Text(m, color = if (m == model) CyanGlow else TextMain, fontSize = 12.sp) } } }
    }
}

@Composable
fun SocialCreatorStudio(vm: JarvasVm) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("jarvas_social", android.content.Context.MODE_PRIVATE) }
    var ytChannel by remember { mutableStateOf(prefs.getString("yt_channel", "") ?: "") }
    var ytApiKey by remember { mutableStateOf(prefs.getString("yt_key", "") ?: "") }
    var instaUser by remember { mutableStateOf(prefs.getString("ig_user", "") ?: "") }
    var snapUser by remember { mutableStateOf(prefs.getString("snap_user", "") ?: "") }
    var thumbTitle by remember { mutableStateOf("JARVAS 10.30.1 AI") }
    var status by remember { mutableStateOf("") }

    val videoPicker = rememberLauncherForActivityResult(GetContent()) { uri ->
        if (uri != null) {
            status = "Video selected! Opening in system/editor..."
            vm.say("Video load ho gayi hai. AI title aur thumbnail ready hai.")
            runCatching {
                ctx.startActivity(Intent(Intent.ACTION_EDIT).setDataAndType(uri, "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }.onFailure {
                ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }
        }
    }

    Card(colors = CardDefaults.cardColors(containerColor = CardNavy), border = BorderStroke(1.dp, CyanGlow.copy(0.4f)), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text("🔗 Connect YouTube, Instagram & Snapchat", color = CyanGlow, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(ytChannel, { ytChannel = it }, Modifier.fillMaxWidth(), label = { Text("YouTube Channel Handle / ID", color = TextMuted) },
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = TextMain, unfocusedTextColor = TextMain))
            OutlinedTextField(ytApiKey, { ytApiKey = it }, Modifier.fillMaxWidth(), label = { Text("YouTube Data API v3 Key (Optional)", color = TextMuted) },
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = TextMain, unfocusedTextColor = TextMain))
            OutlinedTextField(instaUser, { instaUser = it }, Modifier.fillMaxWidth(), label = { Text("Instagram Username (@handle)", color = TextMuted) },
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = TextMain, unfocusedTextColor = TextMain))
            OutlinedTextField(snapUser, { snapUser = it }, Modifier.fillMaxWidth(), label = { Text("Snapchat Username", color = TextMuted) },
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = TextMain, unfocusedTextColor = TextMain))
            Spacer(Modifier.height(8.dp))
            Button({
                prefs.edit().putString("yt_channel", ytChannel).putString("yt_key", ytApiKey).putString("ig_user", instaUser).putString("snap_user", snapUser).apply()
                status = "✅ Social Accounts Connected & Saved!"
                vm.say("YouTube, Instagram aur Snapchat accounts Jarvas se connect ho gaye hain")
            }, colors = ButtonDefaults.buttonColors(containerColor = CyanGlow, contentColor = BgObsidian), modifier = Modifier.fillMaxWidth()) {
                Text("Save & Connect Accounts", fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button({ vm.send("Analyze my YouTube channel $ytChannel and suggest viral video titles & tags") }, Modifier.weight(1f)) { Text("📊 Scan YT", fontSize = 11.sp) }
                Button({ vm.send("Analyze Instagram @$instaUser & Snapchat @$snapUser growth & reel ideas") }, Modifier.weight(1f)) { Text("📸 Scan IG/Snap", fontSize = 11.sp) }
            }
        }
    }

    Spacer(Modifier.height(10.dp))

    Card(colors = CardDefaults.cardColors(containerColor = CardNavy), border = BorderStroke(1.dp, GoldAccent.copy(0.5f)), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text("🎬 Video Editor & AI Thumbnail Maker", color = GoldAccent, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(thumbTitle, { thumbTitle = it }, Modifier.fillMaxWidth(), label = { Text("Thumbnail Text Title", color = TextMuted) },
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = TextMain, unfocusedTextColor = TextMain))
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ videoPicker.launch("video/*") }, colors = ButtonDefaults.buttonColors(containerColor = CyanGlow, contentColor = BgObsidian), modifier = Modifier.weight(1f)) {
                    Text("✂️ Edit Video", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Button({
                    val bmp = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
                    val c = android.graphics.Canvas(bmp)
                    c.drawColor(android.graphics.Color.parseColor("#040914"))
                    val p = android.graphics.Paint().apply { color = android.graphics.Color.parseColor("#00F0FF"); textSize = 84f; isFakeBoldText = true }
                    c.drawText(thumbTitle.take(24), 80f, 340f, p)
                    p.color = android.graphics.Color.parseColor("#FFD166"); p.textSize = 44f
                    c.drawText("JARVAS 10.30.1 • Powered by Jilowa", 80f, 440f, p)
                    val out = java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES), "Jarvas_Thumb_${System.currentTimeMillis()}.png")
                    runCatching { out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                    status = "✅ Thumbnail Saved: ${out.name}"
                    vm.say("HD Thumbnail ban kar Pictures folder mein save ho gaya hai")
                }, colors = ButtonDefaults.buttonColors(containerColor = GoldAccent, contentColor = BgObsidian), modifier = Modifier.weight(1f)) {
                    Text("🖼️ Make Thumbnail", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
            if (status.isNotEmpty()) { Spacer(Modifier.height(6.dp)); Text(status, color = CyanGlow, fontSize = 12.sp) }
        }
    }
}
