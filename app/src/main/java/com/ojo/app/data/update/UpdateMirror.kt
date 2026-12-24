package com.ojo.app.data.update

enum class UpdateMirrorOption(
    val id: String,
    val label: String,
    val defaultPrefix: String,
) {
    CLOUDFLARE_PROXY("cf_proxy", "专属加速通道", "https://gh.52613484.xyz/"),
    CUSTOM("custom", "自定义源", ""),
    ;

    companion object {
        fun fromId(id: String?): UpdateMirrorOption =
            entries.firstOrNull { it.id == id } ?: CLOUDFLARE_PROXY
    }
}

data class UpdateConfig(
    val autoCheckUpdate: Boolean = true,
    val useMirror: Boolean = true,
    val selectedMirror: UpdateMirrorOption = UpdateMirrorOption.CLOUDFLARE_PROXY,
    val customMirrorPrefix: String = "",
) {
    fun effectiveMirrorPrefix(): String {
        val raw = when (selectedMirror) {
            UpdateMirrorOption.CUSTOM -> customMirrorPrefix.trim()
            else -> selectedMirror.defaultPrefix
        }
        if (raw.isBlank()) return ""
        val withScheme = if (raw.startsWith("http://") || raw.startsWith("https://")) {
            raw
        } else {
            "https://$raw"
        }
        return if (withScheme.endsWith("/")) withScheme else "$withScheme/"
    }

    fun activeMirrorDisplayName(): String {
        if (!useMirror) return "直连 GitHub"
        return when (selectedMirror) {
            UpdateMirrorOption.CUSTOM -> {
                val prefix = effectiveMirrorPrefix()
                if (prefix.isBlank()) "自定义源（未配置，回退直连）" else "自定义源 ($prefix)"
            }

            else -> selectedMirror.label
        }
    }
}
