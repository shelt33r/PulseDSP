package dev.shelt33r.pulsedsp.lyrics

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import dev.shelt33r.pulsedsp.audio.PlaybackController
import dev.shelt33r.pulsedsp.library.EmbeddedTagReader
import dev.shelt33r.pulsedsp.library.LibraryManager
import dev.shelt33r.pulsedsp.library.Track
import dev.shelt33r.pulsedsp.ui.theme.UiPreferencesManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.roundToInt

class LyricsManager(
    private val context: Context,
    private val playbackController: PlaybackController,
    private val uiPreferences: UiPreferencesManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val localCacheDir = File(context.filesDir, "lyrics_cache").apply { mkdirs() }
    private val notFoundTrackIds: MutableSet<String> =
        java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    private val _state = MutableStateFlow<LyricsState>(LyricsState.Idle)
    val state: StateFlow<LyricsState> = _state.asStateFlow()

    private val offsetsFile = File(context.filesDir, "lyrics_offsets.json")
    private val offsetsFileLock = Any()
    private val _lyricsOffsets = MutableStateFlow<Map<String, Int>>(emptyMap())
    val lyricsOffsets: StateFlow<Map<String, Int>> = _lyricsOffsets.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            val disk = loadOffsetsFromDisk()
            if (disk.isNotEmpty()) {
                val merged = disk.toMutableMap()
                _lyricsOffsets.value.forEach { (k, v) ->
                    if (v == 0) merged.remove(k) else merged[k] = v
                }
                _lyricsOffsets.value = merged
            }
        }
    }

    fun offsetMs(trackId: String?): Int =
        if (trackId == null) 0 else (_lyricsOffsets.value[trackId] ?: 0)

    fun adjustOffset(trackId: String, deltaMs: Int) {
        val current = _lyricsOffsets.value[trackId] ?: 0
        val next = (current + deltaMs).coerceIn(-30_000, 30_000)
        val updated = _lyricsOffsets.value.toMutableMap()
        if (next == 0) updated.remove(trackId) else updated[trackId] = next
        _lyricsOffsets.value = updated
        saveOffsetsToDisk(updated)
    }

    fun resetOffset(trackId: String) {
        if (!_lyricsOffsets.value.containsKey(trackId)) return
        val updated = _lyricsOffsets.value.toMutableMap().apply { remove(trackId) }
        _lyricsOffsets.value = updated
        saveOffsetsToDisk(updated)
    }

    fun replaceAllOffsets(map: Map<String, Int>) {
        val cleaned = map.filterValues { it != 0 }
        _lyricsOffsets.value = cleaned
        saveOffsetsToDisk(cleaned)
    }

    private fun loadOffsetsFromDisk(): Map<String, Int> {
        return try {
            if (!offsetsFile.exists()) return emptyMap()
            val obj = JSONObject(offsetsFile.readText(Charsets.UTF_8))
            val result = mutableMapOf<String, Int>()
            obj.keys().forEach { key ->
                val v = obj.optInt(key, 0)
                if (v != 0) result[key] = v
            }
            result
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    private fun saveOffsetsToDisk(@Suppress("UNUSED_PARAMETER") map: Map<String, Int>) {
        scope.launch(Dispatchers.IO) {
            synchronized(offsetsFileLock) {
                try {
                    val latest = _lyricsOffsets.value
                    val obj = JSONObject()
                    latest.forEach { (k, v) -> if (v != 0) obj.put(k, v) }
                    val json = obj.toString()
                    val tempFile = File(offsetsFile.parentFile, "${offsetsFile.name}.tmp")
                    tempFile.writeText(json, Charsets.UTF_8)
                    if (!tempFile.renameTo(offsetsFile)) {
                        offsetsFile.writeText(json, Charsets.UTF_8)
                        tempFile.delete()
                    }
                } catch (_: Throwable) {
                }
            }
        }
    }

    private var currentTrackId: String? = null
    private var activeJob: Job? = null
    @Volatile
    private var isForeground: Boolean = true
    @Volatile
    private var deferredNetworkTrack: Track? = null

    fun setForeground(foreground: Boolean) {
        isForeground = foreground
        val pending = deferredNetworkTrack ?: return
        if (foreground && pending.id == currentTrackId) {
            deferredNetworkTrack = null
            loadLyrics(pending, forceNetworkRetry = false)
        }
    }

    fun clearNotFoundCacheAndReload(track: Track?) {
        notFoundTrackIds.clear()
        deferredNetworkTrack = null
        if (track != null && track.id == currentTrackId && _state.value is LyricsState.NotFound) {
            loadLyrics(track, forceNetworkRetry = true)
        }
    }

    fun loadLyrics(track: Track?, forceNetworkRetry: Boolean = false) {
        activeJob?.cancel()

        if (track == null) {
            currentTrackId = null
            deferredNetworkTrack = null
            _state.value = LyricsState.Idle
            return
        }

        currentTrackId = track.id
        if (deferredNetworkTrack?.id != track.id) {
            deferredNetworkTrack = null
        }
        _state.value = LyricsState.Loading
        val lrclibOn = uiPreferences.lyricsOnlineLrclib.value
        val neteaseOn = uiPreferences.lyricsOnlineNetease.value
        val anyOnlineEnabled = lrclibOn || neteaseOn
        val allowNetwork = anyOnlineEnabled && (isForeground || forceNetworkRetry)

        activeJob = scope.launch {
            val resolved = withContext(Dispatchers.IO) {
                resolveLyrics(track, forceNetworkRetry, allowNetwork, lrclibOn, neteaseOn)
            }
            if (currentTrackId == track.id) {
                if (resolved is LyricsState.NotFound && anyOnlineEnabled && !allowNetwork) {
                    deferredNetworkTrack = track
                } else {
                    deferredNetworkTrack = null
                }
                _state.value = resolved
            }
        }
    }

    private fun resolveLyrics(
        track: Track,
        forceNetworkRetry: Boolean,
        allowNetwork: Boolean,
        useLrclib: Boolean,
        useNetease: Boolean
    ): LyricsState {
        // Step 1: Fast local priority (local cache override -> pre-indexed SAF .lrc/.txt -> file:// sibling -> embedded tags)
        val cachedLrc = cachedLyricsFile(track, "lrc")
        if (cachedLrc.exists()) {
            val raw = runCatching { cachedLrc.readText(Charsets.UTF_8) }.getOrNull()
            if (!raw.isNullOrBlank()) {
                val parsed = parseLrcWithCoreDSP(raw)
                if (parsed.any { it.timeMs != null }) return LyricsState.Synced(parsed)
                return LyricsState.Plain(raw)
            }
        }

        track.lrcUriString?.let { lrcUriStr ->
            try {
                context.contentResolver.openInputStream(Uri.parse(lrcUriStr))
                    ?.bufferedReader(Charsets.UTF_8)
                    ?.use { it.readText() }
                    ?.takeIf { it.isNotBlank() }
                    ?.let { raw ->
                        val parsed = parseLrcWithCoreDSP(raw)
                        if (parsed.isNotEmpty()) {
                            return if (parsed.any { it.timeMs != null }) {
                                LyricsState.Synced(parsed)
                            } else {
                                LyricsState.Plain(raw)
                            }
                        }
                    }
            } catch (_: Throwable) {
            }
        }

        readLocalFileSibling(track, "lrc")?.takeIf { it.isNotBlank() }?.let { raw ->
            val parsed = parseLrcWithCoreDSP(raw)
            if (parsed.isNotEmpty()) {
                return if (parsed.any { it.timeMs != null }) LyricsState.Synced(parsed) else LyricsState.Plain(raw)
            }
        }

        readLocalFileSibling(track, "txt")?.takeIf { it.isNotBlank() }?.let { raw ->
            return LyricsState.Plain(raw)
        }

        val cachedTxt = cachedLyricsFile(track, "txt")
        if (cachedTxt.exists()) {
            val raw = runCatching { cachedTxt.readText(Charsets.UTF_8) }.getOrNull()
            if (!raw.isNullOrBlank()) return LyricsState.Plain(raw)
        }

        val ext = track.fileName.substringAfterLast('.', "")
        val embedded = EmbeddedTagReader.readEmbeddedLyrics(context, Uri.parse(track.uriString), ext)
        if (!embedded.isNullOrBlank()) {
            val parsed = parseLrcWithCoreDSP(embedded)
            return if (parsed.any { it.timeMs != null }) {
                LyricsState.Synced(parsed)
            } else {
                LyricsState.Plain(embedded)
            }
        }

        if (!allowNetwork) {
            return LyricsState.NotFound
        }

        if (!forceNetworkRetry && track.id in notFoundTrackIds) {
            return LyricsState.NotFound
        }

        // Step 2: LRCLIB (opt-in)
        if (useLrclib) {
            val lrclib = fetchFromLrclib(track)
            if (lrclib != null) {
                if (!lrclib.first.isNullOrBlank()) {
                    val synced = lrclib.first!!
                    saveSiblingOrCache(track, "lrc", synced)
                    val parsed = parseLrcWithCoreDSP(synced)
                    return if (parsed.any { it.timeMs != null }) LyricsState.Synced(parsed) else LyricsState.Plain(synced)
                }
                if (!lrclib.second.isNullOrBlank()) {
                    val plain = lrclib.second!!
                    saveSiblingOrCache(track, "txt", plain)
                    return LyricsState.Plain(plain)
                }
            }
        }

        // Step 3: NetEase fallback (opt-in)
        if (useNetease) {
            val neteaseRaw = fetchFromNetEase(track)
            if (!neteaseRaw.isNullOrBlank()) {
                val parsed = parseLrcWithCoreDSP(neteaseRaw)
                return if (parsed.any { it.timeMs != null }) {
                    saveSiblingOrCache(track, "lrc", neteaseRaw)
                    LyricsState.Synced(parsed)
                } else {
                    saveSiblingOrCache(track, "txt", neteaseRaw)
                    LyricsState.Plain(neteaseRaw)
                }
            }
        }

        notFoundTrackIds.add(track.id)
        return LyricsState.NotFound
    }

    fun parseLrcWithCoreDSP(content: String): List<LyricLine> {
        return playbackController.parseLrc(content).map { nativeLine ->
            val rawText = nativeLine.text
            val ms = if (nativeLine.timeMs >= 0L) nativeLine.timeMs else null
            if (rawText.contains('<')) {
                val parsed = parseEnhancedWords(rawText)
                if (parsed != null) {
                    LyricLine(timeMs = ms, text = parsed.first, words = parsed.second)
                } else {
                    LyricLine(timeMs = ms, text = rawText)
                }
            } else {
                LyricLine(timeMs = ms, text = rawText)
            }
        }
    }

    private fun parseEnhancedWords(raw: String): Pair<String, List<LyricWord>>? {
        val matches = ENHANCED_WORD_REGEX.findAll(raw).toList()
        if (matches.isEmpty()) return null

        val clean = StringBuilder()
        val words = ArrayList<LyricWord>(matches.size)

        val firstStart = matches.first().range.first
        if (firstStart > 0) {
            clean.append(raw.substring(0, firstStart))
        }

        for (m in matches) {
            val mins = m.groupValues[1].toLongOrNull() ?: 0L
            val secs = m.groupValues[2].toLongOrNull() ?: 0L
            val fracStr = m.groupValues[3]
            val fracMs = when (fracStr.length) {
                1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                3 -> fracStr.toLongOrNull() ?: 0L
                else -> 0L
            }
            val wordTimeMs = mins * 60_000L + secs * 1_000L + fracMs
            val segment = m.groupValues[4]
            clean.append(segment)
            if (segment.isNotEmpty()) {
                words.add(LyricWord(timeMs = wordTimeMs, text = segment))
            }
        }

        if (words.isEmpty()) return null
        val full = clean.toString()
        val trimmed = full.trim()
        return (if (trimmed.isNotEmpty()) trimmed else full) to words
    }

    private companion object {
        val ENHANCED_WORD_REGEX = Regex("""<(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?>([^<]*)""")
    }

    fun currentLinesForEditing(): List<LyricLine> {
        return when (val s = _state.value) {
            is LyricsState.Synced -> s.lines
            is LyricsState.Plain -> s.text.lines().map { LyricLine(timeMs = null, text = it) }
            else -> listOf(LyricLine(timeMs = null, text = ""))
        }
    }

    private fun serializeLrcLines(lines: List<LyricLine>): String =
        lines.joinToString("\n") { line ->
            val prefix = if ((line.timeMs ?: -1L) >= 0L) line.formattedTimestamp else ""
            val words = line.words
            if (!words.isNullOrEmpty()) {
                val body = words.joinToString("") { w ->
                    val mins = w.timeMs / 60_000L
                    val secs = (w.timeMs % 60_000L) / 1_000L
                    val centis = (w.timeMs % 1_000L) / 10L
                    String.format(java.util.Locale.US, "<%02d:%02d.%02d>%s", mins, secs, centis, w.text)
                }
                "$prefix$body"
            } else {
                "$prefix${line.text}"
            }
        }

    fun saveCurrentLyricsToFile(track: Track): Boolean {
        return when (val s = _state.value) {
            is LyricsState.Synced -> {
                if (s.lines.isEmpty()) return false
                val serialized = serializeLrcLines(s.lines)
                saveSiblingOrCache(track, "lrc", serialized)
                true
            }
            is LyricsState.Plain -> {
                if (s.text.isBlank()) return false
                saveSiblingOrCache(track, "txt", s.text)
                true
            }
            else -> false
        }
    }

    fun deleteLyrics(track: Track) {
        scope.launch {
            withContext(Dispatchers.IO) {
                deleteSiblingAndCache(track, "lrc")
                deleteSiblingAndCache(track, "txt")
            }
            resetOffset(track.id)
            notFoundTrackIds.add(track.id)
            if (currentTrackId == track.id) {
                _state.value = LyricsState.NotFound
            }
        }
    }

    private fun deleteSiblingAndCache(track: Track, ext: String) {
        val targetName = "${track.baseFileNameWithoutExtension}.$ext"
        val uri = Uri.parse(track.uriString)
        if (uri.scheme == "file") {
            val path = uri.path
            if (path != null) {
                try {
                    val sibling = File(File(path).parentFile, targetName)
                    if (sibling.exists()) sibling.delete()
                } catch (_: Throwable) {
                }
            }
        } else if (track.parentTreeUri != null) {
            try {
                val root = DocumentFile.fromTreeUri(context, Uri.parse(track.parentTreeUri))
                if (root != null) {
                    val parentDir = findParentDocument(root, track.uriString) ?: root
                    parentDir.findFile(targetName)?.delete()
                }
            } catch (_: Throwable) {
            }
        }
        try {
            val cached = cachedLyricsFile(track, ext)
            if (cached.exists()) cached.delete()
        } catch (_: Throwable) {
        }
    }

    fun saveLrc(lines: List<LyricLine>, track: Track) {
        val serialized = serializeLrcLines(lines)

        notFoundTrackIds.remove(track.id)
        scope.launch {
            withContext(Dispatchers.IO) {
                saveSiblingOrCache(track, "lrc", serialized)
            }
            val parsed = parseLrcWithCoreDSP(serialized)
            _state.value = when {
                parsed.any { it.timeMs != null } -> LyricsState.Synced(parsed)
                serialized.isNotBlank() -> LyricsState.Plain(serialized)
                else -> LyricsState.NotFound
            }
        }
    }

    fun importLrcFromUri(uri: Uri, track: Track) {
        scope.launch {
            val content = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                } catch (_: Throwable) {
                    null
                }
            } ?: return@launch
            val parsed = parseLrcWithCoreDSP(content)
            if (parsed.isNotEmpty()) {
                saveLrc(parsed, track)
            }
        }
    }

    suspend fun applyImportedLrcFromUri(
        uri: Uri,
        fileName: String?,
        allTracks: List<Track>,
        activeTrack: Track?
    ): Int {
        val raw = withContext(Dispatchers.IO) {
            try {
                context.contentResolver.openInputStream(uri)
                    ?.bufferedReader(Charsets.UTF_8)
                    ?.use { it.readText() }
            } catch (_: Throwable) {
                null
            }
        }?.takeIf { it.isNotBlank() } ?: return 0

        val baseName = (fileName ?: uri.lastPathSegment ?: "")
            .substringBeforeLast('.')
            .trim()
        val matches = if (baseName.isNotEmpty()) {
            allTracks.filter { it.baseFileNameWithoutExtension.equals(baseName, ignoreCase = true) }
        } else {
            emptyList()
        }.ifEmpty {
            listOfNotNull(activeTrack)
        }

        if (matches.isEmpty()) return 0

        withContext(Dispatchers.IO) {
            for (track in matches) {
                saveSiblingOrCache(track, "lrc", raw)
            }
        }

        for (track in matches) {
            notFoundTrackIds.remove(track.id)
        }

        val activeId = activeTrack?.id ?: currentTrackId
        if (activeId != null && matches.any { it.id == activeId }) {
            val parsed = parseLrcWithCoreDSP(raw)
            _state.value = when {
                parsed.any { it.timeMs != null } -> LyricsState.Synced(parsed)
                raw.isNotBlank() -> LyricsState.Plain(raw)
                else -> LyricsState.NotFound
            }
        }

        return matches.size
    }

    // --- Local File / SAF Helpers ---

    private fun cachedLyricsFile(track: Track, ext: String): File {
        val hash = track.id.hashCode().toUInt().toString(16)
        return File(localCacheDir, "lyr_$hash.$ext")
    }

    private fun readLocalFileSibling(track: Track, ext: String): String? {
        val targetName = "${track.baseFileNameWithoutExtension}.$ext"
        val uri = Uri.parse(track.uriString)
        if (uri.scheme == "file") {
            val path = uri.path ?: return null
            val sibling = File(File(path).parentFile, targetName)
            if (sibling.exists() && sibling.isFile) {
                return try { sibling.readText(Charsets.UTF_8) } catch (_: Throwable) { null }
            }
        }
        return null
    }

    private fun saveSiblingOrCache(track: Track, ext: String, content: String) {
        val targetName = "${track.baseFileNameWithoutExtension}.$ext"
        var savedNextToTrack = false
        val uri = Uri.parse(track.uriString)

        if (uri.scheme == "file") {
            val path = uri.path
            if (path != null) {
                try {
                    val sibling = File(File(path).parentFile, targetName)
                    sibling.writeText(content, Charsets.UTF_8)
                    savedNextToTrack = true
                } catch (_: Throwable) {
                }
            }
        } else {
            if (ext.equals("lrc", ignoreCase = true) && !track.lrcUriString.isNullOrBlank()) {
                try {
                    val lrcUri = Uri.parse(track.lrcUriString)
                    context.contentResolver.openOutputStream(lrcUri, "wt")?.use { os ->
                        os.write(content.toByteArray(Charsets.UTF_8))
                        savedNextToTrack = true
                    }
                } catch (_: Throwable) {
                }
            }
            if (!savedNextToTrack && track.parentTreeUri != null) {
                try {
                    val root = DocumentFile.fromTreeUri(context, Uri.parse(track.parentTreeUri))
                    if (root != null) {
                        val parentDir = findParentDocument(root, track.uriString) ?: root
                        val existing = parentDir.findFile(targetName)
                        val mimeType = if (ext.equals("lrc", ignoreCase = true)) {
                            "application/octet-stream"
                        } else {
                            "text/plain"
                        }
                        val targetDoc = existing ?: parentDir.createFile(mimeType, targetName)
                        if (targetDoc != null) {
                            context.contentResolver.openOutputStream(targetDoc.uri, "wt")?.use { os ->
                                os.write(content.toByteArray(Charsets.UTF_8))
                                savedNextToTrack = true
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
            }
        }

        // Always keep a fast internal cache copy so content:// tracks hit disk immediately on next play
        // without waiting for a full library rescan to populate track.lrcUriString.
        try {
            cachedLyricsFile(track, ext).writeText(content, Charsets.UTF_8)
        } catch (_: Throwable) {
        }
    }

    private fun findParentDocument(dir: DocumentFile, trackUriStr: String): DocumentFile? {
        val children = try { dir.listFiles() } catch (_: Throwable) { emptyArray() }
        for (child in children) {
            if (child.isFile && child.uri.toString() == trackUriStr) {
                return dir
            }
        }
        for (child in children) {
            if (child.isDirectory) {
                val found = findParentDocument(child, trackUriStr)
                if (found != null) return found
            }
        }
        return null
    }

    private fun isUnknownArtist(artist: String): Boolean {
        val trimmed = artist.trim()
        return trimmed.isEmpty() ||
            trimmed == LibraryManager.UNKNOWN_ARTIST ||
            trimmed.equals("Unknown Artist", ignoreCase = true) ||
            trimmed.equals("<unknown>", ignoreCase = true)
    }

    private fun cleanedSearchTitle(raw: String): String {
        var s = raw
            .replace(Regex("^\\d{1,3}[.\\s-]+"), "")
            .replace(Regex("\\([^)]*(feat|ft\\.|prod|remix|slowed|reverb|speed|official)[^)]*\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\[[^\\]]*\\]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (s.isEmpty()) s = raw.trim()
        return s
    }

    // --- LRCLIB API ---

    private fun isAcceptableLyricsScript(text: String, track: Track): Boolean {
        val artistQuery = if (isUnknownArtist(track.artist)) "" else track.artist
        if (!containsCjk(track.title) && !containsCjk(artistQuery) && cjkLetterRatio(text) > 0.25) {
            return false
        }
        return true
    }

    private fun matchesLrclibSearchCandidate(obj: JSONObject, track: Track): Boolean {
        val candTitle = obj.optString("trackName").ifBlank { obj.optString("name") }
        if (!titlesMatchStrictly(track.title, candTitle)) return false
        val candDur = obj.optDouble("duration", -1.0)
        if (track.durationSec > 1.0 && !candDur.isNaN() && candDur > 0.0) {
            if (kotlin.math.abs(candDur - track.durationSec) > 10.0) return false
        }
        return true
    }

    private fun fetchFromLrclib(track: Track): Pair<String?, String?>? {
        val artistQuery = if (isUnknownArtist(track.artist)) "" else track.artist
        val encTitle = URLEncoder.encode(track.title, "UTF-8")
        val encArtist = URLEncoder.encode(artistQuery, "UTF-8")
        val dur = track.durationSec.roundToInt().coerceAtLeast(0)

        val getUrl = "https://lrclib.net/api/get?track_name=$encTitle&artist_name=$encArtist&duration=$dur"
        httpGet(getUrl, "PulseDSP/1.0 (https://github.com/shelt33r/PulseDSP)")?.let { body ->
            try {
                val obj = JSONObject(body)
                val synced = obj.optString("syncedLyrics")
                    .takeIf { it.isNotBlank() && it != "null" && isAcceptableLyricsScript(it, track) }
                val plain = obj.optString("plainLyrics")
                    .takeIf { it.isNotBlank() && it != "null" && isAcceptableLyricsScript(it, track) }
                if (synced != null || plain != null) return synced to plain
            } catch (_: Throwable) {
            }
        }

        val q = if (artistQuery.isBlank()) track.title else "$artistQuery ${track.title}"
        searchLrclib(q, track)?.let { return it }

        val cleanTitle = cleanedSearchTitle(track.title)
        val cleanQuery = if (artistQuery.isBlank()) cleanTitle else "$artistQuery $cleanTitle"
        if (cleanQuery != q) {
            searchLrclib(cleanQuery, track)?.let { return it }
        }
        return null
    }

    private fun searchLrclib(query: String, track: Track): Pair<String?, String?>? {
        val searchUrl = "https://lrclib.net/api/search?q=${URLEncoder.encode(query, "UTF-8")}"
        httpGet(searchUrl, "PulseDSP/1.0 (https://github.com/shelt33r/PulseDSP)")?.let { body ->
            try {
                val arr = JSONArray(body)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    if (!matchesLrclibSearchCandidate(obj, track)) continue
                    val synced = obj.optString("syncedLyrics")
                        .takeIf { it.isNotBlank() && it != "null" && isAcceptableLyricsScript(it, track) }
                    if (synced != null) {
                        val plain = obj.optString("plainLyrics")
                            .takeIf { it.isNotBlank() && it != "null" && isAcceptableLyricsScript(it, track) }
                        return synced to plain
                    }
                }
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    if (!matchesLrclibSearchCandidate(obj, track)) continue
                    val plain = obj.optString("plainLyrics")
                        .takeIf { it.isNotBlank() && it != "null" && isAcceptableLyricsScript(it, track) }
                    if (plain != null) return null to plain
                }
            } catch (_: Throwable) {
            }
        }
        return null
    }

    // --- NetEase Cloud Music Fallback ---

    private fun normalizeForLyricsMatch(raw: String): String {
        val lower = cleanedSearchTitle(raw).lowercase(Locale.ROOT)
        val sb = StringBuilder(lower.length)
        for (ch in lower) {
            sb.append(if (ch.isLetterOrDigit()) ch else ' ')
        }
        return sb.toString().trim().replace(Regex("\\s+"), " ")
    }

    private fun isCjkCodePoint(cp: Int): Boolean =
        cp in 0x4E00..0x9FFF ||
            cp in 0x3400..0x4DBF ||
            cp in 0x3040..0x30FF ||
            cp in 0xAC00..0xD7AF

    private fun containsCjk(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (isCjkCodePoint(cp)) return true
            i += Character.charCount(cp)
        }
        return false
    }

    private fun cjkLetterRatio(text: String): Double {
        var cjk = 0
        var letters = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (isCjkCodePoint(cp)) {
                cjk++
                letters++
            } else if (Character.isLetter(cp)) {
                letters++
            }
            i += Character.charCount(cp)
        }
        return if (letters > 0) cjk.toDouble() / letters.toDouble() else 0.0
    }

    private fun titlesMatchStrictly(trackTitle: String, candidateTitle: String): Boolean {
        val a = normalizeForLyricsMatch(trackTitle)
        val b = normalizeForLyricsMatch(candidateTitle)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        val shorter = if (a.length <= b.length) a else b
        val longer = if (a.length <= b.length) b else a
        if (shorter.length >= 4 && longer.contains(shorter)) return true
        val tokensA = a.split(' ').toSet()
        val tokensB = b.split(' ').toSet()
        val overlap = tokensA.intersect(tokensB).size
        val minCount = minOf(tokensA.size, tokensB.size)
        return minCount >= 2 && overlap.toDouble() / minCount.toDouble() >= 0.85
    }

    private fun artistsMatchStrictly(trackArtist: String, candidateArtists: List<String>): Boolean {
        val trackTokens = trackArtist
            .replace(Regex("\\s+(?:feat\\.?|ft\\.?|featuring)\\s+", RegexOption.IGNORE_CASE), ",")
            .split(',', ';', '/')
            .map { normalizeForLyricsMatch(it) }
            .filter { it.isNotEmpty() }
        if (trackTokens.isEmpty()) return true
        val candTokens = candidateArtists
            .map { normalizeForLyricsMatch(it) }
            .filter { it.isNotEmpty() }
        if (candTokens.isEmpty()) return false
        for (t in trackTokens) {
            for (c in candTokens) {
                if (t == c) return true
                if (t.length >= 3 && c.contains(t)) return true
                if (c.length >= 3 && t.contains(c)) return true
            }
        }
        return false
    }

    private fun fetchFromNetEase(track: Track): String? {
        val artistQuery = if (isUnknownArtist(track.artist)) "" else track.artist.trim()
        val titleQuery = cleanedSearchTitle(track.title)
        val keyword = if (artistQuery.isEmpty()) titleQuery else "$artistQuery $titleQuery"
        if (keyword.isBlank()) return null

        val ua = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
        val headers = mapOf("Referer" to "https://music.163.com/")
        val searchUrl = "https://music.163.com/api/search/get?s=${URLEncoder.encode(keyword, "UTF-8")}&type=1&limit=8"
        val searchJson = httpGet(searchUrl, ua, headers, connectTimeoutMs = 6000, readTimeoutMs = 10000) ?: return null

        val targetMs = (track.durationSec * 1000.0).roundToInt().toLong()
        val songId = try {
            val songs = JSONObject(searchJson).optJSONObject("result")?.optJSONArray("songs") ?: return null
            var matchedId: Long? = null
            for (i in 0 until songs.length()) {
                val sObj = songs.getJSONObject(i)
                val candTitle = sObj.optString("name", "")
                if (!titlesMatchStrictly(track.title, candTitle)) continue
                if (artistQuery.isNotEmpty()) {
                    val artistsArr = sObj.optJSONArray("artists")
                    val candArtists = buildList {
                        if (artistsArr != null) {
                            for (j in 0 until artistsArr.length()) {
                                val aName = artistsArr.optJSONObject(j)?.optString("name", "") ?: ""
                                if (aName.isNotBlank()) add(aName)
                            }
                        }
                    }
                    if (!artistsMatchStrictly(artistQuery, candArtists)) continue
                }
                val dur = sObj.optLong("duration", 0L)
                if (targetMs > 1000L && dur > 0L && kotlin.math.abs(dur - targetMs) > 4_000L) continue
                val id = sObj.optLong("id", 0L)
                if (id > 0L) {
                    matchedId = id
                    break
                }
            }
            matchedId
        } catch (_: Throwable) {
            null
        } ?: return null

        val lyrUrl = "https://music.163.com/api/song/lyric?os=pc&id=$songId&lv=-1&kv=-1&tv=-1"
        val lyrJson = httpGet(lyrUrl, ua, headers, connectTimeoutMs = 6000, readTimeoutMs = 10000) ?: return null

        return try {
            val raw = JSONObject(lyrJson).optJSONObject("lrc")?.optString("lyric")
            if (raw.isNullOrBlank() || raw == "null") {
                null
            } else {
                val normalized = raw
                    .replace("\r\n", "\n")
                    .replace("\r", "\n")
                    .trim()
                if (normalized.isEmpty() || normalized.contains("纯音乐，请欣赏")) {
                    null
                } else if (!containsCjk(track.title) && !containsCjk(artistQuery) && cjkLetterRatio(normalized) > 0.25) {
                    null
                } else {
                    normalized
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun httpGet(
        urlStr: String,
        userAgent: String,
        extraHeaders: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = 3500,
        readTimeoutMs: Int = 4500
    ): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                requestMethod = "GET"
                setRequestProperty("User-Agent", userAgent)
                for ((k, v) in extraHeaders) {
                    setRequestProperty(k, v)
                }
            }
            if (conn.responseCode == 200) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
