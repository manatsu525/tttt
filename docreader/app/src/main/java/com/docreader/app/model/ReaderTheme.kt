package com.docreader.app.model

enum class ReaderTheme(
    val label: String,
    val bgHex: String,
    val surfaceHex: String,
    val textHex: String,
    val mutedHex: String,
    val borderHex: String,
    val accentHex: String,
    val codeBgHex: String,
    val tableHeaderBgHex: String,
    val isDark: Boolean
) {
    LIGHT(
        label = "日间",
        bgHex = "#FFFFFF",
        surfaceHex = "#F7F8FA",
        textHex = "#1F2328",
        mutedHex = "#59636E",
        borderHex = "#D8DEE4",
        accentHex = "#1A73E8",
        codeBgHex = "#F3F4F6",
        tableHeaderBgHex = "#EEF2F7",
        isDark = false
    ),
    SEPIA(
        label = "护眼",
        bgHex = "#F6EFE1",
        surfaceHex = "#EDE3CE",
        textHex = "#3A2F23",
        mutedHex = "#6E5D4B",
        borderHex = "#D6C7AE",
        accentHex = "#9A5B13",
        codeBgHex = "#EAE0CA",
        tableHeaderBgHex = "#E5D8BD",
        isDark = false
    ),
    DARK(
        label = "夜间",
        bgHex = "#121417",
        surfaceHex = "#1C1F24",
        textHex = "#E6EDF3",
        mutedHex = "#9198A1",
        borderHex = "#30363D",
        accentHex = "#6CB6FF",
        codeBgHex = "#1F242C",
        tableHeaderBgHex = "#242A33",
        isDark = true
    );

    companion object {
        fun fromName(name: String?): ReaderTheme =
            entries.firstOrNull { it.name == name } ?: LIGHT
    }
}
