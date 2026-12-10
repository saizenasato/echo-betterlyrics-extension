package dev.brahmkshatriya.echo.extension.betterlyrics.res

import dev.brahmkshatriya.echo.extension.betterlyrics.api.LyricsProvider

/** User selectable provider order. */
enum class ProviderMode(val key: String, val label: String) {
    AUTO("auto", "Automatic (TTML, then QQ, then Kugou)"),
    TTML("ttml", "Better Lyrics TTML only"),
    QQ("qq", "QQ Music only"),
    KUGOU("kugou", "Kugou only");

    val providers: List<LyricsProvider>
        get() = when (this) {
            AUTO -> listOf(LyricsProvider.TTML, LyricsProvider.QQ, LyricsProvider.KUGOU)
            TTML -> listOf(LyricsProvider.TTML)
            QQ -> listOf(LyricsProvider.QQ)
            KUGOU -> listOf(LyricsProvider.KUGOU)
        }

    companion object {
        fun fromKey(key: String?): ProviderMode? = entries.firstOrNull { it.key == key }

        val entryTitles: List<String> = entries.map { it.label }
        val entryValues: List<String> = entries.map { it.key }
    }
}
