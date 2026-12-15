package dev.shelt33r.pulsedsp.lyrics

import android.content.Context
import android.net.Uri
import android.util.Base64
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
import kotlin.math.roundToInt

class LyricsManager(
    private val context: Context,
    private val playbackController: PlaybackController,
    private val uiPreferences: UiPreferencesManager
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
        val kugouOn = uiPreferences.lyricsOnlineKugou.value
        val anyOnlineEnabled = lrclibOn || neteaseOn || kugouOn
        val allowNetwork = anyOnlineEnabled && (isForeground || forceNetworkRetry)

        activeJob = scope.launch {
            val resolved = withContext(Dispatchers.IO) {
                resolveLyrics(track, forceNetworkRetry, allowNetwork, lrclibOn, neteaseOn, kugouOn)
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
        useNetease: Boolean,
        useKugou: Boolean
    ): LyricsState {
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

        // Step 4: KuGou fallback (opt-in)
        if (useKugou) {
            val kugouRaw = fetchFromKuGou(track)
            if (!kugouRaw.isNullOrBlank()) {
                val parsed = parseLrcWithCoreDSP(kugouRaw)
                return if (parsed.any { it.timeMs != null }) {
                    saveSiblingOrCache(track, "lrc", kugouRaw)
                    LyricsState.Synced(parsed)
                } else {
                    saveSiblingOrCache(track, "txt", kugouRaw)
                    LyricsState.Plain(kugouRaw)
                }
            }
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

    private fun fetchFromLrclib(track: Track): Pair<String?, String?>? {
        val artistQuery = if (isUnknownArtist(track.artist)) "" else track.artist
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
        searchLrclib(q)?.let { return it }

        val cleanTitle = cleanedSearchTitle(track.title)
        val cleanQuery = if (artistQuery.isBlank()) cleanTitle else "$artistQuery $cleanTitle"
        if (cleanQuery != q) {
            searchLrclib(cleanQuery)?.let { return it }
        }
        return null
    }

    private fun searchLrclib(query: String): Pair<String?, String?>? {
        val searchUrl = "https://lrclib.net/api/search?q=${URLEncoder.encode(query, "UTF-8")}"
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

    // --- NetEase Cloud Music Fallback ---

    private fun fetchFromNetEase(track: Track): String? {
        val artistQuery = if (isUnknownArtist(track.artist)) "" else track.artist.trim()
        val titleQuery = cleanedSearchTitle(track.title)
        val keyword = if (artistQuery.isEmpty()) titleQuery else "$artistQuery $titleQuery"
        if (keyword.isBlank()) return null

        val ua = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
        val headers = mapOf("Referer" to "https://music.163.com/")
        val searchUrl = "https://music.163.com/api/search/get?s=${URLEncoder.encode(keyword, "UTF-8")}&type=1&limit=5"
        val searchJson = httpGet(searchUrl, ua, headers) ?: return null

        val targetMs = (track.durationSec * 1000.0).roundToInt().toLong()
        val songId = try {
            val songs = JSONObject(searchJson).optJSONObject("result")?.optJSONArray("songs") ?: return null
            if (songs.length() == 0) return null
            var bestId: Long = songs.getJSONObject(0).optLong("id", 0L)
            if (targetMs > 1000L) {
                for (i in 0 until songs.length()) {
                    val sObj = songs.getJSONObject(i)
                    val dur = sObj.optLong("duration", 0L)
                    if (dur > 0L && kotlin.math.abs(dur - targetMs) <= 10_000L) {
                        bestId = sObj.optLong("id", bestId)
                        break
                    }
                }
            }
            bestId.takeIf { it > 0L }
        } catch (_: Throwable) {
            null
        } ?: return null

        val lyrUrl = "https://music.163.com/api/song/lyric?os=pc&id=$songId&lv=-1&kv=-1&tv=-1"
        val lyrJson = httpGet(lyrUrl, ua, headers) ?: return null

        return try {
            val raw = JSONObject(lyrJson).optJSONObject("lrc")?.optString("lyric")
            if (raw.isNullOrBlank() || raw == "null") {
                null
            } else {
                val normalized = raw
                    .replace("\r\n", "\n")
                    .replace("\r", "\n")
                    .trim()
                if (normalized.isEmpty() || normalized.contains("纯音乐，请欣赏")) null else normalized
            }
        } catch (_: Throwable) {
            null
        }
    }

    // --- KuGou Fallback ---

    private fun fetchFromKuGou(track: Track): String? {
        val artistQuery = if (isUnknownArtist(track.artist)) "" else track.artist.trim()
        val titleQuery = track.title.trim()
        val keyword = if (artistQuery.isEmpty()) titleQuery else "$artistQuery $titleQuery"
        if (keyword.isBlank()) return null

        val ua = "PulseDSP/1.0 (https://github.com/shelt33r/PulseDSP)"
        val durMs = (track.durationSec * 1000.0).roundToInt()
        val durParam = if (durMs > 1000) "&duration=$durMs" else ""
        val searchUrl = "https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=${URLEncoder.encode(keyword, "UTF-8")}$durParam"
        val searchJson = httpGet(searchUrl, ua) ?: return null

        val candidate = try {
            val root = JSONObject(searchJson)
            val candidates = root.optJSONArray("candidates") ?: return null
            var found: Pair<String, String>? = null
            for (i in 0 until candidates.length()) {
                val item = candidates.optJSONObject(i) ?: continue
                val id = item.optString("id").takeIf { it.isNotBlank() && it != "null" }
                    ?: item.optLong("id", 0L).takeIf { it > 0L }?.toString()
                val key = item.optString("accesskey").takeIf { it.isNotBlank() && it != "null" }
                if (id != null && key != null) {
                    found = id to key
                    break
                }
            }
            found
        } catch (_: Throwable) {
            null
        } ?: return null

        val dlUrl = "https://lyrics.kugou.com/download?ver=1&client=pc&id=${URLEncoder.encode(candidate.first, "UTF-8")}&accesskey=${URLEncoder.encode(candidate.second, "UTF-8")}&fmt=lrc&charset=utf8"
        val dlJson = httpGet(dlUrl, ua) ?: return null

        return try {
            val b64 = JSONObject(dlJson).optString("content")
            if (b64.isBlank() || b64 == "null") {
                null
            } else {
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                String(bytes, Charsets.UTF_8)
                    .replace("\r\n", "\n")
                    .replace("\r", "\n")
                    .trim()
                    .takeIf { it.isNotEmpty() }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun httpGet(
        urlStr: String,
        userAgent: String,
        extraHeaders: Map<String, String> = emptyMap()
    ): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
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
