package com.osia.offline

import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.Data
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class ModelDownloadWorker(context: android.content.Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        const val UNIQUE_WORK = "gemma4_e2b_model_download"
        const val KEY_PROGRESS = "progress"
        private const val MODEL_URL = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm"
        private const val EXPECTED_SHA256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c"
    }

    override suspend fun doWork(): Result {
        val target = ModelFiles.modelFile(applicationContext)
        val dir = target.parentFile ?: return Result.failure()
        if (!dir.exists() && !dir.mkdirs()) return Result.failure()
        val temp = File(dir, target.name + ".part")
        return try {
            if (target.exists() && target.length() == ModelFiles.EXPECTED_BYTES && sha256(target) == EXPECTED_SHA256) return Result.success()
            target.delete()
            temp.delete()
            val client = OkHttpClient.Builder().callTimeout(3, TimeUnit.HOURS).build()
            val request = Request.Builder().url(MODEL_URL).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return Result.retry()
                val body = response.body ?: return Result.failure()
                val declared = body.contentLength()
                var copied = 0L
                body.byteStream().use { input ->
                    temp.outputStream().buffered().use { output ->
                        val buffer = ByteArray(1024 * 1024)
                        while (true) {
                            if (isStopped) return Result.failure()
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            copied += count
                            val pct = ((copied * 100) / ModelFiles.EXPECTED_BYTES).toInt().coerceIn(0, 99)
                            setProgress(Data.Builder().putInt(KEY_PROGRESS, pct).build())
                        }
                    }
                }
                if (copied != ModelFiles.EXPECTED_BYTES || (declared > 0 && copied != declared)) return Result.failure()
            }
            if (sha256(temp) != EXPECTED_SHA256) return Result.failure()
            if (!temp.renameTo(target)) return Result.failure()
            setProgress(Data.Builder().putInt(KEY_PROGRESS, 100).build())
            Result.success()
        } catch (_: Exception) {
            temp.delete()
            if (runAttemptCount < 4) Result.retry() else Result.failure()
        }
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
}
