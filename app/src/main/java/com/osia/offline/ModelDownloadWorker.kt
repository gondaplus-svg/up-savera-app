package com.osia.offline

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class ModelDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        const val KEY_PROGRESS = "progress"
        const val KEY_MODEL_ID = "model_id"
    }

    override suspend fun doWork(): Result {
        val model = AiModel.fromId(inputData.getString(KEY_MODEL_ID)) ?: return Result.failure()
        setForeground(createForegroundInfo(model))
        val target = ModelFiles.modelFile(applicationContext, model)
        val dir = target.parentFile ?: return Result.failure()
        if (!dir.exists() && !dir.mkdirs()) return Result.failure()
        val temp = ModelFiles.partialFile(applicationContext, model)

        return try {
            if (target.exists() && target.length() == model.expectedBytes && sha256(target) == model.sha256) {
                return Result.success()
            }
            if (target.exists()) target.delete()

            val freeBytes = StatFs(dir.absolutePath).availableBytes
            if (freeBytes < model.expectedBytes + 256L * 1024 * 1024) return Result.failure()

            var offset = if (temp.exists()) temp.length() else 0L
            if (offset > model.expectedBytes) {
                temp.delete()
                offset = 0L
            }

            val requestBuilder = Request.Builder().url(model.downloadUrl)
            if (offset > 0L) requestBuilder.header("Range", "bytes=$offset-")
            val client = OkHttpClient.Builder().callTimeout(4, TimeUnit.HOURS).build()

            client.newCall(requestBuilder.build()).execute().use { response ->
                val append = offset > 0L && response.code == 206
                if (offset > 0L && response.code == 200) {
                    temp.delete()
                    offset = 0L
                } else if (offset > 0L && response.code != 206) {
                    return Result.retry()
                } else if (offset == 0L && !response.isSuccessful) {
                    return Result.retry()
                }

                val body = response.body ?: return Result.failure()
                var copied = if (append) offset else 0L
                val output = if (append) FileOutputStream(temp, true).buffered() else temp.outputStream().buffered()
                body.byteStream().use { input ->
                    output.use { out ->
                        val buffer = ByteArray(1024 * 1024)
                        while (true) {
                            if (isStopped) return Result.retry()
                            val count = input.read(buffer)
                            if (count < 0) break
                            out.write(buffer, 0, count)
                            copied += count
                            val percent = ((copied * 100) / model.expectedBytes).toInt().coerceIn(0, 99)
                            setProgress(Data.Builder().putInt(KEY_PROGRESS, percent).build())
                        }
                    }
                }
                if (copied != model.expectedBytes) return Result.retry()
            }

            if (sha256(temp) != model.sha256) {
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

    private fun createForegroundInfo(model: AiModel): ForegroundInfo {
        val channelId = "model_download"
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(channelId, "AI model download", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("${model.title} डाउनलोड")
            .setContentText("AI मॉडल डाउनलोड हो रहा है")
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
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
