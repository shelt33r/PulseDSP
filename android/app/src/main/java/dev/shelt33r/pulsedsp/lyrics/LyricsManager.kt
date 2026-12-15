package dev.shelt33r.pulsedsp.lyrics

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import dev.shelt33r.pulsedsp.audio.PlaybackController
import dev.shelt33r.pulsedsp.library.EmbeddedTagReader
import dev.shelt33r.pulsedsp.library.LibraryManager
import dev.shelt33r.pulsedsp.library.Track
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
import kotlin.math.roundToInt

class LyricsManager(
    private val context: Context,
    private val playbackController: PlaybackController
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val localCacheDir = File(context.filesDir, "lyrics_cache").apply { mkdirs() }
    private val notFoundTrackIds = mutableSetOf<String>()

    private val _state = MutableStateFlow<LyricsState>(LyricsState.Idle)
    val state: StateFlow<LyricsState> = _state.asStateFlow()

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
        val allowNetwork = isForeground || forceNetworkRetry

        activeJob = scope.launch {
            val resolved = withContext(Dispatchers.IO) {
                resolveLyrics(track, forceNetworkRetry, allowNetwork)
            }
            if (currentTrackId == track.id) {
                if (resolved is LyricsState.NotFound && !allowNetwork) {
                    deferredNetworkTrack = track
                } else {
                    deferredNetworkTrack = null
                }
                _state.value = resolved
            }
        }
    }

    private fun resolveLyrics(track: Track, forceNetworkRetry: Boolean, allowNetwork: Boolean): LyricsState {
        // Step 1: Fast local priority (pre-indexed SAF .lrc/.txt -> file:// sibling -> local cache -> embedded tags)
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

        val cachedLrc = cachedLyricsFile(track, "lrc")
        if (cachedLrc.exists()) {
            val raw = cachedLrc.readText(Charsets.UTF_8)
            if (raw.isNotBlank()) {
                val parsed = parseLrcWithCoreDSP(raw)
                if (parsed.any { it.timeMs != null }) return LyricsState.Synced(parsed)
                return LyricsState.Plain(raw)
            }
        }

        val cachedTxt = cachedLyricsFile(track, "txt")
        if (cachedTxt.exists()) {
            val raw = cachedTxt.readText(Charsets.UTF_8)
            if (raw.isNotBlank()) return LyricsState.Plain(raw)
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

        // Step 2: LRCLIB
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

        // Step 3: Genius fallback (only on LRCLIB miss)
        val genius = fetchFromGenius(track)
        if (!genius.isNullOrBlank()) {
            saveSiblingOrCache(track, "txt", genius)
            return LyricsState.Plain(genius)
        }

        notFoundTrackIds.add(track.id)
        return LyricsState.NotFound
    }

    fun parseLrcWithCoreDSP(content: String): List<LyricLine> {
        return playbackController.parseLrc(content).map { nativeLine ->
            LyricLine(
                timeMs = if (nativeLine.timeMs >= 0L) nativeLine.timeMs else null,
                text = nativeLine.text
            )
        }
    }

    fun currentLinesForEditing(): List<LyricLine> {
        return when (val s = _state.value) {
            is LyricsState.Synced -> s.lines
            is LyricsState.Plain -> s.text.lines().map { LyricLine(timeMs = null, text = it) }
            else -> listOf(LyricLine(timeMs = null, text = ""))
        }
    }

    fun saveLrc(lines: List<LyricLine>, track: Track) {
        val serialized = lines.joinToString("\n") { line ->
            val ms = line.timeMs
            if (ms != null && ms >= 0L) {
                "${line.formattedTimestamp}${line.text}"
            } else {
                line.text
            }
        }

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
        } else if (track.parentTreeUri != null) {
            try {
                val root = DocumentFile.fromTreeUri(context, Uri.parse(track.parentTreeUri))
                if (root != null) {
                    val parentDir = findParentDocument(root, track.uriString) ?: root
                    val existing = parentDir.findFile(targetName)
                    val targetDoc = existing ?: parentDir.createFile("text/plain", targetName)
                    if (targetDoc != null) {
                        context.contentResolver.openOutputStream(targetDoc.uri, "wt")?.use { os ->
                            os.write(content.toByteArray(Charsets.UTF_8))
                        }
                        savedNextToTrack = true
                    }
                }
            } catch (_: Throwable) {
            }
        }

        if (!savedNextToTrack) {
            try {
                cachedLyricsFile(track, ext).writeText(content, Charsets.UTF_8)
            } catch (_: Throwable) {
            }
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

    // --- LRCLIB API ---

    private fun fetchFromLrclib(track: Track): Pair<String?, String?>? {
        val artistQuery = if (track.artist == LibraryManager.UNKNOWN_ARTIST) "" else track.artist
        val encTitle = URLEncoder.encode(track.title, "UTF-8")
        val encArtist = URLEncoder.encode(artistQuery, "UTF-8")
        val dur = track.durationSec.roundToInt().coerceAtLeast(0)

        val getUrl = "https://lrclib.net/api/get?track_name=$encTitle&artist_name=$encArtist&duration=$dur"
        httpGet(getUrl, "PulseDSP/1.0 (https://github.com/shelt33r/PulseDSP)")?.let { body ->
            try {
                val obj = JSONObject(body)
                val synced = obj.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }
                val plain = obj.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" }
                if (synced != null || plain != null) return synced to plain
            } catch (_: Throwable) {
            }
        }

        val q = if (artistQuery.isBlank()) track.title else "$artistQuery ${track.title}"
        val searchUrl = "https://lrclib.net/api/search?q=${URLEncoder.encode(q, "UTF-8")}"
        httpGet(searchUrl, "PulseDSP/1.0 (https://github.com/shelt33r/PulseDSP)")?.let { body ->
            try {
                val arr = JSONArray(body)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val synced = obj.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }
                    if (synced != null) {
                        val plain = obj.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" }
                        return synced to plain
                    }
                }
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val plain = obj.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" }
                    if (plain != null) return null to plain
                }
            } catch (_: Throwable) {
            }
        }
        return null
    }

    // --- Genius Fallback ---

    private fun fetchFromGenius(track: Track): String? {
        val artist = if (track.artist == LibraryManager.UNKNOWN_ARTIST) "" else track.artist
        val q = if (artist.isBlank()) track.title else "$artist ${track.title}"
        val searchUrl = "https://genius.com/api/search/multi?q=${URLEncoder.encode(q, "UTF-8")}"
        val ua = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

        val jsonStr = httpGet(searchUrl, ua) ?: return null
        val songUrl = try {
            val root = JSONObject(jsonStr)
            val sections = root.getJSONObject("response").getJSONArray("sections")
            var found: String? = null
            for (s in 0 until sections.length()) {
                val hits = sections.getJSONObject(s).optJSONArray("hits") ?: continue
                for (h in 0 until hits.length()) {
                    val hit = hits.getJSONObject(h)
                    if (hit.optString("type") == "song") {
                        val url = hit.optJSONObject("result")?.optString("url")
                        if (!url.isNullOrBlank()) {
                            found = url
                            break
                        }
                    }
                }
                if (found != null) break
            }
            found
        } catch (_: Throwable) {
            null
        } ?: return null

        val html = httpGet(songUrl, ua) ?: return null
        return extractLyricsFromGeniusHtml(html)
    }

    private fun extractLyricsFromGeniusHtml(html: String): String? {
        val marker = "data-lyrics-container=\"true\""
        val chunks = mutableListOf<String>()
        var searchStart = 0

        while (true) {
            val markerIdx = html.indexOf(marker, searchStart)
            if (markerIdx < 0) break
            val openTagEnd = html.indexOf('>', markerIdx + marker.length)
            if (openTagEnd < 0) break

            var depth = 1
            var cursor = openTagEnd + 1
            var endIdx = html.length

            while (cursor < html.length && depth > 0) {
                val nextOpen = html.indexOf("<div", cursor)
                val nextClose = html.indexOf("</div>", cursor)
                if (nextClose < 0) break
                if (nextOpen in 0 until nextClose) {
                    depth++
                    cursor = nextOpen + 4
                } else {
                    depth--
                    endIdx = nextClose
                    cursor = nextClose + 6
                }
            }

            val raw = html.substring(openTagEnd + 1, endIdx)
            val cleaned = raw
                .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
                .replace(Regex("<[^>]+>"), "")
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#x27;", "'")
                .replace("&#39;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .trim()
            if (cleaned.isNotEmpty()) {
                chunks.add(cleaned)
            }
            searchStart = cursor
        }

        val joined = chunks.joinToString("\n\n").trim()
        return joined.ifEmpty { null }
    }

    private fun httpGet(urlStr: String, userAgent: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                requestMethod = "GET"
                setRequestProperty("User-Agent", userAgent)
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
