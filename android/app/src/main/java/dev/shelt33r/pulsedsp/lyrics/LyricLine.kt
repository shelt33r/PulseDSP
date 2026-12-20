package dev.shelt33r.pulsedsp.lyrics

import java.util.Locale
import java.util.UUID

data class LyricWord(
    val timeMs: Long,
    val text: String
)

data class LyricLine(
    val id: String = UUID.randomUUID().toString(),
    val timeMs: Long? = null,
    val text: String,
    val words: List<LyricWord>? = null
) {
    val timeSeconds: Double?
        get() = timeMs?.let { it / 1000.0 }

    val formattedTimestamp: String
        get() {
            val ms = timeMs ?: return ""
            if (ms < 0) return ""
            val totalSec = ms / 1000L
            val mins = totalSec / 60L
            val secs = totalSec % 60L
            val centis = (ms % 1000L) / 10L
            return String.format(Locale.US, "[%02d:%02d.%02d]", mins, secs, centis)
        }

    companion object {
        fun formatTimestampMs(ms: Long): String {
            val clamped = ms.coerceAtLeast(0L)
            val totalSec = clamped / 1000L
            val mins = totalSec / 60L
            val secs = totalSec % 60L
            val centis = (clamped % 1000L) / 10L
            return String.format(Locale.US, "[%02d:%02d.%02d]", mins, secs, centis)
        }
    }
}

sealed interface LyricsState {
    data object Idle : LyricsState
    data object Loading : LyricsState
    data class Synced(val lines: List<LyricLine>) : LyricsState
    data class Plain(val text: String) : LyricsState
    data object NotFound : LyricsState
}
