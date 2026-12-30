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
    val chatDao = remember { ChatDatabase.get(context).messages() }
    val chatMessages = remember { chatDao.observeAll() }.collectAsStateWithLifecycle(initialValue = emptyList())

    var selectedModel by remember { mutableStateOf(AiModel.GEMMA4) }
    var activeModel by remember { mutableStateOf<AiModel?>(null) }
    var ai by remember { mutableStateOf<LocalAiEngine?>(null) }
    var prompt by remember { mutableStateOf("") }
    var selectedImage by remember { mutableStateOf<Uri?>(null) }
    var answer by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshFiles by remember { mutableIntStateOf(0) }
    var showDeleteDialog by remember { mutableStateOf(false) }

    val modelFile = remember(selectedModel, refreshFiles) { ModelFiles.modelFile(context, selectedModel) }
    val modelReady = remember(selectedModel, refreshFiles) { ModelFiles.isPresent(context, selectedModel) }
    val requests = workManager.getWorkInfosForUniqueWorkFlow(selectedModel.uniqueWork)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val currentWork = requests.value.firstOrNull()
    val downloadPercent = currentWork?.progress?.getInt(ModelDownloadWorker.KEY_PROGRESS, 0) ?: 0
    val downloading = currentWork?.state == WorkInfo.State.RUNNING || currentWork?.state == WorkInfo.State.ENQUEUED
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
        selectedImage = it
    }

    LaunchedEffect(currentWork?.state, selectedModel) {
        if (currentWork?.state == WorkInfo.State.SUCCEEDED) refreshFiles++
    }

    val currentAi by rememberUpdatedState(ai)
    DisposableEffect(Unit) {
        onDispose { currentAi?.close() }
    }

    fun switchModel(model: AiModel) {
        if (model == selectedModel) return
        ai?.close()
        ai = null
        activeModel = null
        selectedModel = model
        error = null
        answer = ""
        selectedImage = null
    }

    MaterialTheme {
        Scaffold(topBar = { TopAppBar(title = { Text("RouteMind Offline AI") }) }) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("AI मॉडल चुनें", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AiModel.entries.forEach { model ->
                        OutlinedButton(
                            enabled = !busy,
                            onClick = { switchModel(model) }
                        ) { Text(if (selectedModel == model) "✓ ${model.title}" else model.title) }
                    }
                }
                Text(
                    when {
                        activeModel == selectedModel -> "स्थिति: सक्रिय"
                        modelReady -> "स्थिति: डाउनलोड पूरा"
                        else -> "स्थिति: डाउनलोड नहीं हुआ"
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
                if (!modelReady) {
                    Button(
                        enabled = !downloading,
                        onClick = {
                            val data = Data.Builder()
                                .putString(ModelDownloadWorker.KEY_MODEL_ID, selectedModel.id)
                                .build()
                            val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
                                .setInputData(data)
                                .setConstraints(
                                    Constraints.Builder()
                                        .setRequiredNetworkType(NetworkType.CONNECTED)
                                        .build()
                                )
                                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                                .build()
                            workManager.enqueueUniqueWork(
                                selectedModel.uniqueWork,
                                ExistingWorkPolicy.KEEP,
                                request
                            )
                        }
                    ) { Text(if (downloading) "डाउनलोड जारी है" else "${selectedModel.title} डाउनलोड करें") }
                    if (downloading) {
                        LinearProgressIndicator(
                            progress = { downloadPercent / 100f },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("$downloadPercent% डाउनलोड")
                    }
                    if (currentWork?.state == WorkInfo.State.FAILED) {
                        Text(
                            "डाउनलोड असफल। इंटरनेट और स्टोरेज जाँचकर दोबारा प्रयास करें।",
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            enabled = !busy && activeModel != selectedModel,
                            onClick = {
                                scope.launch {
                                    busy = true
                                    error = null
                                    try {
                                        ai?.close()
                                        val engine = LocalAiEngine(modelFile, selectedModel)
                                        engine.initialize()
                                        ai = engine
                                        activeModel = selectedModel
                                    } catch (t: Throwable) {
                                        ai?.close()
                                        ai = null
                                        activeModel = null
                                        error = t.message ?: "AI इंजन शुरू नहीं हो सका।"
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        ) { Text(if (activeModel == selectedModel) "मॉडल सक्रिय है" else "मॉडल चालू करें") }
                        OutlinedButton(
                            enabled = !busy,
                            onClick = { showDeleteDialog = true }
                        ) { Text("मॉडल हटाएँ") }
                    }
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("अपना सवाल लिखें") },
                        minLines = 2
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { imagePicker.launch("image/*") }) {
                            Text(if (selectedImage == null) "फोटो चुनें" else "फोटो बदलें")
                        }
                        Button(
                            enabled = !busy && activeModel == selectedModel &&
                                (prompt.isNotBlank() || selectedImage != null),
                            onClick = {
                                scope.launch {
                                    busy = true
                                    error = null
                                    answer = ""
                                    var imageFile: java.io.File? = null
                                    try {
                                        val engine = checkNotNull(ai) { "पहले मॉडल चालू करें।" }
                                        imageFile = selectedImage?.let { ModelFiles.copyImageToCache(context, it) }
                                        val userText = prompt.ifBlank { "[फोटो का विश्लेषण]" }
                                        chatDao.insert(ChatMessageEntity(role = "user", content = userText))
                                        answer = engine.ask(prompt, imageFile)
                                        chatDao.insert(ChatMessageEntity(role = "assistant", content = answer))
                                        prompt = ""
                                        selectedImage = null
                                    } catch (t: Throwable) {
                                        error = t.message ?: "AI inference असफल हुआ।"
                                    } finally {
                                        imageFile?.delete()
                                        busy = false
                                    }
                                }
                            }
                        ) { Text(if (busy) "जवाब तैयार हो रहा है…" else "पूछें") }
                    }
                    if (selectedImage != null) {
                        Text("फोटो चुनी गई है। SmolVLM2 में एक बातचीत में एक फोटो के विश्लेषण का उपयोग करें।")
                    }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(chatMessages.value, key = { it.id }) { message ->
                            Surface(
                                color = if (message.role == "user") MaterialTheme.colorScheme.secondaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant,
                                shape = MaterialTheme.shapes.medium
                            ) {
                                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                    Text(if (message.role == "user") "आप" else "AI", style = MaterialTheme.typography.labelMedium)
                                    Text(message.content)
                                }
                            }
                        }
                    }
                }
                Text("चैट हिस्ट्री फोन में स्थानीय रूप से सेव होती है। AI inference फोन पर चलता है।")
            }
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("मॉडल हटाएँ?") },
            text = { Text("${selectedModel.title} और उसका अधूरा डाउनलोड हटाया जाएगा। दूसरा मॉडल और चैट हिस्ट्री सुरक्षित रहेंगे।") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteDialog = false
                    scope.launch {
                        workManager.cancelUniqueWork(selectedModel.uniqueWork)
                        if (activeModel == selectedModel) {
                            ai?.close()
                            ai = null
                            activeModel = null
                        }
                        ModelFiles.modelFile(context, selectedModel).delete()
                        ModelFiles.partialFile(context, selectedModel).delete()
                        refreshFiles++
                    }
                }) { Text("हटाएँ") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) { Text("रद्द करें") }
            }
        )
    }
}
