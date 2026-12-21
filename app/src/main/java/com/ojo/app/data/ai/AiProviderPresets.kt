package com.ojo.app.data.ai

/**
 * Built-in OpenAI-compatible provider templates for quick setup in the Add/Edit Node dialog.
 * Users can freely modify all pre-filled fields after tapping a preset chip.
 */
data class AiProviderPreset(
    val id: String,
    val displayName: String,
    val baseUrl: String,
    val defaultModel: String,
    val supportsVisionHint: Boolean,
    val hintTag: String,
)

object AiProviderPresets {
    val all: List<AiProviderPreset> = listOf(
        AiProviderPreset(
            id = "deepseek",
            displayName = "DeepSeek",
            baseUrl = "https://api.deepseek.com/v1",
            defaultModel = "deepseek-chat",
            supportsVisionHint = false,
            hintTag = "国内直连",
        ),
        AiProviderPreset(
            id = "zhipu",
            displayName = "智谱 GLM",
            baseUrl = "https://open.bigmodel.cn/api/paas/v4",
            defaultModel = "glm-4v-flash",
            supportsVisionHint = true,
            hintTag = "国内直连",
        ),
        AiProviderPreset(
            id = "dashscope",
            displayName = "阿里通义",
            baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            defaultModel = "qwen-vl-plus",
            supportsVisionHint = true,
            hintTag = "国内直连",
        ),
        AiProviderPreset(
            id = "siliconflow",
            displayName = "硅基流动",
            baseUrl = "https://api.siliconflow.cn/v1",
            defaultModel = "Qwen/Qwen2.5-VL-7B-Instruct",
            supportsVisionHint = true,
            hintTag = "国内直连",
        ),
        AiProviderPreset(
            id = "gemini",
            displayName = "Google Gemini",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
            defaultModel = "gemini-2.5-flash",
            supportsVisionHint = true,
            hintTag = "需代理",
        ),
        AiProviderPreset(
            id = "kimi",
            displayName = "Kimi",
            baseUrl = "https://api.moonshot.cn/v1",
            defaultModel = "moonshot-v1-8k",
            supportsVisionHint = false,
            hintTag = "国内直连",
        ),
        AiProviderPreset(
            id = "custom",
            displayName = "自定义",
            baseUrl = "",
            defaultModel = "",
            supportsVisionHint = false,
            hintTag = "OpenAI 兼容",
        ),
    )
}
