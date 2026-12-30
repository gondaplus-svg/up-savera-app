package com.osia.offline

enum class AiModel(
    val id: String,
    val title: String,
    val fileName: String,
    val expectedBytes: Long,
    val sha256: String,
    val downloadUrl: String,
    val uniqueWork: String
) {
    GEMMA4(
        id = "gemma4",
        title = "Gemma 4 E2B IT",
        fileName = "gemma-4-E2B-it.litertlm",
        expectedBytes = 2_588_147_712L,
        sha256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c",
        downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
        uniqueWork = "gemma4_e2b_model_download"
    ),
    SMOLVLM2(
        id = "smolvlm2",
        title = "SmolVLM2-500M",
        fileName = "SmolVLM2-500M.litertlm",
        expectedBytes = 363_085_824L,
        sha256 = "7b432bbc0a5c54ba15ecb2f039a7711c1cfb1fe38badec01397a076b5043f74e",
        downloadUrl = "https://huggingface.co/litert-community/SmolVLM2-500M/resolve/main/SmolVLM2-500M.litertlm",
        uniqueWork = "smolvlm2_500m_model_download"
    );

    companion object {
        fun fromId(id: String?): AiModel? = entries.firstOrNull { it.id == id }
    }
}
