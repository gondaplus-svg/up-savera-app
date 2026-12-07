package com.osia.offline

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import android.os.StatFs
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.Data
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class ModelDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        const val UNIQUE_WORK = "gemma4_e2b_model_download"
        const val KEY_PROGRESS = "progress"
        private const val MODEL_URL = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm"
        private const val EXPECTED_SHA256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c"
    }

    override suspend fun doWork(): Result {
        setForeground(createForegroundInfo())
        val target = ModelFiles.modelFile(applicationContext)
        val dir = target.parentFile ?: return Result.failure()
        if (!dir.exists() && !dir.mkdirs()) return Result.failure()
        val temp = File(dir, target.name + ".part")
        return try {
            if (target.exists() && target.length() == ModelFiles.EXPECTED_BYTES && sha256(target) == EXPECTED_SHA256) return Result.success()
            target.delete()
            val freeBytes = StatFs(dir.absolutePath).availableBytes
            if (freeBytes < ModelFiles.EXPECTED_BYTES + 256L * 1024 * 1024) return Result.failure()
            val offset = if (temp.exists()) temp.length() else 0L
            if (offset > ModelFiles.EXPECTED_BYTES) temp.delete()
            val safeOffset = if (offset > ModelFiles.EXPECTED_BYTES) 0L else offset
            val builder = Request.Builder().url(MODEL_URL)
            if (safeOffset > 0) builder.header("Range", "bytes=$safeOffset-")
            val client = OkHttpClient.Builder().callTimeout(4, TimeUnit.HOURS).build()
            client.newCall(builder.build()).execute().use { response ->
                if (safeOffset > 0 && response.code == 200) {
                    temp.delete()
                } else if (safeOffset > 0 && response.code != 206) {
                    return Result.retry()
                } else if (safeOffset == 0L && !response.isSuccessful) {
                    return Result.retry()
                }
                val body = response.body ?: return Result.failure()
                val append = safeOffset > 0 && response.code == 206
                var copied = if (append) safeOffset else 0L
                body.byteStream().use { input ->
                    val output = if (append) java.io.BufferedOutputStream(java.io.FileOutputStream(temp, true)) else temp.outputStream().buffered()
                    output.use {
                        val buffer = ByteArray(1024 * 1024)
                        while (true) {
                            if (isStopped) return Result.retry()
                            val count = input.read(buffer)
                            if (count < 0) break
                            it.write(buffer, 0, count)
                            copied += count
                            val pct = ((copied * 100) / ModelFiles.EXPECTED_BYTES).toInt().coerceIn(0, 99)
                            setProgress(Data.Builder().putInt(KEY_PROGRESS, pct).build())
                        }
                    }
                }
                if (copied != ModelFiles.EXPECTED_BYTES) return Result.retry()
            }
            if (sha256(temp) != EXPECTED_SHA256) {
                temp.delete()
                return Result.failure()
            }
            if (!temp.renameTo(target)) return Result.failure()
            setProgress(Data.Builder().putInt(KEY_PROGRESS, 100).build())
            Result.success()
        } catch (_: Exception) {
            if (runAttemptCount < 5) Result.retry() else Result.failure()
        }
    }

    private fun createForegroundInfo(): ForegroundInfo {
        val channelId = "model_download"
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(channelId, "AI model download", NotificationManager.IMPORTANCE_LOW))
        }
        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("OSIA AI मॉडल डाउनलोड")
            .setContentText("Gemma 4 E2B IT मॉडल डाउनलोड हो रहा है")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(1201, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(1201, notification)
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
