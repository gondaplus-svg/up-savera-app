package com.osia.offline

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import java.io.File

class LocalAiEngine(
    private val model: File,
    private val spec: AiModel
) : AutoCloseable {
    private var engine: Engine? = null
    private var conversation: com.google.ai.edge.litertlm.Conversation? = null

    suspend fun initialize() = withContext(Dispatchers.IO) {
        check(model.isFile && model.length() == spec.expectedBytes) {
            "स्थानीय ${spec.title} मॉडल मौजूद नहीं है या अधूरा है।"
        }
        // CPU is the conservative common backend for both bundles. GPU can be enabled
        // after device-specific validation of LiteRT-LM 0.19.0 and this model.
        val localEngine = Engine(
            EngineConfig(
                modelPath = model.absolutePath,
                backend = Backend.CPU(),
                visionBackend = Backend.CPU()
            )
        )
        localEngine.initialize()
        engine = localEngine
        conversation = localEngine.createConversation()
    }

    suspend fun ask(prompt: String, image: File?): String = withContext(Dispatchers.IO) {
        require(prompt.isNotBlank() || image != null) { "सवाल लिखें या फोटो चुनें।" }
        val chat = checkNotNull(conversation) { "AI इंजन शुरू नहीं हुआ है।" }
        val contents = if (image == null) null else Contents.of(
            Content.ImageFile(image.absolutePath),
            Content.Text(prompt.ifBlank { "इस फोटो का विस्तार से विश्लेषण करें।" })
        )
        val result = StringBuilder()
        try {
            if (contents == null) {
                chat.sendMessageAsync(prompt).collect { result.append(it.toString()) }
            } else {
                chat.sendMessageAsync(contents).collect { result.append(it.toString()) }
            }
        } finally {
            // SmolVLM2's published guidance is one image per conversation. Start a
            // fresh conversation after each image request so later photos are isolated.
            if (spec == AiModel.SMOLVLM2 && image != null) {
                conversation?.close()
                conversation = checkNotNull(engine).createConversation()
            }
        }
        result.toString().ifBlank { "मॉडल ने कोई टेक्स्ट जवाब नहीं दिया।" }
    }

    override fun close() {
        conversation?.close()
        conversation = null
        engine?.close()
        engine = null
    }
}
