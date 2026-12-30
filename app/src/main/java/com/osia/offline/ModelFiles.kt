package com.osia.offline

import android.content.Context
import android.net.Uri
import java.io.File

object ModelFiles {
    // Keep Gemma at its original Build-198 path so an existing installation can reuse it.
    fun modelFile(context: Context, model: AiModel): File {
        val modelsDir = File(context.filesDir, "models")
        return if (model == AiModel.GEMMA4) {
            File(modelsDir, model.fileName)
        } else {
            File(File(modelsDir, model.id), model.fileName)
        }
    }

    fun partialFile(context: Context, model: AiModel): File {
        val target = modelFile(context, model)
        return File(target.parentFile, target.name + ".part")
    }

    fun isPresent(context: Context, model: AiModel): Boolean {
        val file = modelFile(context, model)
        return file.isFile && file.length() == model.expectedBytes
    }

    fun copyImageToCache(context: Context, uri: Uri): File {
        val target = File(context.cacheDir, "vision-input-${System.nanoTime()}.img")
        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "चुनी गई फोटो पढ़ी नहीं जा सकी।" }
            target.outputStream().use { output -> input.copyTo(output) }
        }
        return target
    }
}
