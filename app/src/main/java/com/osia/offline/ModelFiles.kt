package com.osia.offline

import android.content.Context
import android.net.Uri
import java.io.File

object ModelFiles {
    const val MODEL_NAME = "gemma-4-E2B-it.litertlm"
    const val EXPECTED_BYTES = 2_588_147_712L
    fun modelFile(context: Context) = File(File(context.filesDir, "models"), MODEL_NAME)
    fun copyImageToCache(context: Context, uri: Uri): File {
        val target = File(context.cacheDir, "vision-input-\u0024{System.nanoTime()}.img")
        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "चुनी गई फोटो पढ़ी नहीं जा सकी।" }
            target.outputStream().use { output -> input.copyTo(output) }
        }
        return target
    }
}
