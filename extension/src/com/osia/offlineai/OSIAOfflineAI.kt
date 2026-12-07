package com.osia.offlineai

import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.google.appinventor.components.annotations.Extension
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
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** Kodular bridge for local LiteRT-LM inference. No cloud inference is used. */
@Extension(description = "On-device Gemma 4 E2B IT chat and image analysis. No cloud inference.")
class OSIAOfflineAI(container: ComponentContainer) :
    AndroidNonvisibleComponent(container.`$form`()) {

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var engine: Engine? = null
    private val busy = AtomicBoolean(false)
    private var modelPath: String = ""


    @SimpleFunction(description = "Download a model with HTTP Range resume and verify exact size and SHA-256. Progress is reported by DownloadProgress.")
    fun DownloadModel(url: String, targetPath: String, expectedBytes: Long, expectedSha256: String) {
        if (!url.startsWith("https://") || expectedBytes <= 0L || expectedSha256.length != 64) {
            ErrorOccurred("INVALID_DOWNLOAD_ARGUMENTS", "HTTPS URL, positive byte count, and SHA-256 are required.")
            return
        }
        if (!busy.compareAndSet(false, true)) {
            ErrorOccurred("BUSY", "Another model operation is running.")
            return
        }
        scope.launch {
            val target = File(targetPath)
            val part = File(target.parentFile ?: File(form.filesDir, "models"), target.name + ".part")
            var connection: HttpURLConnection? = null
            try {
                part.parentFile?.mkdirs()
                var offset = if (part.exists()) part.length() else 0L
                if (offset > expectedBytes) { part.delete(); offset = 0L }
                connection = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 30000
                    readTimeout = 60000
                    instanceFollowRedirects = true
                    setRequestProperty("Accept-Encoding", "identity")
                    if (offset > 0L) setRequestProperty("Range", "bytes=$offset-")
                    connect()
                }
                val code = connection.responseCode
                if (code !in 200..299) throw IllegalStateException("HTTP $code")
                if (offset > 0L && code != HttpURLConnection.HTTP_PARTIAL) {
                    part.delete()
                    offset = 0L
                }
                val total = expectedBytes
                connection.inputStream.use { input ->
                    FileOutputStream(part, offset > 0L).use { output ->
                        val buffer = ByteArray(1024 * 1024)
                        var downloaded = offset
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            downloaded += count
                            val percent = ((downloaded * 100L) / total).coerceIn(0L, 100L).toInt()
                            post { DownloadProgress(downloaded, total, percent) }
                            if (downloaded > expectedBytes) throw IllegalStateException("Downloaded file exceeds expected size.")
                        }
                        output.fd.sync()
                    }
                }
                if (part.length() != expectedBytes) throw IllegalStateException("Size mismatch: ${part.length()} / $expectedBytes")
                val actualHash = sha256File(part)
                if (!actualHash.equals(expectedSha256, ignoreCase = true)) throw IllegalStateException("SHA-256 mismatch: $actualHash")
                target.parentFile?.mkdirs()
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) throw IllegalStateException("Could not finalize downloaded model file.")
                modelPath = target.absolutePath
                post { DownloadFinished(target.absolutePath) }
                post { StatusChanged("MODEL_VERIFIED") }
            } catch (t: Throwable) {
                post { ErrorOccurred("DOWNLOAD_FAILED", t.message ?: t.javaClass.simpleName) }
            } finally {
                connection?.disconnect()
                busy.set(false)
            }
        }
    }

    @SimpleFunction(description = "Return the app-private destination path for the Gemma model.")
    fun DefaultModelPath(): String {
        val directory = File(form.filesDir, "models")
        if (!directory.exists()) directory.mkdirs()
        return File(directory, "gemma-4-E2B-it.litertlm").absolutePath
    }

    @SimpleFunction(description = "Return true only when the expected model file exists with the exact byte length and SHA-256.")
    fun IsModelVerified(): Boolean {
        val file = File(DefaultModelPath())
        if (!file.isFile || file.length() != 2588147712L) return false
        return try {
            sha256File(file).equals("181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c", ignoreCase = true)
        } catch (_: Throwable) { false }
    }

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
        if (active == null) { ErrorOccurred("ENGINE_NOT_READY", "Initialize the model first."); return }
        val image = try {
            when {
                imagePath.startsWith("content://") -> {
                    val copied = File(form.cacheDir, "osia_image_" + System.currentTimeMillis() + ".jpg")
                    val input = form.contentResolver.openInputStream(Uri.parse(imagePath))
                        ?: throw IllegalStateException("Cannot open selected image URI.")
                    input.use { source -> copied.outputStream().use { target -> source.copyTo(target) } }
                    copied
                }
                imagePath.startsWith("file://") -> File(Uri.parse(imagePath).path ?: "")
                else -> File(imagePath)
            }
        } catch (t: Throwable) {
            ErrorOccurred("IMAGE_NOT_READABLE", t.message ?: "Image file cannot be read.")
            return
        }
        if (!image.isFile || !image.canRead()) { ErrorOccurred("IMAGE_NOT_READABLE", "Image file cannot be read."); return }
        if (!busy.compareAndSet(false, true)) { ErrorOccurred("BUSY", "The model is processing another request."); return }
        scope.launch {
            try {
                active.createConversation().use { conversation ->
                    val response = conversation.sendMessage(Contents.of(
                        Content.Text(prompt.ifBlank { "Describe this image." }),
                        Content.ImageFile(image.absolutePath)
                    ))
                    post { GotResponse(response.toString()) }
                if (imagePath.startsWith("content://")) image.delete()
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

    @SimpleEvent(description = "Fires with verified model download progress in bytes and percent.")
    fun DownloadProgress(downloadedBytes: Long, totalBytes: Long, percent: Int) { EventDispatcher.dispatchEvent(this, "DownloadProgress", downloadedBytes, totalBytes, percent) }

    @SimpleEvent(description = "Fires when the downloaded model passes size and SHA-256 validation.")
    fun DownloadFinished(path: String) { EventDispatcher.dispatchEvent(this, "DownloadFinished", path) }

    @SimpleEvent(description = "Fires when model or engine state changes.")
    fun StatusChanged(status: String) { EventDispatcher.dispatchEvent(this, "StatusChanged", status) }

    @SimpleEvent(description = "Fires with a streamed text chunk.")
    fun TokenGenerated(token: String) { EventDispatcher.dispatchEvent(this, "TokenGenerated", token) }

    @SimpleEvent(description = "Fires when a complete response is available.")
    fun GotResponse(response: String) { EventDispatcher.dispatchEvent(this, "GotResponse", response) }

    @SimpleEvent(description = "Fires when an operation fails.")
    fun ErrorOccurred(code: String, message: String) { EventDispatcher.dispatchEvent(this, "ErrorOccurred", code, message) }

    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun post(action: () -> Unit) { main.post(action) }

    private fun closeEngineInternal() {
        try { engine?.close() } catch (_: Throwable) { } finally { engine = null }
    }

    fun onDelete() {
        scope.cancel()
        closeEngineInternal()
    }
}
