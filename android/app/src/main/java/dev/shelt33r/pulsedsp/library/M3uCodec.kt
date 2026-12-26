package dev.shelt33r.pulsedsp.library

data class M3uEntry(
    val path: String,
    val title: String? = null,
    val durationSec: Int = -1
)

data class M3uMatchResult<T>(
    val matched: List<T>,
    val unmatched: List<M3uEntry>
)

/**
 * Pure, testable M3U / M3U8 parser and writer.
 * Supports #EXTM3U, #EXTINF, relative/absolute paths, UTF-8 with optional BOM, and unicode paths.
 */
object M3uCodec {
    private const val UTF8_BOM = '\uFEFF'

    fun parse(rawContent: String): List<M3uEntry> {
        val cleaned = rawContent.removePrefix(UTF8_BOM.toString())
        val entries = mutableListOf<M3uEntry>()
        var pendingTitle: String? = null
        var pendingDuration = -1

        for (rawLine in cleaned.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                val payload = line.substringAfter(':').trim()
                val commaIdx = payload.indexOf(',')
                if (commaIdx >= 0) {
                    pendingDuration = payload.substring(0, commaIdx).trim().let {
                        it.toIntOrNull() ?: it.toDoubleOrNull()?.toInt()
                    } ?: -1
                    pendingTitle = payload.substring(commaIdx + 1).trim().ifEmpty { null }
                } else {
                    pendingDuration = payload.let {
                        it.toIntOrNull() ?: it.toDoubleOrNull()?.toInt()
                    } ?: -1
                    pendingTitle = null
                }
                continue
            }
            if (line.startsWith("#")) {
                // Ignore #EXTM3U and other comment directives
                continue
            }
            entries.add(
                M3uEntry(
                    path = line,
                    title = pendingTitle,
                    durationSec = pendingDuration
                )
            )
            pendingTitle = null
            pendingDuration = -1
        }
        return entries
    }

    fun write(entries: List<M3uEntry>): String {
        val sb = StringBuilder()
        sb.append("#EXTM3U\n")
        for (entry in entries) {
            if (!entry.title.isNullOrBlank()) {
                sb.append("#EXTINF:").append(entry.durationSec).append(',').append(entry.title).append('\n')
            }
            sb.append(entry.path).append('\n')
        }
        return sb.toString()
    }

    /**
     * Matches M3U entries against library tracks by normalized relative path suffix first,
     * then by filename (case-insensitive).
     */
    fun <T> matchEntries(
        entries: List<M3uEntry>,
        library: List<T>,
        relativePathOf: (T) -> String,
        fileNameOf: (T) -> String
    ): M3uMatchResult<T> {
        val byRelPath = HashMap<String, T>(library.size)
        val byFileName = HashMap<String, T>(library.size)
        for (item in library) {
            val normRel = normalizePath(relativePathOf(item))
            if (normRel.isNotEmpty()) {
                byRelPath.putIfAbsent(normRel, item)
            }
            val normName = fileNameOf(item).trim().lowercase(java.util.Locale.ROOT)
            if (normName.isNotEmpty()) {
                byFileName.putIfAbsent(normName, item)
            }
        }

        val matched = mutableListOf<T>()
        val unmatched = mutableListOf<M3uEntry>()
        for (entry in entries) {
            val normEntry = normalizePath(entry.path)
            val entryFileName = normEntry.substringAfterLast('/').lowercase(java.util.Locale.ROOT)
            val found = byRelPath[normEntry]
                ?: byRelPath.entries.firstOrNull { normEntry.endsWith("/${it.key}") || it.key.endsWith("/$normEntry") }?.value
                ?: byFileName[entryFileName]
            if (found != null) {
                matched.add(found)
            } else {
                unmatched.add(entry)
            }
        }
        return M3uMatchResult(matched, unmatched)
    }

    fun normalizePath(path: String): String =
        path.replace('\\', '/').trim().trimStart('/').lowercase(java.util.Locale.ROOT)
}
