package com.routemind.ai

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Backend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.security.MessageDigest
import java.net.URL

private data class ChatLine(val text: String, val user: Boolean)

class MainActivity : ComponentActivity() {
    private var engine: Engine? = null
    private var conversation: com.google.ai.edge.litertlm.Conversation? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            RouteMindApp(
                history = ::readHistory,
                save = ::saveHistory,
                importModel = ::importModel,
                downloadModel = ::downloadModel,
                loadModel = ::loadModel,
                ask = ::ask,
                copyImage = ::copyImage,
                openModelTerms = {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm")))
                }
            )
        }
    }

    private fun readHistory(): List<ChatLine> = try {
        val a = JSONArray(getSharedPreferences("routemind", MODE_PRIVATE).getString("history", "[]"))
        (0 until a.length()).map { i -> a.getJSONObject(i).let { ChatLine(it.getString("text"), it.getBoolean("user")) } }
    } catch (_: Exception) { emptyList() }

    private fun saveHistory(lines: List<ChatLine>) {
        val a = JSONArray()
        lines.takeLast(120).forEach { a.put(JSONObject().put("text", it.text).put("user", it.user)) }
        getSharedPreferences("routemind", MODE_PRIVATE).edit().putString("history", a.toString()).apply()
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

    private suspend fun importModel(uri: Uri): String = withContext(Dispatchers.IO) {
        val temp = File(filesDir, "model.importing")
        try {
            contentResolver.openInputStream(uri)?.use { input -> temp.outputStream().buffered().use(input::copyTo) }
                ?: return@withContext "चुनी गई फाइल पढ़ी नहीं जा सकी।"
            if (temp.length() != 2_588_147_712L || sha256(temp) != "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c") {
                temp.delete()
                return@withContext "यह Gemma 4 E2B मॉडल की सही फाइल नहीं है या फाइल अधूरी/क्षतिग्रस्त है।"
            }
            val target = File(filesDir, "model.litertlm")
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) return@withContext "मॉडल फाइल सेव नहीं हो सकी।"
            "सही Gemma 4 E2B मॉडल इम्पोर्ट और सत्यापित हो गया। अब मॉडल लोड करें।"
        } catch (e: Exception) {
            temp.delete()
            "मॉडल इम्पोर्ट विफल: ${e.message}"
        }
    }

    private suspend fun downloadModel(progress: (String) -> Unit): String = withContext(Dispatchers.IO) {
        val expectedSize = 2_588_147_712L
        val expectedSha = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c"
        val target = File(filesDir, "model.litertlm")
        val part = File(filesDir, "model.litertlm.part")
        if (target.exists() && target.length() == expectedSize && sha256(target) == expectedSha) {
            return@withContext "Gemma 4 E2B मॉडल पहले से डाउनलोड और सत्यापित है। अब मॉडल लोड करें।"
        }
        if (target.exists()) target.delete()
        if (filesDir.usableSpace < expectedSize + 1_000_000_000L) {
            return@withContext "मॉडल डाउनलोड करने के लिए कम-से-कम 3.6 GB खाली स्टोरेज चाहिए।"
        }
        try {
            val url = URL("https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm")
            var offset = if (part.exists()) part.length() else 0L
            if (offset >= expectedSize) {
                if (offset != expectedSize || sha256(part) != expectedSha) {
                    part.delete()
                    offset = 0L
                }
            }
            val connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 30000
                readTimeout = 120000
                instanceFollowRedirects = true
                if (offset > 0L) setRequestProperty("Range", "bytes=$offset-")
            }
            connection.connect()
            if (connection.responseCode !in listOf(200, 206)) {
                val code = connection.responseCode
                connection.disconnect()
                return@withContext "डाउनलोड सर्वर ने HTTP $code लौटाया।"
            }
            val append = offset > 0L && connection.responseCode == 206
            if (!append && part.exists()) part.delete()
            val total = expectedSize
            connection.inputStream.use { input ->
                FileOutputStream(part, append).buffered().use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    var count: Int
                    var done = if (append) offset else 0L
                    while (input.read(buffer).also { count = it } != -1) {
                        output.write(buffer, 0, count)
                        done += count
                        withContext(Dispatchers.Main) {
                            progress("Gemma 4 डाउनलोड: ${(done * 100 / total).coerceIn(0, 100)}%")
                        }
                    }
                }
            }
            connection.disconnect()
            if (part.length() != expectedSize) {
                return@withContext "डाउनलोड अधूरा है। ${part.length()} / $expectedSize बाइट मिले; दोबारा प्रयास करें।"
            }
            progress("मॉडल की SHA-256 जाँच हो रही है…")
            val actualSha = sha256(part)
            if (actualSha != expectedSha) {
                part.delete()
                return@withContext "मॉडल की सुरक्षा जाँच विफल हुई। खराब फाइल हटाई गई; दोबारा डाउनलोड करें।"
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) return@withContext "सत्यापित मॉडल को सेव नहीं किया जा सका।"
            "Gemma 4 E2B मॉडल डाउनलोड और SHA-256 से सत्यापित हो गया। अब मॉडल लोड करें।"
        } catch (e: Exception) {
            "डाउनलोड रुका: ${e.message}. उपलब्ध अधूरा डाउनलोड अगली बार जारी रहेगा।"
        }
    }

