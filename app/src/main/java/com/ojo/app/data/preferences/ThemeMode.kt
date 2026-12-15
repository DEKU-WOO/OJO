package com.ojo.app.data.preferences

enum class ThemeMode(val storageValue: String, val label: String, val subtitle: String) {
    SYSTEM(
        storageValue = "system",
        label = "跟随系统",
        subtitle = "自动匹配系统深浅色外观",
    ),
    LIGHT(
        storageValue = "light",
        label = "浅色紫韵",
        subtitle = "N3 淡紫层次画布，白天轻盈通透",
    ),
    DARK(
        storageValue = "dark",
        label = "深色暗紫",
        subtitle = "暗紫底色配梦幻紫，夜间柔和护眼",
    );

    companion object {
        fun fromStorageValue(value: String?): ThemeMode =
            entries.firstOrNull { it.storageValue == value } ?: SYSTEM
    }
}
