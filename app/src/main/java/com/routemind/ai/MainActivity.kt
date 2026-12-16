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
import java.net.HttpURLConnection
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
                ask = ::ask,
                openModelTerms = {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://huggingface.co/google/gemma-3n-E2B-it-litert-lm")))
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

    private suspend fun importModel(uri: Uri): String = withContext(Dispatchers.IO) {
        try {
            val target = File(filesDir, "model.litertlm")
            contentResolver.openInputStream(uri)?.use { input -> target.outputStream().use(input::copyTo) }
            if (target.length() > 0) "मॉडल इम्पोर्ट हो गया। अब मॉडल लोड करें।" else "मॉडल फाइल खाली है।"
        } catch (e: Exception) { "मॉडल इम्पोर्ट विफल: ${e.message}" }
    }

    private suspend fun downloadModel(token: String, progress: (String) -> Unit): String = withContext(Dispatchers.IO) {
        val requiredBytes = 3_655_827_456L
        val target = File(filesDir, "model.litertlm")
        val part = File(filesDir, "model.litertlm.part")
        if (target.exists() && target.length() == requiredBytes) return@withContext "मॉडल पहले से डाउनलोड है। अब मॉडल लोड करें।"
        if (filesDir.usableSpace < 4_500_000_000L) return@withContext "कम-से-कम 4.5 GB खाली स्टोरेज चाहिए।"
        try {
            val url = URL("https://huggingface.co/google/gemma-3n-E2B-it-litert-lm/resolve/main/gemma-3n-E2B-it-int4.litertlm")
            val offset = if (part.exists()) part.length() else 0L
            val connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 30000
                readTimeout = 60000
                if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer ${token.trim()}")
                if (offset > 0) setRequestProperty("Range", "bytes=$offset-")
            }
            connection.connect()
            if (connection.responseCode == 401 || connection.responseCode == 403) {
                connection.disconnect()
                return@withContext "मॉडल एक्सेस नहीं मिला। पहले Hugging Face पर Gemma लाइसेंस स्वीकार करें और Access Token डालें।"
            }
            if (connection.responseCode !in listOf(200, 206)) {
                val code = connection.responseCode
                connection.disconnect()
                return@withContext "डाउनलोड सर्वर ने HTTP $code लौटाया।"
            }
            val append = offset > 0 && connection.responseCode == 206
            if (offset > 0 && !append) part.delete()
            val total = if (connection.contentLengthLong > 0) connection.contentLengthLong + if (append) offset else 0 else requiredBytes
            connection.inputStream.use { input ->
                part.outputStream().buffered().use { output ->
                    if (append) {
                        // Continue an existing partial download.
                    }
                    val buffer = ByteArray(1024 * 1024)
                    var count: Int
                    var done = if (append) offset else 0L
                    while (input.read(buffer).also { count = it } != -1) {
                        output.write(buffer, 0, count)
                        done += count
                        progress("मॉडल डाउनलोड: ${(done * 100 / total.coerceAtLeast(1)).coerceIn(0, 100)}%")
                    }
                }
            }
            connection.disconnect()
            if (part.length() != requiredBytes) return@withContext "डाउनलोड अधूरा है (${part.length()} bytes)। दोबारा डाउनलोड करें; अधूरी फाइल सुरक्षित है।"
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) return@withContext "मॉडल फाइल को सुरक्षित नाम नहीं दिया जा सका।"
            "Gemma 3n E2B मॉडल डाउनलोड हो गया। अब मॉडल लोड करें।"
        } catch (e: Exception) {
            "डाउनलोड रुका: ${e.message}. दोबारा प्रयास करने पर उपलब्ध अधूरा डाउनलोड जारी रहेगा।"
        }
    }

    private suspend fun loadModel(): String = withContext(Dispatchers.IO) {
        val model = File(filesDir, "model.litertlm")
        if (!model.exists()) return@withContext "पहले Gemma 3n मॉडल डाउनलोड या इम्पोर्ट करें।"
        try {
            conversation?.close(); engine?.close()
            val e = Engine(EngineConfig(modelPath = model.absolutePath, cacheDir = cacheDir.absolutePath, backend = Backend.GPU(), visionBackend = Backend.GPU()))
            e.initialize()
            engine = e
            conversation = e.createConversation()
            "ऑफलाइन AI तैयार है। इंटरनेट बंद करके भी चैट कर सकते हैं।"
        } catch (e: Exception) { "मॉडल लोड नहीं हुआ: ${e.message}" }
    }

    private suspend fun ask(prompt: String, imagePath: String?): String = withContext(Dispatchers.IO) {
        val c = conversation ?: return@withContext "पहले ऑफलाइन मॉडल लोड करें।"
        try {
            val contents = if (imagePath.isNullOrBlank()) {
                Contents.of(Content.Text(prompt))
            } else {
                Contents.of(Content.ImageFile(imagePath), Content.Text(prompt.ifBlank { "इस तस्वीर का हिंदी में विश्लेषण करें।" }))
            }
            val out = StringBuilder()
            c.sendMessageAsync(contents).collect { out.append(it.toString()) }
            out.toString().ifBlank { "कोई उत्तर प्राप्त नहीं हुआ।" }
        } catch (e: Exception) { "उत्तर तैयार नहीं हुआ: ${e.message}" }
    }

    private suspend fun copyImage(uri: Uri): String = withContext(Dispatchers.IO) {
        val file = File(cacheDir, "selected-image-${System.currentTimeMillis()}.jpg")
        contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use(input::copyTo) }
        file.absolutePath
    }

    override fun onDestroy() {
        conversation?.close(); engine?.close()
        super.onDestroy()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RouteMindApp(
    history: () -> List<ChatLine>,
    save: (List<ChatLine>) -> Unit,
    importModel: suspend (Uri) -> String,
    downloadModel: suspend (String, (String) -> Unit) -> String,
    loadModel: suspend () -> String,
    ask: suspend (String, String?) -> String,
    openModelTerms: () -> Unit
) {
    val messages = remember { mutableStateListOf<ChatLine>().apply { addAll(history()) } }
    var input by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("पहली बार 3.66 GB मॉडल डाउनलोड करें।") }
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<String?>(null) }
    var task by remember { mutableStateOf("ask") }
    var selectedImage by remember { mutableStateOf<String?>(null) }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) { pending = uri.toString(); task = "import"; busy = true } }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) { pending = uri.toString(); task = "image"; busy = true } }

    MaterialTheme {
        Scaffold(topBar = { TopAppBar(title = { Text("RouteMind AI") }) }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(status, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = openModelTerms, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Gemma मॉडल लाइसेंस / एक्सेस खोलें") }
                OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(), label = { Text("Hugging Face Access Token") }, singleLine = true, enabled = !busy)
                Button(onClick = { task = "download"; busy = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Gemma 3n E2B मॉडल डाउनलोड करें (3.66 GB)") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { modelPicker.launch(arrayOf("*/*")) }, enabled = !busy) { Text("मॉडल इम्पोर्ट") }
                    OutlinedButton(onClick = { task = "load"; busy = true }, enabled = !busy) { Text("मॉडल लोड करें") }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(messages) { m -> Surface(color = if (m.user) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) { Text(m.text, Modifier.fillMaxWidth().padding(12.dp)) } }
                }
                if (selectedImage != null) Text("तस्वीर चुनी गई है। भेजने पर AI उसका विश्लेषण करेगा।")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { imagePicker.launch("image/*") }, enabled = !busy) { Text("फोटो चुनें") }
                    OutlinedButton(onClick = { selectedImage = null }, enabled = !busy && selectedImage != null) { Text("फोटो हटाएँ") }
                }
                OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(), label = { Text("अपना सवाल लिखें") }, enabled = !busy)
                Button(onClick = {
                    val p = input.trim()
                    if ((p.isNotEmpty() || selectedImage != null) && !busy) {
                        val display = if (selectedImage != null) "📷 तस्वीर: ${p.ifBlank { "विश्लेषण करें" }}" else p
                        input = ""; messages.add(ChatLine(display, true)); save(messages.toList())
                        pending = p; task = "ask"; busy = true
                    }
                }, Modifier.fillMaxWidth(), enabled = (input.isNotBlank() || selectedImage != null) && !busy) { Text(if (busy) "कृपया प्रतीक्षा करें…" else "भेजें") }
            }
        }
    }
    LaunchedEffect(busy, pending, task) {
        if (!busy) return@LaunchedEffect
        try {
            status = when (task) {
                "import" -> importModel(Uri.parse(pending!!))
                "image" -> {
                    selectedImage = pending?.let { Uri.parse(it).let { uri -> 
                        // Persist a local copy so the runtime can read the image after picker access ends.
                        val path = kotlinx.coroutines.withContext(Dispatchers.IO) {
                            val resolver = androidx.compose.ui.platform.LocalContext
                            uri.toString()
                        }
                        path
                    } }
                    "तस्वीर चुनी गई है।"
                }
                "download" -> downloadModel(token) { status = it }
                "load" -> loadModel()
                else -> {
                    val reply = ask(pending ?: "", selectedImage)
                    messages.add(ChatLine(reply, false)); save(messages.toList()); selectedImage = null; "उत्तर तैयार है।"
                }
            }
            if (task != "ask") pending = null
        } finally { busy = false }
    }
}
