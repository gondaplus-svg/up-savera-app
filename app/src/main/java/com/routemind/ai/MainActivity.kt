package com.routemind.ai

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Backend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.security.MessageDigest
import java.net.URL

private data class ChatLine(val text: String, val user: Boolean)

class MainActivity : ComponentActivity() {
    private var engine: Engine? = null
    private var conversation: com.google.ai.edge.litertlm.Conversation? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            RouteMindApp(
                history = ::readHistory,
                save = ::saveHistory,
                importModel = ::importModel,
                downloadModel = ::downloadModel,
                loadModel = ::loadModel,
                exitApp = { finish() },
                ask = ::ask,
                copyImage = ::copyImage,
                openModelTerms = {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://huggingface.co/litert-community/InternVL3_5-1B")))
                }
            )
        }
    }

    private fun readHistory(): List<ChatLine> = try {
        val a = JSONArray(getSharedPreferences("routemind", MODE_PRIVATE).getString("history", "[]"))
        (0 until a.length()).map { i -> a.getJSONObject(i).let { ChatLine(it.getString("text"), it.getBoolean("user")) } }
    } catch (_: Exception) { emptyList() }

    private fun saveHistory(lines: List<ChatLine>) {
        val a = JSONArray()
        lines.takeLast(120).forEach { a.put(JSONObject().put("text", it.text).put("user", it.user)) }
        getSharedPreferences("routemind", MODE_PRIVATE).edit().putString("history", a.toString()).apply()
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private suspend fun importModel(uri: Uri): String = withContext(Dispatchers.IO) {
        val temp = File(filesDir, "model.importing")
        try {
            contentResolver.openInputStream(uri)?.use { input -> temp.outputStream().buffered().use(input::copyTo) }
                ?: return@withContext "चुनी गई फाइल पढ़ी नहीं जा सकी।"
            if (temp.length() != 819_838_976L || sha256(temp) != "f861075ddc32895ae9e3f395889e0eba25ab99afd3a9596041ca3d1737cbd689") {
                temp.delete()
                return@withContext "यह InternVL 3.5-1B मॉडल की सही फाइल नहीं है या फाइल अधूरी/क्षतिग्रस्त है।"
            }
            val modelDir = File(filesDir, "models").apply { mkdirs() }
            val target = File(modelDir, "InternVL3_5-1B-model.litertlm")
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) return@withContext "मॉडल फाइल सेव नहीं हो सकी।"
            "सही InternVL 3.5-1B मॉडल इम्पोर्ट और सत्यापित हो गया। अब मॉडल लोड करें।"
        } catch (e: Exception) {
            temp.delete()
            "मॉडल इम्पोर्ट विफल: ${e.message}"
        }
    }

    private suspend fun downloadModel(progress: (String) -> Unit, shouldCancel: () -> Boolean): String =
        withContext(Dispatchers.IO) {
            try {
                val workManager = androidx.work.WorkManager.getInstance(this@MainActivity)
                val existing = workManager.getWorkInfosForUniqueWork(ModelDownloadWorker.UNIQUE_WORK).get()
                val active = existing.firstOrNull {
                    it.state == androidx.work.WorkInfo.State.RUNNING ||
                        it.state == androidx.work.WorkInfo.State.ENQUEUED ||
                        it.state == androidx.work.WorkInfo.State.BLOCKED
                }
                val request = if (active != null) null else {
                    val data = androidx.work.Data.Builder()
                        .putLong(ModelDownloadWorker.KEY_SIZE, ModelDownloadWorker.EXPECTED_SIZE)
                        .putString(ModelDownloadWorker.KEY_SHA, ModelDownloadWorker.EXPECTED_SHA)
                        .build()
                    androidx.work.OneTimeWorkRequestBuilder<ModelDownloadWorker>()
                        .setInputData(data)
                        .setConstraints(androidx.work.Constraints.Builder()
                            .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED)
                            .build())
                        .build()
                }
                val workId = active?.id ?: run {
                    val req = request!!
                    workManager.enqueueUniqueWork(
                        ModelDownloadWorker.UNIQUE_WORK,
                        androidx.work.ExistingWorkPolicy.KEEP,
                        req
                    ).result.get()
                    req.id
                }
                while (true) {
                    if (shouldCancel()) {
                        workManager.cancelWorkById(workId)
                        return@withContext "डाउनलोड रोका गया। अगली बार इसी अधूरी फाइल से जारी होगा।"
                    }
                    val info = workManager.getWorkInfoById(workId).get()
                        ?: return@withContext "डाउनलोड की स्थिति प्राप्त नहीं हुई। दोबारा प्रयास करें।"
                    val message = info.progress.getString("message")
                    val percent = info.progress.getInt("progress", 0)
                    if (!message.isNullOrBlank()) {
                        withContext(Dispatchers.Main) { progress(message) }
                    } else if (percent > 0) {
                        withContext(Dispatchers.Main) { progress("InternVL 3.5 डाउनलोड: $percent%") }
                    }
                    when (info.state) {
                        androidx.work.WorkInfo.State.SUCCEEDED ->
                            return@withContext "InternVL 3.5-1B मॉडल डाउनलोड और सत्यापित हो गया।"
                        androidx.work.WorkInfo.State.FAILED ->
                            return@withContext "मॉडल डाउनलोड विफल: ${info.outputData.getString("error") ?: "अज्ञात त्रुटि"}"
                        androidx.work.WorkInfo.State.CANCELLED ->
                            return@withContext "डाउनलोड रोका गया। अगली बार इसी अधूरी फाइल से जारी होगा।"
                        else -> kotlinx.coroutines.delay(500)
                    }
                }
                "डाउनलोड प्रक्रिया समाप्त हुई।"
            } catch (e: Exception) {
                "डाउनलोड स्थिति प्राप्त नहीं हुई: ${e.message}"
            }
        }


    private suspend fun loadModel(): String = withContext(Dispatchers.IO) {
        val model = File(File(filesDir, "models"), "InternVL3_5-1B-model.litertlm")
        val expectedSize = ModelDownloadWorker.EXPECTED_SIZE
        val expectedSha = ModelDownloadWorker.EXPECTED_SHA
        if (!model.exists()) return@withContext "पहले InternVL 3.5-1B मॉडल डाउनलोड करें।"
        if (model.length() != expectedSize || sha256(model) != expectedSha) {
            return@withContext "मॉडल फाइल की जाँच विफल हुई। कृपया मॉडल दोबारा डाउनलोड करें।"
        }
        try {
            conversation?.close()
            engine?.close()
            val gpu = Engine(EngineConfig(
                modelPath = model.absolutePath,
                cacheDir = cacheDir.absolutePath,
                backend = Backend.GPU(),
                visionBackend = Backend.GPU()
            ))
            try {
                gpu.initialize()
                engine = gpu
                conversation = gpu.createConversation()
                "ऑफलाइन AI तैयार है। GPU मोड सक्रिय है।"
            } catch (_: Exception) {
                gpu.close()
                val cpu = Engine(EngineConfig(
                    modelPath = model.absolutePath,
                    cacheDir = cacheDir.absolutePath,
                    backend = Backend.CPU(),
                    visionBackend = Backend.CPU()
                ))
                cpu.initialize()
                engine = cpu
                conversation = cpu.createConversation()
                "ऑफलाइन AI तैयार है। CPU मोड सक्रिय है।"
            }
        } catch (e: Exception) {
            "मॉडल लोड नहीं हुआ: ${e.message}"
        }
    }

    private suspend fun ask(prompt: String, imagePath: String?): String = withContext(Dispatchers.IO) {
        val c = conversation ?: return@withContext "पहले ऑफलाइन मॉडल लोड करें।"
        try {
            val contents = if (imagePath.isNullOrBlank()) {
                Contents.of(Content.Text(prompt))
            } else {
                Contents.of(
                    Content.ImageFile(imagePath),
                    Content.Text(prompt.ifBlank { "इस तस्वीर का हिंदी में विश्लेषण करें।" })
                )
            }
            val output = StringBuilder()
            c.sendMessageAsync(contents).collect { chunk -> output.append(chunk.toString()) }
            output.toString().ifBlank { "मॉडल से कोई उत्तर प्राप्त नहीं हुआ।" }
        } catch (e: Exception) {
            "उत्तर तैयार नहीं हुआ: ${e.message}"
        }
    }

    private suspend fun copyImage(uri: Uri): String = withContext(Dispatchers.IO) {
        val extension = when (contentResolver.getType(uri)?.lowercase()) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/heic", "image/heif" -> "heic"
            else -> "jpg"
        }
        val file = File(cacheDir, "selected-image-${System.currentTimeMillis()}.$extension")
        contentResolver.openInputStream(uri)?.use { input ->
            file.outputStream().buffered().use(input::copyTo)
        } ?: throw IllegalStateException("तस्वीर पढ़ी नहीं जा सकी")
        file.absolutePath
    }

    override fun onDestroy() {
        conversation?.close()
        engine?.close()
        super.onDestroy()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RouteMindApp(
    history: () -> List<ChatLine>,
    save: (List<ChatLine>) -> Unit,
    importModel: suspend (Uri) -> String,
    downloadModel: suspend ((String) -> Unit, () -> Boolean) -> String,
    loadModel: suspend () -> String,
    exitApp: () -> Unit,
    ask: suspend (String, String?) -> String,
    copyImage: suspend (Uri) -> String,
    openModelTerms: () -> Unit
) {
    val messages = remember { mutableStateListOf<ChatLine>().apply { addAll(history()) } }
    var input by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("पहली बार लगभग 2.6 GB मॉडल डाउनलोड करें।") }
    var busy by remember { mutableStateOf(false) }
    var modelReady by remember { mutableStateOf(false) }
    var modelDownloaded by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var cancelDownload by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<String?>(null) }
    var task by remember { mutableStateOf("ask") }
    var selectedImage by remember { mutableStateOf<String?>(null) }

    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { pending = uri.toString(); task = "import"; busy = true }
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) { pending = uri.toString(); task = "image"; busy = true }
    }

    MaterialTheme {
        Scaffold(topBar = { TopAppBar(title = { Text("RouteMind AI") }) }) { pad ->
            Column(
                Modifier.fillMaxSize().padding(pad).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(status, style = MaterialTheme.typography.bodySmall)
                if (!modelDownloaded) {
                    Button(
                        onClick = { task = "download"; busy = true },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("InternVL 3.5-1B मॉडल डाउनलोड करें (818 MB)") }
                    if (busy && task == "download") {
                        LinearProgressIndicator(
                            progress = downloadProgress,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { cancelDownload = true }) { Text("डाउनलोड रोकें") }
                            OutlinedButton(onClick = exitApp) { Text("बंद करें") }
                        }
                    }
                }
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(messages) { message ->
                        Surface(
                            color = if (message.user) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant,
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Text(message.text, Modifier.fillMaxWidth().padding(12.dp))
                        }
                    }
                }
                if (selectedImage != null) Text("तस्वीर चुनी गई है।")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { imagePicker.launch("image/*") }, enabled = modelReady && !busy) {
                        Text("फोटो चुनें")
                    }
                    OutlinedButton(
                        onClick = { selectedImage = null },
                        enabled = modelReady && !busy && selectedImage != null
                    ) { Text("फोटो हटाएँ") }
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("अपना सवाल लिखें") },
                    enabled = modelReady && !busy
                )
                Button(
                    onClick = {
                        val prompt = input.trim()
                        if ((prompt.isNotEmpty() || selectedImage != null) && !busy) {
                            val shown = if (selectedImage != null) "फोटो: ${prompt.ifBlank { "विश्लेषण करें" }}" else prompt
                            messages.add(ChatLine(shown, true))
                            save(messages.toList())
                            input = ""
                            pending = prompt
                            task = "ask"
                            busy = true
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = modelReady && (input.isNotBlank() || selectedImage != null) && !busy
                ) { Text(if (busy) "कृपया प्रतीक्षा करें…" else "भेजें") }
            }
        }
    }

    LaunchedEffect(Unit) {
        val loaded = loadModel()
        if (loaded.startsWith("ऑफलाइन AI तैयार है")) {
            modelReady = true
            modelDownloaded = true
            status = "ऑफलाइन AI तैयार है। इंटरनेट की आवश्यकता नहीं है।"
        } else {
            modelDownloaded = !loaded.startsWith("पहले InternVL 3.5-1B मॉडल डाउनलोड करें") &&
                !loaded.startsWith("मॉडल फाइल की जाँच विफल")
            status = if (modelDownloaded) loaded else "पहली बार मॉडल डाउनलोड करें।"
        }
    }

    LaunchedEffect(busy, pending, task) {
        if (!busy) return@LaunchedEffect
        try {
            status = when (task) {
                "import" -> importModel(Uri.parse(pending!!))
                "image" -> {
                    selectedImage = copyImage(Uri.parse(pending!!))
                    "तस्वीर चुन ली गई है। अब सवाल लिखकर भेजें।"
                }
                "download" -> {
                    cancelDownload = false
                    downloadProgress = 0f
                    val result = downloadModel({ progress ->
                        status = progress
                        Regex("(\\d{1,3})%").find(progress)?.groupValues?.get(1)?.toFloatOrNull()?.let {
                            downloadProgress = (it / 100f).coerceIn(0f, 1f)
                        }
                    }, { cancelDownload })
                    if (result.startsWith("InternVL 3.5-1B मॉडल डाउनलोड और सत्यापित हो गया")) {
                        status = "डाउनलोड पूरा। मॉडल अपने-आप लोड हो रहा है…"
                        val loaded = loadModel()
                        modelReady = loaded.startsWith("ऑफलाइन AI तैयार है")
                        modelDownloaded = true
                        loaded
                    } else result
                }
                "load" -> {
                    val loaded = loadModel()
                    modelReady = loaded.startsWith("ऑफलाइन AI तैयार है")
                    modelDownloaded = !loaded.startsWith("पहले InternVL 3.5-1B मॉडल डाउनलोड करें") &&
                        !loaded.startsWith("मॉडल फाइल की जाँच विफल")
                    loaded
                }
                else -> {
                    val reply = ask(pending.orEmpty(), selectedImage)
                    messages.add(ChatLine(reply, false))
                    save(messages.toList())
                    selectedImage = null
                    "उत्तर तैयार है।"
                }
            }
            if (task != "ask") pending = null
        } catch (e: Exception) {
            status = "कार्य पूरा नहीं हुआ: ${e.message}"
        } finally {
            busy = false
        }
    }
}
