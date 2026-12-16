package com.routemind.ai

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.Data
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class ModelDownloadWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val expectedSize = inputData.getLong(KEY_SIZE, EXPECTED_SIZE)
        val expectedSha = inputData.getString(KEY_SHA) ?: EXPECTED_SHA
        val dir = File(applicationContext.filesDir, "models").apply { mkdirs() }
        val target = File(dir, "InternVL3_5-1B-model.litertlm")
        val part = File(dir, "InternVL3_5-1B-model.litertlm.part")
        fun hash(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(1024 * 1024)
                while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
        try {
            if (target.exists() && target.length() == expectedSize && hash(target) == expectedSha) return Result.success()
            var offset = if (part.exists()) part.length() else 0L
            if (offset > expectedSize) { part.delete(); offset = 0L }
            if (offset == expectedSize) {
                if (hash(part) == expectedSha) {
                    if (target.exists()) target.delete()
                    if (part.renameTo(target)) return Result.success()
                }
                part.delete(); offset = 0L
            }
            val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 30000; readTimeout = 120000; instanceFollowRedirects = true
                setRequestProperty("Accept-Encoding", "identity")
                if (offset > 0L) setRequestProperty("Range", "bytes=$offset-")
            }
            connection.connect()
            val code = connection.responseCode
            if (code == 416 && offset > 0L) { connection.disconnect(); part.delete(); return Result.retry() }
            if (code != 200 && code != 206) {
                connection.disconnect()
                return if (code >= 500 || code == 429) Result.retry() else Result.failure(Data.Builder().putString("error", "HTTP $code").build())
            }
            var append = offset > 0L && code == 206
            if (offset > 0L && code == 200) {
                // Server ignored Range: restart this response from byte zero, never append a full file.
                part.delete()
                offset = 0L
                append = false
            }
            if (append) {
                val range = connection.getHeaderField("Content-Range")
                val match = Regex("^bytes (\\d+)-(\\d+)/(\\d+)$").find(range.orEmpty())
                val start = match?.groupValues?.get(1)?.toLongOrNull()
                val total = match?.groupValues?.get(3)?.toLongOrNull()
                if (start != offset || total != expectedSize) {
                    connection.disconnect()
                    return Result.retry()
                }
            }
            connection.inputStream.use { input ->
                FileOutputStream(part, append).buffered().use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    var received = if (append) offset else 0L
                    while (true) {
                        if (isStopped) return Result.retry()
                        val n = input.read(buffer); if (n < 0) break
                        output.write(buffer, 0, n); received += n
                        val pct = ((received * 100L) / expectedSize).toInt().coerceIn(0, 100)
                        setProgress(Data.Builder().putInt("progress", pct).putLong("received", received)
                            .putLong("total", expectedSize).putString("message", "Gemma 4 डाउनलोड: $pct%").build())
                    }
                    output.flush()
                }
            }
            connection.disconnect()
            val actualLength = part.length()
            if (actualLength < expectedSize) {
                val pct = ((actualLength * 100L) / expectedSize).toInt().coerceIn(0, 99)
                setProgress(Data.Builder().putInt("progress", pct)
                    .putLong("received", actualLength).putLong("total", expectedSize)
                    .putString("message", "डाउनलोड जारी रहेगा: $pct% (अधूरी फाइल सुरक्षित है)")
                    .build())
                return Result.retry()
            }
            if (actualLength > expectedSize) {
                part.delete()
                return Result.failure(Data.Builder().putString("error", "डाउनलोड में अपेक्षित आकार से अधिक डेटा मिला").build())
            }
            setProgress(Data.Builder().putInt("progress", 100).putString("message", "मॉडल की सुरक्षा जाँच हो रही है…").build())
            if (hash(part) != expectedSha) { part.delete(); return Result.failure(Data.Builder().putString("error", "SHA-256 सत्यापन विफल").build()) }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) return Result.retry()
            return Result.success()
        } catch (_: Exception) {
            return Result.retry()
        }
    }
    companion object {
        const val UNIQUE_WORK = "routemind-internvl35-1b-download"
        const val KEY_SIZE = "model_size"
        const val KEY_SHA = "model_sha"
        const val MODEL_URL = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/InternVL3_5-1B-model.litertlm"
        const val EXPECTED_SIZE = 819_838_976L
        const val EXPECTED_SHA = "f861075ddc32895ae9e3f395889e0eba25ab99afd3a9596041ca3d1737cbd689"
    }
}
