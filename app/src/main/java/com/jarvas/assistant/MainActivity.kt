package com.jarvas.assistant

import android.Manifest
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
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
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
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

class JarvasVm(app: Application) : AndroidViewModel(app) {
    val vault = ApiKeyVault(app)
    private val ai = AiClient()
    private val exec = Executor(app)
    private val main = Handler(Looper.getMainLooper())
    private val history = mutableListOf<JSONObject>()
    var log by mutableStateOf(listOf<String>()); private set
    var inCall by mutableStateOf(false); private set
    var busy by mutableStateOf(false); private set
    var pending by mutableStateOf<Pair<AgentAction, CompletableDeferred<Boolean>>?>(null); private set

    private val tts: TextToSpeech = TextToSpeech(app) {}
    private var recognizer: SpeechRecognizer? = null

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { main.post { if (inCall) listen() } }
            @Deprecated("Deprecated in Java") override fun onError(id: String?) {}
        })
    }

    private fun say(s: String) {
        log = (log + "Jarvas: $s").takeLast(50)
        tts.language = Locale.forLanguageTag(if (s.any { it in '\u0900'..'\u097F' }) "hi-IN" else "en-IN")
        tts.speak(s.take(3000), TextToSpeech.QUEUE_FLUSH, null, "reply")
    }

    fun listen() {
        val app = getApplication<Application>()
        if (!SpeechRecognizer.isRecognitionAvailable(app)) return say("Speech recognition is not available")
        tts.stop()
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(app).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onResults(r: Bundle?) {
                    r?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { send(it) }
                }
                override fun onError(error: Int) { if (inCall) { endCall(); say("I did not hear you. Call paused.") } }
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(b: Bundle?) {}
                override fun onEvent(t: Int, b: Bundle?) {}
            })
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN"))
        }
    }

    fun startCall() { inCall = true; listen() }
    fun endCall() { inCall = false; recognizer?.destroy(); recognizer = null; tts.stop() }
    fun answer(ok: Boolean) { pending?.second?.complete(ok); pending = null }

    fun send(text: String, image: Bitmap? = null) {
        if (busy || text.isBlank()) return
        busy = true
        log = log + "You: $text"
        viewModelScope.launch {
            try {
                val offline = if (image == null) Offline.parse(text) else null
                val info = if (image == null) Offline.info(getApplication(), text) else null
                val cfg = vault.active()
                when {
                    offline != null -> perform(offline)
                    info != null -> say(info)
                    cfg == null -> say("Offline mode. Add an API key in Settings for chat.")
                    else -> {
                        history.add(JSONObject().put("role", "user").put("content", text))
                        val reply = ai.chat(cfg, history, image?.let(::encode))
                        history.add(JSONObject().put("role", "assistant")
                            .put("content", reply.text.ifBlank { "Requested: ${reply.actions}" }))
                        if (reply.text.isNotBlank()) say(reply.text)
                        reply.actions.forEach { perform(it) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say("Error: ${e.message}")
            } finally { busy = false }
        }
    }

    private suspend fun perform(a: AgentAction) {
        if (a.needsConfirmation) {
            val d = CompletableDeferred<Boolean>()
            pending = a to d
            say("Please confirm on screen")
            if (!d.await()) return say("Cancelled")
        }
        say(exec.run(a))
    }

    fun scanScreen(question: String) = viewModelScope.launch {
        say("Open the screen you want me to see. Scanning in 5 seconds.")
        delay(5000)
        ScreenCaptureService.frame.value?.let { send(question, it) } ?: say("Screen sharing is off")
    }

    fun models(c: ProviderConfig, done: (List<String>) -> Unit) = viewModelScope.launch {
        try { done(ai.models(c)) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { say("Could not load models: ${e.message}") }
    }

    private fun encode(b: Bitmap) = ByteArrayOutputStream().let {
        b.compress(Bitmap.CompressFormat.JPEG, 75, it)
        Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP)
    }

    override fun onCleared() { endCall(); tts.shutdown() }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { Surface(Modifier.fillMaxSize()) { App() } } }
    }
}

@Composable
fun App(vm: JarvasVm = viewModel()) {
    var tab by remember { mutableStateOf("Home") }
    val sharing by ScreenCaptureService.active.collectAsState()
    Column(Modifier.safeDrawingPadding().padding(12.dp)) {
        Text("Jarvas 10.30.1 • Powered by Jilowa | " + (vm.vault.active()?.provider?.title ?: "Offline"))
        Text("Accessibility: ${if (JarvasAccessibilityService.instance != null) "ON" else "off"} | Screen: ${if (sharing) "SHARING" else "off"}")
        Row { listOf("Home", "Call", "Setup", "Settings").forEach { t -> TextButton({ tab = t }) { Text(t) } } }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            when (tab) {
                "Home" -> Home(vm)
                "Call" -> Call(vm, sharing)
                "Setup" -> Setup()
                else -> SettingsPage(vm)
            }
        }
    }
    vm.pending?.let { (a, _) ->
        AlertDialog(onDismissRequest = { vm.answer(false) }, title = { Text("Allow this action?") },
            text = { Text(a.toString()) },
            confirmButton = { TextButton({ vm.answer(true) }) { Text("Allow") } },
            dismissButton = { TextButton({ vm.answer(false) }) { Text("Cancel") } })
    }
}

