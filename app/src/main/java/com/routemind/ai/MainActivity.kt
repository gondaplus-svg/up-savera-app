package com.routemind.ai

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
                loadModel = ::loadModel,
                ask = ::ask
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

    private suspend fun loadModel(): String = withContext(Dispatchers.IO) {
        val model = File(filesDir, "model.litertlm")
        if (!model.exists()) return@withContext "पहले संगत .litertlm मॉडल डाउनलोड या इम्पोर्ट करें।"
        try {
            conversation?.close(); engine?.close()
            val e = Engine(EngineConfig(modelPath = model.absolutePath, cacheDir = cacheDir.absolutePath, visionBackend = Backend.GPU()))
            e.initialize()
            engine = e
            conversation = e.createConversation()
            "ऑफलाइन AI तैयार है।"
        } catch (e: Exception) { "मॉडल लोड नहीं हुआ: ${e.message}" }
    }

    private suspend fun ask(prompt: String): String = withContext(Dispatchers.IO) {
        val c = conversation ?: return@withContext "पहले ऑफलाइन मॉडल लोड करें।"
        try {
            val out = StringBuilder()
            c.sendMessageAsync(Contents.of(Content.Text(prompt))).collect { out.append(it.toString()) }
            out.toString().ifBlank { "कोई उत्तर प्राप्त नहीं हुआ।" }
        } catch (e: Exception) { "उत्तर तैयार नहीं हुआ: ${e.message}" }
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
    loadModel: suspend () -> String,
    ask: suspend (String) -> String
) {
    val messages = remember { mutableStateListOf<ChatLine>().apply { addAll(history()) } }
    var input by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("पहली बार मॉडल डाउनलोड/इम्पोर्ट करें।") }
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<String?>(null) }
    var task by remember { mutableStateOf("ask") }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) { pending = uri.toString(); task = "import"; busy = true } }

    MaterialTheme {
        Scaffold(topBar = { TopAppBar(title = { Text("RouteMind AI") }) }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(12.dp)) {
                Text(status, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { modelPicker.launch(arrayOf("*/*")) }, enabled = !busy) { Text("मॉडल चुनें") }
                    OutlinedButton(onClick = { task = "load"; busy = true }, enabled = !busy) { Text("मॉडल लोड करें") }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(messages) { m -> Surface(color = if (m.user) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) { Text(m.text, Modifier.fillMaxWidth().padding(12.dp)) } }
                }
                OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(), label = { Text("अपना सवाल लिखें") }, enabled = !busy)
                Button(onClick = {
                    val p = input.trim()
                    if (p.isNotEmpty() && !busy) {
                        input = ""; messages.add(ChatLine(p, true)); save(messages.toList())
                        pending = p; task = "ask"; busy = true
                    }
                }, Modifier.fillMaxWidth(), enabled = input.isNotBlank() && !busy) { Text(if (busy) "कृपया प्रतीक्षा करें…" else "भेजें") }
            }
        }
    }
    LaunchedEffect(busy, pending, task) {
        if (!busy) return@LaunchedEffect
        try {
            status = when (task) {
                "import" -> importModel(Uri.parse(pending!!))
                "load" -> loadModel()
                else -> {
                    val reply = ask(pending ?: "")
                    messages.add(ChatLine(reply, false)); save(messages.toList()); "उत्तर तैयार है।"
                }
            }
            if (task != "ask") pending = null
        } finally { busy = false }
    }
}
