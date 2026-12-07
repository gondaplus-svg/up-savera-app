package com.osia.offline

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.*
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { OsiaApp() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OsiaApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val workManager = remember { WorkManager.getInstance(context) }
    val modelFile = remember { ModelFiles.modelFile(context) }
    val chatDao = remember { ChatDatabase.get(context).messages() }
    val chatMessages = remember { chatDao.observeAll() }.collectAsStateWithLifecycle(initialValue = emptyList())
    var prompt by remember { mutableStateOf("") }
    var selectedImage by remember { mutableStateOf<Uri?>(null) }
    var answer by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var ai by remember { mutableStateOf<LocalAiEngine?>(null) }
    var modelReady by remember { mutableStateOf(modelFile.exists() && modelFile.length() == ModelFiles.EXPECTED_BYTES) }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { selectedImage = it }
    val requests = remember { workManager.getWorkInfosForUniqueWorkFlow(ModelDownloadWorker.UNIQUE_WORK) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val currentWork = requests.value.firstOrNull()
    val downloadPercent = currentWork?.progress?.getInt(ModelDownloadWorker.KEY_PROGRESS, 0) ?: 0
    val downloading = currentWork?.state == WorkInfo.State.RUNNING || currentWork?.state == WorkInfo.State.ENQUEUED

    LaunchedEffect(currentWork?.state) {
        if (currentWork?.state == WorkInfo.State.SUCCEEDED) {
            modelReady = modelFile.exists() && modelFile.length() == ModelFiles.EXPECTED_BYTES
        }
    }
    val currentAi by rememberUpdatedState(ai)
    DisposableEffect(Unit) {
        onDispose { currentAi?.close() }
    }

    MaterialTheme {
        Scaffold(topBar = { TopAppBar(title = { Text("OSIA Offline AI") }) }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Gemma 4 E2B IT", style = MaterialTheme.typography.titleMedium)
                Text(if (modelReady) "मॉडल फोन में उपलब्ध है। AI ऑफलाइन चलेगा।" else "पहली बार लगभग 2.59 GB मॉडल डाउनलोड करना होगा।")
                if (!modelReady) {
                    Button(
                        enabled = !downloading,
                        onClick = {
                            val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
                                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                                .build()
                            workManager.enqueueUniqueWork(ModelDownloadWorker.UNIQUE_WORK, ExistingWorkPolicy.KEEP, request)
                        }
                    ) { Text(if (downloading) "डाउनलोड जारी है" else "मॉडल डाउनलोड करें") }
                    if (downloading) LinearProgressIndicator(progress = { downloadPercent / 100f }, modifier = Modifier.fillMaxWidth())
                    if (downloading) Text("$downloadPercent% डाउनलोड")
                    if (currentWork?.state == WorkInfo.State.FAILED) Text("डाउनलोड असफल। इंटरनेट और स्टोरेज जाँचकर दोबारा प्रयास करें।", color = MaterialTheme.colorScheme.error)
                } else {
                    OutlinedTextField(value = prompt, onValueChange = { prompt = it }, modifier = Modifier.fillMaxWidth(), label = { Text("अपना सवाल लिखें") }, minLines = 3)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { imagePicker.launch("image/*") }) { Text(if (selectedImage == null) "फोटो चुनें" else "फोटो बदलें") }
                        Button(enabled = !busy && (prompt.isNotBlank() || selectedImage != null), onClick = {
                            scope.launch {
                                busy = true; error = null; answer = ""
                                try {
                                    val engine = ai ?: LocalAiEngine(modelFile).also { it.initialize(); ai = it }
                                    val imageFile = selectedImage?.let { ModelFiles.copyImageToCache(context, it) }
                                    chatDao.insert(ChatMessageEntity(role = "user", content = prompt.ifBlank { "[फोटो का विश्लेषण]" }))
                                    answer = engine.ask(prompt, imageFile)
                                    chatDao.insert(ChatMessageEntity(role = "assistant", content = answer))
                                    imageFile?.delete()
                                } catch (t: Throwable) { error = t.message ?: "AI inference failed" }
                                finally { busy = false }
                            }
                        }) { Text(if (busy) "जवाब तैयार हो रहा है…" else "पूछें") }
                    }
                    selectedImage?.let { Text("फोटो चुनी गई है।") }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(chatMessages.value, key = { it.id }) { message ->
                            Surface(color = if (message.role == "user") MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
                                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                    Text(if (message.role == "user") "आप" else "OSIA", style = MaterialTheme.typography.labelMedium)
                                    Text(message.content)
                                }
                            }
                        }
                    }
                }
                Text("चैट हिस्ट्री फोन में स्थानीय रूप से सेव होती है। AI जवाब बनाने के लिए कोई सर्वर/API कॉल नहीं है।")
            }
        }
    }
}
