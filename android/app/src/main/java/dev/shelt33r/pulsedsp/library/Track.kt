package dev.shelt33r.pulsedsp.library

import androidx.compose.runtime.Immutable
import java.util.Locale

enum class TrackSortOrder(val rawValue: String, val displayTitle: String) {
    TRACK_NUMBER("trackNumber", "По номеру трека"),
    DATE_ADDED("dateAdded", "По дате добавления"),
    TITLE("title", "По названию"),
    ARTIST("artist", "По исполнителю"),
    FILE_SIZE("fileSize", "По размеру файла");

    companion object {
        fun fromRaw(raw: String?): TrackSortOrder =
            entries.firstOrNull { it.rawValue == raw } ?: TRACK_NUMBER
    }
}

@Immutable
data class Track(
    val id: String,              // Content/File URI string
    val uriString: String,
    val parentTreeUri: String?,  // Persisted SAF tree URI if inside SAF folder
    val fileName: String,
    val title: String,
    val artist: String,
    val album: String,
    val discNumber: Int,
    val trackNumber: Int,
    val durationSec: Double,
    val formatLabel: String,     // MP3, FLAC, M4A, AAC, OGG, OPUS, WAV
    val sampleRateHz: Int,
    val bitrateKbps: Int = 0,
    val fileSize: Long,
    val dateAddedMs: Long,
    val modifiedMs: Long,
    val artworkFileName: String?,
    val lrcUriString: String? = null,
    val isFavorite: Boolean = false,
    val playCount: Int = 0
) {
    val baseFileNameWithoutExtension: String
        get() = fileName.substringBeforeLast('.', fileName)

    val formattedDuration: String = formatDuration(durationSec)

    val effectiveBitrateKbps: Int
        get() = when {
            bitrateKbps > 0 -> bitrateKbps
            fileSize > 0L && durationSec > 1.0 ->
                ((fileSize * 8.0) / (durationSec * 1000.0)).toInt().coerceAtLeast(1)
            else -> 0
        }

    val technicalSummary: String = buildTechnicalSummary()

    private fun buildTechnicalSummary(): String {
        val parts = mutableListOf(formatLabel)
        if (sampleRateHz > 0) {
            val khz = sampleRateHz / 1000.0
            val khzStr = if (khz % 1.0 == 0.0) {
                String.format(Locale.US, "%.0f kHz", khz)
            } else {
                String.format(Locale.US, "%.1f kHz", khz)
            }
            parts.add(khzStr)
        }
        if (effectiveBitrateKbps > 0) {
            parts.add("$effectiveBitrateKbps kbps")
        }
        return parts.joinToString(" • ")
    }

    companion object {
        fun formatDuration(seconds: Double): String {
            if (!seconds.isFinite() || seconds < 0.0) return "0:00"
            val total = seconds.toInt()
            val mins = total / 60
            val secs = total % 60
            return String.format(Locale.US, "%d:%02d", mins, secs)
        }

        fun formatRemaining(remainingSeconds: Double): String {
            val clamped = remainingSeconds.coerceAtLeast(0.0)
            return "-${formatDuration(clamped)}"
        }
    }
}

object NaturalStringComparator : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var ia = 0
        var ib = 0
        val la = a.length
        val lb = b.length

        while (ia < la && ib < lb) {
            val ca = a[ia]
            val cb = b[ib]

            if (ca.isDigit() && cb.isDigit()) {
                val startA = ia
                while (ia < la && a[ia].isDigit()) ia++
                val startB = ib
                while (ib < lb && b[ib].isDigit()) ib++

                val numA = a.substring(startA, ia).trimStart('0')
                val numB = b.substring(startB, ib).trimStart('0')
                if (numA.length != numB.length) {
                    return numA.length.compareTo(numB.length)
                }
                val numCmp = numA.compareTo(numB)
                if (numCmp != 0) return numCmp
            } else {
                val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (cmp != 0) return cmp
                ia++
                ib++
            }
        }
        return (la - ia).compareTo(lb - ib)
    }
}
