package com.osia.offlineai

import android.os.Handler
import android.os.Looper
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.appinventor.components.annotations.SimpleEvent
import com.google.appinventor.components.annotations.SimpleFunction
import com.google.appinventor.components.runtime.AndroidNonvisibleComponent
import com.google.appinventor.components.runtime.ComponentContainer
import com.google.appinventor.components.runtime.EventDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** Kodular bridge for local LiteRT-LM inference. No cloud inference is used. */
class OSIAOfflineAI(container: ComponentContainer) :
    AndroidNonvisibleComponent(container.`$form`()) {

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var engine: Engine? = null
    private val busy = AtomicBoolean(false)
    private var modelPath: String = ""

    @SimpleFunction(description = "Set the absolute path of the verified .litertlm model in app-private storage.")
    fun SetModelPath(path: String) {
        modelPath = path.trim()
        StatusChanged(if (File(modelPath).isFile) "MODEL_FILE_FOUND" else "MODEL_FILE_MISSING")
    }

    @SimpleFunction(description = "Initialize the local LiteRT-LM engine. Call after SetModelPath.")
    fun Initialize() {
        if (modelPath.isBlank() || !File(modelPath).isFile) {
            ErrorOccurred("MODEL_NOT_FOUND", "Set a valid local model path first.")
            return
        }
        if (!busy.compareAndSet(false, true)) return
        scope.launch {
            try {
                closeEngineInternal()
                val candidate = Engine(EngineConfig(
                    modelPath = modelPath,
                    backend = Backend.GPU(),
                    visionBackend = Backend.GPU()
                ))
                try {
                    candidate.initialize()
                    engine = candidate
                    post { StatusChanged("READY_GPU") }
                } catch (_: Throwable) {
                    candidate.close()
                    val cpuCandidate = Engine(EngineConfig(
                        modelPath = modelPath,
                        backend = Backend.CPU(),
                        visionBackend = Backend.CPU()
                    ))
                    cpuCandidate.initialize()
                    engine = cpuCandidate
                    post { StatusChanged("READY_CPU") }
                }
            } catch (t: Throwable) {
                post { ErrorOccurred("ENGINE_INIT_FAILED", t.message ?: t.javaClass.simpleName) }
            } finally {
                busy.set(false)
            }
        }
    }

    @SimpleFunction(description = "Generate a response from the local model. Result is returned through GotResponse.")
    fun GenerateText(prompt: String) {
        val active = engine
        if (active == null) { ErrorOccurred("ENGINE_NOT_READY", "Initialize the model first."); return }
        if (prompt.isBlank()) { ErrorOccurred("EMPTY_PROMPT", "Prompt cannot be empty."); return }
        if (!busy.compareAndSet(false, true)) { ErrorOccurred("BUSY", "The model is processing another request."); return }
        scope.launch {
            try {
                active.createConversation().use { conversation ->
                    val output = StringBuilder()
                    conversation.sendMessageAsync(prompt).catch { throw it }.collect { message ->
                        val chunk = message.toString()
                        output.append(chunk)
                        post { TokenGenerated(chunk) }
                    }
                    post { GotResponse(output.toString()) }
                }
            } catch (t: Throwable) {
                if (t !is CancellationException) post { ErrorOccurred("INFERENCE_FAILED", t.message ?: t.javaClass.simpleName) }
            } finally { busy.set(false) }
        }
    }

    @SimpleFunction(description = "Analyze a local image file with a prompt using the multimodal model.")
    fun AnalyzeImage(imagePath: String, prompt: String) {
        val active = engine
        val image = File(imagePath)
        if (active == null) { ErrorOccurred("ENGINE_NOT_READY", "Initialize the model first."); return }
        if (!image.isFile || !image.canRead()) { ErrorOccurred("IMAGE_NOT_READABLE", "Image file cannot be read."); return }
        if (!busy.compareAndSet(false, true)) { ErrorOccurred("BUSY", "The model is processing another request."); return }
        scope.launch {
            try {
                active.createConversation().use { conversation ->
                    val response = conversation.sendMessage(Contents.of(
                        Content.ImageFile(image.absolutePath),
                        Content.Text(prompt.ifBlank { "Describe this image." })
                    ))
                    post { GotResponse(response.toString()) }
                }
            } catch (t: Throwable) {
                post { ErrorOccurred("VISION_FAILED", t.message ?: t.javaClass.simpleName) }
            } finally { busy.set(false) }
        }
    }

    @SimpleFunction(description = "Close the local inference engine and release native resources.")
    fun CloseEngine() {
        scope.launch { closeEngineInternal(); post { StatusChanged("CLOSED") } }
    }

    @SimpleFunction(description = "Calculate SHA-256 for a local file.")
    fun Sha256(filePath: String): String {
        val file = File(filePath)
        if (!file.isFile) return ""
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Throwable) { "" }
    }

    @SimpleEvent(description = "Fires when model or engine state changes.")
    fun StatusChanged(status: String) { EventDispatcher.dispatchEvent(this, "StatusChanged", status) }

    @SimpleEvent(description = "Fires with a streamed text chunk.")
    fun TokenGenerated(token: String) { EventDispatcher.dispatchEvent(this, "TokenGenerated", token) }

    @SimpleEvent(description = "Fires when a complete response is available.")
    fun GotResponse(response: String) { EventDispatcher.dispatchEvent(this, "GotResponse", response) }

    @SimpleEvent(description = "Fires when an operation fails.")
    fun ErrorOccurred(code: String, message: String) { EventDispatcher.dispatchEvent(this, "ErrorOccurred", code, message) }

    private fun post(action: () -> Unit) { main.post(action) }

    private fun closeEngineInternal() {
        try { engine?.close() } catch (_: Throwable) { } finally { engine = null }
    }

    fun onDelete() {
        scope.cancel()
        closeEngineInternal()
        super.onDelete()
    }
}