@Composable
fun Home(vm: JarvasVm) {
    var input by remember { mutableStateOf("") }
    OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(), label = { Text("Command") })
    Row {
        Button({ vm.send(input); input = "" }, enabled = !vm.busy) { Text("Send") }
        Spacer(Modifier.width(8.dp))
        Button({ vm.listen() }) { Text("🎤 Speak") }
    }
    vm.log.asReversed().forEach { Text(it, Modifier.padding(vertical = 4.dp)) }
}

@Composable
fun Call(vm: JarvasVm, sharing: Boolean) {
    val ctx = LocalContext.current
    var question by remember { mutableStateOf("Screen scan karke batao kya hai") }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    val frame by ScreenCaptureService.frame.collectAsState()
    val camera = rememberLauncherForActivityResult(TakePicturePreview()) { b ->
        if (b != null) { photo = b; vm.send(question, b) }
    }
    val cameraPermission = rememberLauncherForActivityResult(RequestPermission()) { if (it) camera.launch(null) }
    val consent = rememberLauncherForActivityResult(StartActivityForResult()) { r ->
        if (r.resultCode == android.app.Activity.RESULT_OK) ctx.startForegroundService(
            Intent(ctx, ScreenCaptureService::class.java).putExtra("data", r.data))
    }
    Button({ if (vm.inCall) vm.endCall() else vm.startCall() }) { Text(if (vm.inCall) "End call" else "📞 Call Jarvas") }
    OutlinedTextField(question, { question = it }, Modifier.fillMaxWidth(), label = { Text("Question about image") })
    Button({ cameraPermission.launch(Manifest.permission.CAMERA) }) { Text("📷 Camera scan") }
    Button({
        if (sharing) ctx.stopService(Intent(ctx, ScreenCaptureService::class.java))
        else consent.launch(ctx.getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
    }) { Text(if (sharing) "Stop screen share" else "Share screen") }
    if (sharing) Button({ vm.scanScreen(question) }) { Text("Scan screen in 5s") }
    (if (sharing) frame else photo)?.let { Image(it.asImageBitmap(), "Preview", Modifier.height(280.dp)) }
    vm.log.takeLast(4).forEach { Text(it) }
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
    key(refresh) {
        perms.forEach {
            val ok = ctx.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED
            Text((if (ok) "✅ " else "⬜ ") + it.substringAfterLast('.'))
        }
        Text((if (Settings.canDrawOverlays(ctx)) "✅" else "⬜") + " Overlay")
        Text((if (JarvasAccessibilityService.instance != null) "✅" else "⬜") + " Accessibility")
    }
    Button({ ask.launch(perms.toTypedArray()) }) { Text("1. Grant all") }
    Button({ ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))) }) { Text("2. Overlay") }
    Button({ ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("3. Accessibility") }
    TextButton({ refresh++ }) { Text("Check again") }
}

@Composable
fun SettingsPage(vm: JarvasVm) {
    val ctx = LocalContext.current
    var provider by remember { mutableStateOf(vm.vault.active()?.provider ?: Provider.HUB) }
    Provider.entries.forEach { p ->
        Row { RadioButton(p == provider, { provider = p }); TextButton({ provider = p }) { Text(p.title) } }
    }
    key(provider) {
        val saved = remember { vm.vault.load(provider) }
        var url by remember { mutableStateOf(saved.baseUrl) }
        var apiKey by remember { mutableStateOf(saved.apiKey) }
        var model by remember { mutableStateOf(saved.model) }
        var models by remember { mutableStateOf(provider.models) }
        var status by remember { mutableStateOf("") }
        fun config() = ProviderConfig(provider, url, apiKey.trim(), model.trim())
        if (provider.keyUrl.isNotEmpty()) TextButton({
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(provider.keyUrl)))
        }) { Text("Get API key: ${provider.keyUrl}") }
        if (provider.editableUrl) OutlinedTextField(url, { url = it }, label = { Text("Base URL (https)") })
        OutlinedTextField(apiKey, { apiKey = it }, label = { Text("API key") },
            visualTransformation = PasswordVisualTransformation())
        OutlinedTextField(model, { model = it }, label = { Text("Model") })
        Button({ vm.vault.save(config()); vm.vault.activate(provider); status = "Saved and active" }) { Text("Save & Activate") }
        Row {
            TextButton({ vm.models(config()) { models = it } }) { Text("Load live models") }
            TextButton({ vm.vault.delete(provider); apiKey = ""; status = "Deleted" }) { Text("Delete key") }
        }
        Text(status)
        vm.log.lastOrNull()?.takeIf { "Could not load" in it }?.let { Text(it) }
        models.take(80).forEach { m -> Row { RadioButton(m == model, { model = m }); TextButton({ model = m }) { Text(m) } } }
    }
}
