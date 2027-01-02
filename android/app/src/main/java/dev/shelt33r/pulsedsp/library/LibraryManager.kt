package dev.shelt33r.pulsedsp.library

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.LruCache
import android.webkit.MimeTypeMap
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.coroutines.coroutineContext

@Immutable
data class ArtistMix(
    val artist: String,
    val tracks: List<Track>,
    val totalPlays: Int,
    val avatarTrack: Track? = null
)

@Immutable
data class ScanProgress(
    val isScanning: Boolean,
    val processedCount: Int,
    val totalCount: Int,
    val currentFileName: String,
    val stageTitle: String
)

private data class DiscoveredCandidate(
    val id: String,
    val uri: Uri,
    val parentTreeUri: String?,
    val lrcUriString: String?,
    val fileName: String,
    val fileSize: Long,
    val dateAddedMs: Long,
    val modifiedMs: Long,
    val cached: TrackEntity?,
    val msTitle: String? = null,
    val msArtist: String? = null,
    val msAlbum: String? = null,
    val msDurationSec: Double = 0.0,
    val msDiscNumber: Int = 1,
    val msTrackNumber: Int = 0,
    val msDataPath: String? = null
)

@Stable
class LibraryManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val db = PulseDatabase.getInstance(context)
    private val trackDao = db.trackDao()
    private val folderDao = db.folderDao()
    val playlistManager = PlaylistManager(db.playlistDao())

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val artworkDir = File(context.cacheDir, "pulsedsp/artwork").apply { mkdirs() }
    private val importedMusicDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir, "PulseDSP").apply { mkdirs() }
    private val maxHeapBytes = Runtime.getRuntime().maxMemory().coerceAtLeast(64L * 1024L * 1024L)
    private val artworkCacheBytes = (maxHeapBytes / 16L)
        .coerceIn(8L * 1024L * 1024L, 24L * 1024L * 1024L).toInt()
    private val thumbnailCacheBytes = (maxHeapBytes / 12L)
        .coerceIn(12L * 1024L * 1024L, 36L * 1024L * 1024L).toInt()
    private val artworkMemCache = object : LruCache<String, Bitmap>(artworkCacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private val thumbnailMemCache = object : LruCache<String, Bitmap>(thumbnailCacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private val backdropSourceCache = object : LruCache<String, Bitmap>(2 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private val artworkJpegCache = object : LruCache<String, ByteArray>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size
    }

    fun clearMemoryCaches() {
        artworkMemCache.evictAll()
        thumbnailMemCache.evictAll()
        backdropSourceCache.evictAll()
        artworkJpegCache.evictAll()
    }

    private val _tracks = MutableStateFlow<List<Track>>(emptyList())
    val tracks: StateFlow<List<Track>> = _tracks.asStateFlow()

    private val _folders = MutableStateFlow<List<MusicFolderEntity>>(emptyList())
    val folders: StateFlow<List<MusicFolderEntity>> = _folders.asStateFlow()

    private val _sortOrder = MutableStateFlow(
        TrackSortOrder.fromRaw(prefs.getString(KEY_SORT_ORDER, TrackSortOrder.TRACK_NUMBER.rawValue))
    )
    val sortOrder: StateFlow<TrackSortOrder> = _sortOrder.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _scanProgress = MutableStateFlow<ScanProgress?>(null)
    val scanProgress: StateFlow<ScanProgress?> = _scanProgress.asStateFlow()

    private val _importBannerMessage = MutableStateFlow<String?>(null)
    val importBannerMessage: StateFlow<String?> = _importBannerMessage.asStateFlow()

    private var scanJob: Job? = null
    private var lastSilentCheckMs: Long = 0L
    private var bannerDismissJob: Job? = null
    private val initJob: Job
    var onFavoriteChanged: ((String, Boolean) -> Unit)? = null

    init {
        initJob = scope.launch {
            if (prefs.getInt(KEY_ARTWORK_CACHE_VER, 1) < 2) {
                artworkDir.listFiles()?.forEach { it.delete() }
                trackDao.deleteAll()
                prefs.edit().putInt(KEY_ARTWORK_CACHE_VER, 2).apply()
            }
            _folders.value = folderDao.getAll()
            val cached = trackDao.getAll().map { it.toDomain() }
            _tracks.value = sorted(cached, _sortOrder.value)
            _albumsVersion.value++
            checkForChangesSilently()
        }
    }

    suspend fun awaitInitialLoad() {
        initJob.join()
    }

    fun setSortOrder(order: TrackSortOrder) {
        _sortOrder.value = order
        prefs.edit().putString(KEY_SORT_ORDER, order.rawValue).apply()
        _tracks.value = sorted(_tracks.value, order)
    }

    fun addMusicFolder(treeUri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        } catch (_: SecurityException) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
            }
        }

        scope.launch {
            val doc = DocumentFile.fromTreeUri(context, treeUri)
            val displayName = doc?.name ?: treeUri.lastPathSegment ?: "Папка с музыкой"
            folderDao.insert(
                MusicFolderEntity(
                    treeUri = treeUri.toString(),
                    displayName = displayName,
                    addedAtMs = System.currentTimeMillis()
                )
            )
            _folders.value = folderDao.getAll()
            rescan(force = true, showProgress = true, userTriggered = true)
        }
    }

    fun removeMusicFolder(treeUri: String) {
        scope.launch {
            folderDao.delete(treeUri)
            _folders.value = folderDao.getAll()
            rescan(force = true, showProgress = true, userTriggered = true)
        }
    }

    fun pauseScanningForBackground() {
        scanJob?.cancel()
        scanJob = null
        _isScanning.value = false
        _scanProgress.value = null
    }

    fun cancelScan() {
        scanJob?.cancel()
        scanJob = null
        _isScanning.value = false
        _scanProgress.value = null
    }

    fun checkForChangesSilently() {
        val now = SystemClock.elapsedRealtime()
        if (scanJob?.isActive == true || (lastSilentCheckMs != 0L && now - lastSilentCheckMs < 30_000L)) return
        lastSilentCheckMs = now
        scope.launch {
            if (scanJob?.isActive == true) return@launch
            val summary = trackDao.getLibrarySummary()
            if (summary.unparsedCount > 0) {
                rescan(force = false, showProgress = true, userTriggered = false)
                return@launch
            }

            val currentFolders = folderDao.getAll()
            _folders.value = currentFolders

            val dbCount = summary.count
            val dbMaxMod = summary.maxModifiedMs ?: 0L

            val (fsCount, fsMaxMod) = computeQuickLibraryFingerprint(currentFolders)
            if (fsCount < 0) {
                // Non-MediaStore SAF provider: fall back to quiet scan only if DB is empty
                if (dbCount == 0 && currentFolders.isNotEmpty()) {
                    rescan(force = false, showProgress = true, userTriggered = false)
                }
                return@launch
            }

            if (fsCount != dbCount || fsMaxMod > dbMaxMod + 1000L) {
                rescan(force = false, showProgress = true, userTriggered = false)
            }
        }
    }

    fun rescan(
        force: Boolean = true,
        showProgress: Boolean = true,
        userTriggered: Boolean = true
    ) {
        if (scanJob?.isActive == true) {
            if (!force) return
            scanJob?.cancel()
        }
        scanJob = scope.launch {
            _isScanning.value = true
            if (showProgress) {
                _scanProgress.value = ScanProgress(
                    isScanning = true,
                    processedCount = 0,
                    totalCount = 0,
                    currentFileName = "",
                    stageTitle = "Поиск файлов..."
                )
            }
            try {
                performTwoStageScan(showProgress = showProgress, userTriggered = userTriggered)
            } catch (_: CancellationException) {
                _scanProgress.value = null
            } finally {
                _isScanning.value = false
            }
        }
    }

    private suspend fun performTwoStageScan(showProgress: Boolean, userTriggered: Boolean) {
        val existingById = trackDao.getAll().associateBy { it.id }
        val discovered = LinkedHashMap<String, DiscoveredCandidate>()

        // Stage 1: Fast file discovery via MediaStore (single SQL query per folder), SAF fallback only if needed
        val currentFolders = folderDao.getAll()
        _folders.value = currentFolders
        for (folder in currentFolders) {
            coroutineContext.ensureActive()
            val mediaStoreHits = scanSafFolderViaMediaStore(folder, existingById, discovered)
            if (mediaStoreHits == 0) {
                val treeUri = Uri.parse(folder.treeUri)
                val rootDocId = try {
                    DocumentsContract.getTreeDocumentId(treeUri)
                } catch (_: Throwable) {
                    null
                }
                if (rootDocId != null) {
                    scanSafTreeFast(treeUri, rootDocId, folder.treeUri, existingById, discovered)
                }
            }
        }

        coroutineContext.ensureActive()
        scanLocalDirectoryFast(importedMusicDir, existingById, discovered)

        coroutineContext.ensureActive()
        scanMediaStorePulseDspFolderFast(existingById, discovered)

        val candidates = discovered.values.toList()
        if (candidates.isEmpty()) {
            trackDao.deleteAll()
            _tracks.value = emptyList()
            _albumsVersion.value++
            if (showProgress && userTriggered) {
                _scanProgress.value = ScanProgress(false, 0, 0, "", "Готово: 0 треков")
                delay(1000L)
            }
            _scanProgress.value = null
            return
        }

        // Partition into unchanged (skip MediaMetadataRetriever) and new/modified
        val resultMap = LinkedHashMap<String, TrackEntity>(candidates.size)
        val toParse = mutableListOf<DiscoveredCandidate>()

        for (c in candidates) {
            val cached = c.cached
            if (cached != null &&
                cached.modifiedMs > 0L &&
                kotlin.math.abs(cached.modifiedMs - c.modifiedMs) < 1000L &&
                cached.fileSize == c.fileSize
            ) {
                resultMap[c.id] = if (cached.lrcUriString != c.lrcUriString && c.lrcUriString != null) {
                    cached.copy(lrcUriString = c.lrcUriString)
                } else {
                    cached
                }
            } else {
                toParse.add(c)
                // Quick placeholder populated from MediaStore metadata so list appears immediately in 1-2s
                val ext = c.fileName.substringAfterLast('.', "").uppercase().ifBlank { "PCM" }
                resultMap[c.id] = cached ?: TrackEntity(
                    id = c.id,
                    uriString = c.uri.toString(),
                    parentTreeUri = c.parentTreeUri,
                    fileName = c.fileName,
                    title = c.msTitle?.takeIf { it.isNotBlank() } ?: c.fileName.substringBeforeLast('.', c.fileName),
                    artist = c.msArtist?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: UNKNOWN_ARTIST,
                    album = UNKNOWN_ALBUM,
                    discNumber = c.msDiscNumber,
                    trackNumber = c.msTrackNumber,
                    durationSec = c.msDurationSec,
                    formatLabel = ext,
                    sampleRateHz = 44100,
                    fileSize = c.fileSize,
                    dateAddedMs = c.dateAddedMs,
                    modifiedMs = -1L, // Mark unparsed so Stage 2 / resume finishes ID3 + artwork
                    artworkFileName = null,
                    lrcUriString = c.lrcUriString,
                    isFavorite = false,
                    playCount = 0
                )
            }
        }

        // Batch-upsert initial list & prune deleted tracks (chunked to stay well under SQLite 999 bind limit)
        val initialEntities = resultMap.values.toList()
        val insertedCount = initialEntities.size
        trackDao.upsertAll(initialEntities)
        val activeIdsSet = initialEntities.mapTo(HashSet(insertedCount)) { it.id }
        val staleIds = existingById.keys.filter { it !in activeIdsSet }
        for (chunk in staleIds.chunked(400)) {
            trackDao.deleteByIds(chunk)
        }
        _tracks.value = sorted(initialEntities.map { it.toDomain() }, _sortOrder.value)
        _albumsVersion.value++

        // Stage 2: Background ID3 metadata & artwork extraction for new/changed files
        val parseTotal = toParse.size
        if (parseTotal > 0) {
            val pendingBatch = mutableListOf<TrackEntity>()
            for ((idx, c) in toParse.withIndex()) {
                coroutineContext.ensureActive()
                val processed = idx + 1
                if (showProgress && (idx == 0 || processed % 5 == 0 || processed == parseTotal)) {
                    _scanProgress.value = ScanProgress(
                        isScanning = true,
                        processedCount = processed,
                        totalCount = parseTotal,
                        currentFileName = c.fileName,
                        stageTitle = "Чтение тегов: $processed / $parseTotal"
                    )
                }

                val parsed = extractTrackMetadata(
                    candidate = c,
                    isFavorite = c.cached?.isFavorite ?: false,
                    playCount = c.cached?.playCount ?: 0
                )
                resultMap[c.id] = parsed
                pendingBatch.add(parsed)

                if (pendingBatch.size >= 60 || processed == parseTotal) {
                    trackDao.upsertAll(pendingBatch.toList())
                    pendingBatch.clear()
                    _tracks.value = sorted(resultMap.values.map { it.toDomain() }, _sortOrder.value)
                    if (processed == parseTotal) {
                        _albumsVersion.value++
                    }
                }
            }
        }

        if (showProgress && (insertedCount > 0 || userTriggered)) {
            _scanProgress.value = ScanProgress(
                isScanning = false,
                processedCount = insertedCount,
                totalCount = insertedCount,
                currentFileName = "",
                stageTitle = "Готово: $insertedCount треков"
            )
            delay(1000L)
        }
        _scanProgress.value = null
    }

    private fun parseTreeDocId(treeUriStr: String): Pair<String, String>? {
        val treeUri = Uri.parse(treeUriStr)
        val docId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (_: Throwable) {
            return null
        } ?: return null
        val colonIdx = docId.indexOf(':')
        if (colonIdx < 0) return null
        val volumeId = docId.substring(0, colonIdx)
        val relPath = docId.substring(colonIdx + 1).trim('/')
        return volumeId to relPath
    }

    private fun computeQuickLibraryFingerprint(folders: List<MusicFolderEntity>): Pair<Int, Long> {
        var totalCount = 0
        var maxModMs = 0L

        // Local app folder
        fun walkLocal(dir: File) {
            val files = dir.listFiles() ?: return
            for (f in files) {
                if (f.isDirectory) walkLocal(f)
                else if (f.isFile && f.extension.lowercase() in SUPPORTED_EXTENSIONS) {
                    totalCount++
                    if (f.lastModified() > maxModMs) maxModMs = f.lastModified()
                }
            }
        }
        walkLocal(importedMusicDir)

        // MediaStore Music/PulseDSP
        val pulseStats = queryMediaStoreFolderStats("primary", "Music/PulseDSP")
        if (pulseStats != null) {
            totalCount += pulseStats.first
            if (pulseStats.second > maxModMs) maxModMs = pulseStats.second
        }

        for (folder in folders) {
            val parsed = parseTreeDocId(folder.treeUri) ?: return -1 to 0L
            val stats = queryMediaStoreFolderStats(parsed.first, parsed.second)
            if (stats == null || stats.first == 0) {
                // Folder may only be accessible via SAF (e.g. .nomedia or custom provider)
                return -1 to 0L
            }
            totalCount += stats.first
            if (stats.second > maxModMs) maxModMs = stats.second
        }
        return totalCount to maxModMs
    }

    private fun queryMediaStoreFolderStats(volumeId: String, relPrefix: String): Pair<Int, Long>? {
        val selParts = mutableListOf<String>()
        val selArgs = mutableListOf<String>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val volName = if (volumeId.equals("primary", ignoreCase = true)) {
                MediaStore.VOLUME_EXTERNAL_PRIMARY
            } else {
                volumeId.lowercase(Locale.ROOT)
            }
            selParts.add("${MediaStore.Audio.Media.VOLUME_NAME} = ?")
            selArgs.add(volName)
            if (relPrefix.isNotEmpty()) {
                selParts.add("(${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ? OR ${MediaStore.Audio.Media.RELATIVE_PATH} = ?)")
                selArgs.add("$relPrefix/%")
                selArgs.add("$relPrefix/")
            }
        } else {
            val base = if (volumeId.equals("primary", ignoreCase = true)) {
                Environment.getExternalStorageDirectory().absolutePath
            } else {
                "/storage/$volumeId"
            }
            val fullPrefix = if (relPrefix.isNotEmpty()) "$base/$relPrefix/" else "$base/"
            selParts.add("${MediaStore.Audio.Media.DATA} LIKE ?")
            selArgs.add("$fullPrefix%")
        }

        val projection = arrayOf(
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DATE_MODIFIED
        )

        var count = 0
        var maxModMs = 0L
        return try {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selParts.joinToString(" AND "),
                selArgs.toTypedArray(),
                null
            )?.use { cursor ->
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val modCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameCol) ?: continue
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (ext !in SUPPORTED_EXTENSIONS) continue
                    count++
                    val modMs = cursor.getLong(modCol) * 1000L
                    if (modMs > maxModMs) maxModMs = modMs
                }
            }
            count to maxModMs
        } catch (_: Throwable) {
            null
        }
    }

    private fun scanSafFolderViaMediaStore(
        folder: MusicFolderEntity,
        existingById: Map<String, TrackEntity>,
        out: MutableMap<String, DiscoveredCandidate>
    ): Int {
        val parsed = parseTreeDocId(folder.treeUri) ?: return 0
        val (volumeId, relPrefix) = parsed
        val selParts = mutableListOf<String>()
        val selArgs = mutableListOf<String>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val volName = if (volumeId.equals("primary", ignoreCase = true)) {
                MediaStore.VOLUME_EXTERNAL_PRIMARY
            } else {
                volumeId.lowercase(Locale.ROOT)
            }
            selParts.add("${MediaStore.Audio.Media.VOLUME_NAME} = ?")
            selArgs.add(volName)
            if (relPrefix.isNotEmpty()) {
                selParts.add("(${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ? OR ${MediaStore.Audio.Media.RELATIVE_PATH} = ?)")
                selArgs.add("$relPrefix/%")
                selArgs.add("$relPrefix/")
            }
        } else {
            val base = if (volumeId.equals("primary", ignoreCase = true)) {
                Environment.getExternalStorageDirectory().absolutePath
            } else {
                "/storage/$volumeId"
            }
            val fullPrefix = if (relPrefix.isNotEmpty()) "$base/$relPrefix/" else "$base/"
            selParts.add("${MediaStore.Audio.Media.DATA} LIKE ?")
            selArgs.add("$fullPrefix%")
        }

        val projectionList = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.TRACK,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.DATE_MODIFIED,
            MediaStore.Audio.Media.DATA
        )

        var addedCount = 0
        try {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projectionList.toTypedArray(),
                selParts.joinToString(" AND "),
                selArgs.toTypedArray(),
                null
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val titleCol = cursor.getColumnIndex(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM)
                val trackCol = cursor.getColumnIndex(MediaStore.Audio.Media.TRACK)
                val durCol = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val addedCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                val modCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
                val dataCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)

                while (cursor.moveToNext()) {
                    val mediaId = cursor.getLong(idCol)
                    val fileName = cursor.getString(nameCol) ?: continue
                    val ext = fileName.substringAfterLast('.', "").lowercase()
                    if (ext !in SUPPORTED_EXTENSIONS) continue

                    val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, mediaId)
                    val id = uri.toString()
                    val size = cursor.getLong(sizeCol)
                    val addedMs = cursor.getLong(addedCol) * 1000L
                    val modMs = cursor.getLong(modCol) * 1000L
                    val cached = existingById[id]

                    val msTitle = if (titleCol >= 0) cursor.getString(titleCol) else null
                    val msArtist = if (artistCol >= 0) cursor.getString(artistCol) else null
                    val msAlbum = if (albumCol >= 0) cursor.getString(albumCol) else null
                    val rawTrack = if (trackCol >= 0 && !cursor.isNull(trackCol)) cursor.getInt(trackCol) else 0
                    val discNum = if (rawTrack >= 1000) (rawTrack / 1000).coerceAtLeast(1) else 1
                    val trackNum = if (rawTrack >= 1000) rawTrack % 1000 else rawTrack.coerceAtLeast(0)
                    val durMs = if (durCol >= 0 && !cursor.isNull(durCol)) cursor.getLong(durCol) else 0L
                    val dataPath = if (dataCol >= 0) cursor.getString(dataCol) else null

                    var lrcUri = cached?.lrcUriString
                    if (lrcUri == null && !dataPath.isNullOrBlank()) {
                        val audioFile = File(dataPath)
                        val baseName = audioFile.nameWithoutExtension
                        val parent = audioFile.parentFile
                        if (parent != null) {
                            val lrcFile = File(parent, "$baseName.lrc")
                            val txtFile = File(parent, "$baseName.txt")
                            if (lrcFile.exists() && lrcFile.isFile) {
                                lrcUri = Uri.fromFile(lrcFile).toString()
                            } else if (txtFile.exists() && txtFile.isFile) {
                                lrcUri = Uri.fromFile(txtFile).toString()
                            }
                        }
                    }

                    out[id] = DiscoveredCandidate(
                        id = id,
                        uri = uri,
                        parentTreeUri = folder.treeUri,
                        lrcUriString = lrcUri,
                        fileName = fileName,
                        fileSize = size,
                        dateAddedMs = cached?.dateAddedMs ?: addedMs,
                        modifiedMs = modMs,
                        cached = cached,
                        msTitle = msTitle,
                        msArtist = msArtist,
                        msAlbum = msAlbum,
                        msDurationSec = durMs / 1000.0,
                        msDiscNumber = discNum,
                        msTrackNumber = trackNum,
                        msDataPath = dataPath
                    )
                    addedCount++
                }
            }
        } catch (_: SecurityException) {
            return 0
        } catch (_: Throwable) {
            return 0
        }
        return addedCount
    }

    private suspend fun scanSafTreeFast(
        treeUri: Uri,
        parentDocId: String,
        treeUriStr: String,
        existingById: Map<String, TrackEntity>,
        out: MutableMap<String, DiscoveredCandidate>
    ) {
        coroutineContext.ensureActive()
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        val subDirs = mutableListOf<String>()
        val audioRows = mutableListOf<Triple<Uri, String, Pair<Long, Long>>>()
        val siblingLyrics = HashMap<String, String>()

        try {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                while (cursor.moveToNext()) {
                    val docId = cursor.getString(idCol) ?: continue
                    val name = cursor.getString(nameCol) ?: continue
                    val mime = cursor.getString(mimeCol) ?: ""

                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        subDirs.add(docId)
                        continue
                    }

                    val ext = name.substringAfterLast('.', "").lowercase()
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    if (ext == "lrc") {
                        siblingLyrics[name.substringBeforeLast('.').lowercase()] = docUri.toString()
                    } else if (ext == "txt") {
                        siblingLyrics.putIfAbsent(name.substringBeforeLast('.').lowercase(), docUri.toString())
                    } else if (ext in SUPPORTED_EXTENSIONS) {
                        val size = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol) else 0L
                        val modMs = if (modCol >= 0 && !cursor.isNull(modCol)) cursor.getLong(modCol) else 0L
                        audioRows.add(Triple(docUri, name, size to modMs))
                    }
                }
            }
        } catch (_: Throwable) {
            return
        }

        for ((docUri, name, meta) in audioRows) {
            val id = docUri.toString()
            val (size, modMs) = meta
            val cached = existingById[id]
            val lrcUri = siblingLyrics[name.substringBeforeLast('.').lowercase()]
            out[id] = DiscoveredCandidate(
                id = id,
                uri = docUri,
                parentTreeUri = treeUriStr,
                lrcUriString = lrcUri,
                fileName = name,
                fileSize = size,
                dateAddedMs = cached?.dateAddedMs ?: if (modMs > 0) modMs else System.currentTimeMillis(),
                modifiedMs = modMs,
                cached = cached
            )
        }

        for (subDocId in subDirs) {
            scanSafTreeFast(treeUri, subDocId, treeUriStr, existingById, out)
        }
    }

    private fun scanLocalDirectoryFast(
        dir: File,
        existingById: Map<String, TrackEntity>,
        out: MutableMap<String, DiscoveredCandidate>
    ) {
        val files = dir.listFiles() ?: return
        val siblingLyrics = HashMap<String, String>()
        for (f in files) {
            if (!f.isFile) continue
            val ext = f.extension.lowercase()
            if (ext == "lrc") {
                siblingLyrics[f.nameWithoutExtension.lowercase()] = Uri.fromFile(f).toString()
            } else if (ext == "txt") {
                siblingLyrics.putIfAbsent(f.nameWithoutExtension.lowercase(), Uri.fromFile(f).toString())
            }
        }

        for (file in files) {
            if (file.isDirectory) {
                scanLocalDirectoryFast(file, existingById, out)
            } else if (file.isFile) {
                val ext = file.extension.lowercase()
                if (ext !in SUPPORTED_EXTENSIONS) continue
                val uri = Uri.fromFile(file)
                val id = uri.toString()
                val modMs = file.lastModified()
                val size = file.length()
                val cached = existingById[id]
                val lrcUri = siblingLyrics[file.nameWithoutExtension.lowercase()]
                out[id] = DiscoveredCandidate(
                    id = id,
                    uri = uri,
                    parentTreeUri = null,
                    lrcUriString = lrcUri,
                    fileName = file.name,
                    fileSize = size,
                    dateAddedMs = cached?.dateAddedMs ?: modMs,
                    modifiedMs = modMs,
                    cached = cached
                )
            }
        }
    }

    private fun scanMediaStorePulseDspFolderFast(
        existingById: Map<String, TrackEntity>,
        out: MutableMap<String, DiscoveredCandidate>
    ) {
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.TRACK,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.DATE_MODIFIED,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Audio.Media.RELATIVE_PATH
            } else {
                MediaStore.Audio.Media.DATA
            }
        )

        val selection: String
        val selectionArgs: Array<String>
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            selection = "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?"
            selectionArgs = arrayOf("%Music/PulseDSP%")
        } else {
            selection = "${MediaStore.Audio.Media.DATA} LIKE ?"
            selectionArgs = arrayOf("%/Music/PulseDSP/%")
        }

        try {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                null
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val titleCol = cursor.getColumnIndex(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM)
                val trackCol = cursor.getColumnIndex(MediaStore.Audio.Media.TRACK)
                val durCol = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val addedCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                val modCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)

                while (cursor.moveToNext()) {
                    val mediaId = cursor.getLong(idCol)
                    val fileName = cursor.getString(nameCol) ?: continue
                    val ext = fileName.substringAfterLast('.', "").lowercase()
                    if (ext !in SUPPORTED_EXTENSIONS) continue

                    val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, mediaId)
                    val id = uri.toString()
                    if (out.containsKey(id)) continue

                    val size = cursor.getLong(sizeCol)
                    val addedMs = cursor.getLong(addedCol) * 1000L
                    val modMs = cursor.getLong(modCol) * 1000L
                    val cached = existingById[id]
                    val rawTrack = if (trackCol >= 0 && !cursor.isNull(trackCol)) cursor.getInt(trackCol) else 0
                    val discNum = if (rawTrack >= 1000) (rawTrack / 1000).coerceAtLeast(1) else 1
                    val trackNum = if (rawTrack >= 1000) rawTrack % 1000 else rawTrack.coerceAtLeast(0)
                    val durMs = if (durCol >= 0 && !cursor.isNull(durCol)) cursor.getLong(durCol) else 0L

                    out[id] = DiscoveredCandidate(
                        id = id,
                        uri = uri,
                        parentTreeUri = null,
                        lrcUriString = cached?.lrcUriString,
                        fileName = fileName,
                        fileSize = size,
                        dateAddedMs = cached?.dateAddedMs ?: addedMs,
                        modifiedMs = modMs,
                        cached = cached,
                        msTitle = if (titleCol >= 0) cursor.getString(titleCol) else null,
                        msArtist = if (artistCol >= 0) cursor.getString(artistCol) else null,
                        msAlbum = if (albumCol >= 0) cursor.getString(albumCol) else null,
                        msDurationSec = durMs / 1000.0,
                        msDiscNumber = discNum,
                        msTrackNumber = trackNum
                    )
                }
            }
        } catch (_: SecurityException) {
        } catch (_: Throwable) {
        }
    }

    private fun extractTrackMetadata(
        candidate: DiscoveredCandidate,
        isFavorite: Boolean,
        playCount: Int
    ): TrackEntity {
        val id = candidate.id
        val uri = candidate.uri
        val fileName = candidate.fileName
        val ext = fileName.substringAfterLast('.', "").lowercase()
        var title = candidate.msTitle?.takeIf { it.isNotBlank() } ?: fileName.substringBeforeLast('.', fileName)
        var artist = candidate.msArtist?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: UNKNOWN_ARTIST
        // Do not blindly inherit MediaStore's album field: Android falls back to the parent folder name
        // (e.g. "Telegram", "Download", "Music") when the audio file has no embedded album tag.
        var album = UNKNOWN_ALBUM
        var discNumber = candidate.msDiscNumber.coerceAtLeast(1)
        var trackNumber = candidate.msTrackNumber.coerceAtLeast(0)
        var durationSec = candidate.msDurationSec
        var sampleRateHz = 44100
        var sampleRateResolved = false
        var bitrateKbps = 0
        var artworkFileName: String? = null

        val mmr = MediaMetadataRetriever()
        try {
            if (uri.scheme == "content") {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    mmr.setDataSource(pfd.fileDescriptor)
                } ?: mmr.setDataSource(context, uri)
            } else {
                mmr.setDataSource(context, uri)
            }

            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() }?.let { title = it.trim() }
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.takeIf { it.isNotBlank() }?.let { artist = it.trim() }
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                ?.takeIf { it.isNotBlank() }?.let { album = it.trim() }

            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
                ?.substringBefore('/')?.trim()?.toIntOrNull()?.let { trackNumber = it }
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)
                ?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 }?.let { discNumber = it }

            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.let { durationSec = it / 1000.0 }

            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                ?.toLongOrNull()?.takeIf { it > 0L }?.let { bitrateKbps = ((it + 500L) / 1000L).toInt() }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)
                    ?.toIntOrNull()?.takeIf { it > 0 }?.let {
                        sampleRateHz = it
                        sampleRateResolved = true
                    }
            }

            mmr.embeddedPicture?.let { bytes ->
                artworkFileName = saveCompressedArtwork(bytes, id)
            }
        } catch (_: Throwable) {
        } finally {
            try {
                mmr.release()
            } catch (_: Throwable) {
            }
        }

        // Exact sample rate / bitrate fallback via MediaExtractor on API 28-30 or if MMR missed it
        if (!sampleRateResolved || durationSec <= 0.0 || bitrateKbps <= 0) {
            val extractor = MediaExtractor()
            try {
                if (uri.scheme == "content") {
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        extractor.setDataSource(pfd.fileDescriptor)
                    } ?: extractor.setDataSource(context, uri, null)
                } else {
                    extractor.setDataSource(context, uri, null)
                }
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("audio/")) {
                        if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            val sr = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            if (sr > 0) sampleRateHz = sr
                        }
                        if (durationSec <= 0.0 && fmt.containsKey(MediaFormat.KEY_DURATION)) {
                            durationSec = fmt.getLong(MediaFormat.KEY_DURATION) / 1_000_000.0
                        }
                        if (bitrateKbps <= 0 && fmt.containsKey(MediaFormat.KEY_BIT_RATE)) {
                            val br = fmt.getInteger(MediaFormat.KEY_BIT_RATE)
                            if (br > 0) bitrateKbps = (br + 500) / 1000
                        }
                        break
                    }
                }
            } catch (_: Throwable) {
            } finally {
                try {
                    extractor.release()
                } catch (_: Throwable) {
                }
            }
        }

        if (ext == "flac" && trackNumber == 0) {
            val flac = EmbeddedTagReader.readFlacVorbisTags(context, uri)
            if (flac.trackNumber > 0) trackNumber = flac.trackNumber
            if (flac.discNumber > 0) discNumber = flac.discNumber
        }

        val formatLabel = if (ext.isBlank()) "PCM" else ext.uppercase()

        return TrackEntity(
            id = id,
            uriString = uri.toString(),
            parentTreeUri = candidate.parentTreeUri,
            fileName = fileName,
            title = title,
            artist = artist,
            album = album,
            discNumber = discNumber,
            trackNumber = trackNumber,
            durationSec = durationSec,
            formatLabel = formatLabel,
            sampleRateHz = sampleRateHz,
            bitrateKbps = bitrateKbps,
            fileSize = candidate.fileSize,
            dateAddedMs = candidate.dateAddedMs,
            modifiedMs = candidate.modifiedMs,
            artworkFileName = artworkFileName,
            lrcUriString = candidate.lrcUriString,
            isFavorite = isFavorite,
            playCount = playCount
        )
    }

    private fun stableArtworkHash(input: String): String {
        var hash = -0x340d631b7bdddcdbL // FNV-1a 64-bit offset basis (0xcbf29ce484222325)
        for (b in input.toByteArray(Charsets.UTF_8)) {
            hash = hash xor (b.toLong() and 0xffL)
            hash *= 0x100000001b3L
        }
        return hash.toULong().toString(16).padStart(16, '0')
    }

    private fun saveCompressedArtwork(data: ByteArray, trackId: String): String? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            val targetMax = 800
            var sampleSize = 1
            while ((maxDim / (sampleSize * 2)) >= targetMax) {
                sampleSize *= 2
            }

            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeByteArray(data, 0, data.size, opts) ?: return null
            val scale = minOf(1f, targetMax.toFloat() / maxOf(bmp.width, bmp.height).toFloat())
            val finalBmp = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    bmp,
                    (bmp.width * scale).toInt().coerceAtLeast(1),
                    (bmp.height * scale).toInt().coerceAtLeast(1),
                    true
                ).also { bmp.recycle() }
            } else {
                bmp
            }

            val hash = stableArtworkHash(trackId)
            val fileName = "art_$hash.jpg"
            val outFile = File(artworkDir, fileName)
            FileOutputStream(outFile).use { fos ->
                finalBmp.compress(Bitmap.CompressFormat.JPEG, 92, fos)
            }
            finalBmp.recycle()
            fileName
        } catch (_: Throwable) {
            null
        }
    }

    fun importFileToAppLibrary(uri: Uri, onAudioImported: ((Track) -> Unit)? = null) {
        scope.launch {
            val name = resolveDisplayName(uri) ?: "imported_${System.currentTimeMillis()}.mp3"
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext !in SUPPORTED_EXTENSIONS) return@launch

            val destFile = File(importedMusicDir, name)
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(destFile).use { output ->
                        input.copyTo(output)
                    }
                }
            } catch (_: Throwable) {
                return@launch
            }

            rescan()
            if (onAudioImported != null) {
                val targetId = Uri.fromFile(destFile).toString()
                val found = _tracks.value.firstOrNull { it.id == targetId }
                if (found != null) {
                    onAudioImported(found)
                }
            }
        }
    }

    fun importIncomingUris(
        uris: List<Uri>,
        action: String?,
        isEnglish: Boolean,
        activeTrack: Track?,
        onAutoPlaySingle: (Track, List<Track>) -> Unit,
        onImportLrc: suspend (Uri, String?, List<Track>, Track?) -> Int
    ) {
        if (uris.isEmpty()) return

        scope.launch {
            val audioCandidates = mutableListOf<Pair<Uri, String>>()
            val lrcCandidates = mutableListOf<Pair<Uri, String>>()

            for (uri in uris) {
                val scheme = uri.scheme?.lowercase(Locale.ROOT)
                if (scheme in listOf("http", "https", "ftp", "sftp")) continue

                val rawName = resolveDisplayName(uri)
                    ?.replace('/', '_')
                    ?.replace('\\', '_')
                    ?.takeIf { it.isNotBlank() }
                val mime = try { context.contentResolver.getType(uri) } catch (_: Throwable) { null }
                val extFromName = rawName?.substringAfterLast('.', "")?.lowercase(Locale.ROOT) ?: ""
                val resolvedExt = when {
                    extFromName == "lrc" -> "lrc"
                    extFromName in SUPPORTED_EXTENSIONS -> extFromName
                    rawName == null && uri.lastPathSegment?.endsWith(".lrc", ignoreCase = true) == true -> "lrc"
                    else -> extensionForMime(mime)?.takeIf { it in SUPPORTED_EXTENSIONS }
                } ?: continue

                val effectiveName = if (rawName != null && rawName.contains('.')) {
                    rawName
                } else {
                    val stem = rawName ?: "imported_${System.currentTimeMillis()}"
                    "$stem.$resolvedExt"
                }

                if (resolvedExt == "lrc") {
                    lrcCandidates.add(uri to effectiveName)
                } else {
                    audioCandidates.add(uri to effectiveName)
                }
            }

            if (audioCandidates.isEmpty() && lrcCandidates.isEmpty()) return@launch

            val batchUsedNames = mutableSetOf<String>()
            val existingMediaStoreNames = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                queryExistingPulseDspNamesApi29()
            } else {
                emptySet()
            }

            val importedEntities = mutableListOf<TrackEntity>()
            for ((srcUri, displayName) in audioCandidates) {
                val ext = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                val rawMime = try { context.contentResolver.getType(srcUri) } catch (_: Throwable) { null }
                val candidate = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    saveAudioToMediaStoreApi29(
                        srcUri = srcUri,
                        originalName = displayName,
                        ext = ext,
                        rawMime = rawMime,
                        existingNames = existingMediaStoreNames,
                        batchUsedNames = batchUsedNames
                    )
                } else {
                    saveAudioToPublicMusicApi28(
                        srcUri = srcUri,
                        originalName = displayName,
                        ext = ext,
                        rawMime = rawMime,
                        batchUsedNames = batchUsedNames
                    )
                } ?: continue

                val entity = extractTrackMetadata(
                    candidate = candidate,
                    isFavorite = false,
                    playCount = 0
                )
                importedEntities.add(entity)
            }

            // Targeted Room upsert & in-memory merge without full SAF directory rescan
            initJob.join()
            val importedTracks = importedEntities.map { it.toDomain() }
            if (importedEntities.isNotEmpty()) {
                trackDao.upsertAll(importedEntities)
                withContext(Dispatchers.Main.immediate) {
                    val mergedById = _tracks.value.associateByTo(LinkedHashMap()) { it.id }
                    for (t in importedTracks) {
                        mergedById[t.id] = t
                    }
                    _tracks.value = sorted(mergedById.values.toList(), _sortOrder.value)
                    _albumsVersion.value++
                }
            }

            // Apply incoming .lrc files against current library tracks (including just-imported tracks)
            var updatedLrcMatches = 0
            val currentTracksSnapshot = _tracks.value
            for ((lrcUri, lrcName) in lrcCandidates) {
                updatedLrcMatches += onImportLrc(lrcUri, lrcName, currentTracksSnapshot, activeTrack)
            }

            val isSingleAutoPlayAction =
                (action == Intent.ACTION_VIEW || action == Intent.ACTION_SEND) &&
                importedTracks.size == 1 &&
                lrcCandidates.isEmpty()

            if (isSingleAutoPlayAction) {
                val track = importedTracks.first()
                withContext(Dispatchers.Main) {
                    onAutoPlaySingle(track, _tracks.value.ifEmpty { listOf(track) })
                }
            } else {
                val msg = when {
                    importedTracks.isNotEmpty() && lrcCandidates.isNotEmpty() -> {
                        if (isEnglish) {
                            "Added ${importedTracks.size} tracks, ${lrcCandidates.size} lyrics"
                        } else {
                            "Добавлено треков: ${importedTracks.size}, текстов .lrc: ${lrcCandidates.size}"
                        }
                    }
                    importedTracks.isNotEmpty() -> {
                        if (isEnglish) {
                            "Added to library: ${importedTracks.size}"
                        } else {
                            "Добавлено треков: ${importedTracks.size}"
                        }
                    }
                    lrcCandidates.isNotEmpty() && updatedLrcMatches > 0 -> {
                        if (isEnglish) {
                            "Updated .lrc lyrics ($updatedLrcMatches)"
                        } else {
                            "Обновлён текст .lrc ($updatedLrcMatches)"
                        }
                    }
                    lrcCandidates.isNotEmpty() -> {
                        if (isEnglish) {
                            "No matching track for .lrc"
                        } else {
                            "Подходящий трек для .lrc не найден"
                        }
                    }
                    else -> null
                }
                if (msg != null) {
                    showImportBanner(msg)
                }
            }
        }
    }

    private fun showImportBanner(message: String) {
        bannerDismissJob?.cancel()
        _importBannerMessage.value = message
        bannerDismissJob = scope.launch {
            delay(2800L)
            _importBannerMessage.value = null
        }
    }

    private fun computeUniqueName(
        originalName: String,
        existingNamesLower: Set<String>,
        batchUsedLower: MutableSet<String>
    ): String {
        val clean = originalName.ifBlank { "Track.mp3" }
        val dot = clean.lastIndexOf('.')
        val stem = if (dot > 0) clean.substring(0, dot) else clean
        val ext = if (dot > 0) clean.substring(dot) else ""

        var candidate = clean
        var index = 2
        while (
            candidate.lowercase(Locale.ROOT) in existingNamesLower ||
            candidate.lowercase(Locale.ROOT) in batchUsedLower
        ) {
            candidate = "$stem ($index)$ext"
            index++
        }
        batchUsedLower.add(candidate.lowercase(Locale.ROOT))
        return candidate
    }

    private fun queryExistingPulseDspNamesApi29(): Set<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptySet()
        val names = HashSet<String>()
        val projection = arrayOf(MediaStore.Audio.Media.DISPLAY_NAME)
        val selection = "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?"
        val args = arrayOf("${Environment.DIRECTORY_MUSIC}/PulseDSP%")
        try {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                args,
                null
            )?.use { cursor ->
                val nameCol = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                if (nameCol >= 0) {
                    while (cursor.moveToNext()) {
                        cursor.getString(nameCol)?.let { names.add(it.lowercase(Locale.ROOT)) }
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return names
    }

    private fun saveAudioToMediaStoreApi29(
        srcUri: Uri,
        originalName: String,
        ext: String,
        rawMime: String?,
        existingNames: Set<String>,
        batchUsedNames: MutableSet<String>
    ): DiscoveredCandidate? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val uniqueName = computeUniqueName(originalName, existingNames, batchUsedNames)
        val mime = mimeForExtension(ext, rawMime)
        val relativePath = "${Environment.DIRECTORY_MUSIC}/PulseDSP"

        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, uniqueName)
            put(MediaStore.Audio.Media.MIME_TYPE, mime)
            put(MediaStore.Audio.Media.RELATIVE_PATH, relativePath)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }

        val resolver = context.contentResolver
        val insertedUri = try {
            resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
        } catch (_: Throwable) {
            null
        } ?: return null

        var bytesWritten = 0L
        val copied = try {
            resolver.openInputStream(srcUri)?.use { input ->
                resolver.openOutputStream(insertedUri, "w")?.use { output ->
                    bytesWritten = input.copyTo(output)
                    true
                } ?: false
            } ?: false
        } catch (_: Throwable) {
            false
        }

        if (!copied) {
            try {
                resolver.delete(insertedUri, null, null)
            } catch (_: Throwable) {
            }
            return null
        }

        try {
            val finishValues = ContentValues().apply {
                put(MediaStore.Audio.Media.IS_PENDING, 0)
            }
            resolver.update(insertedUri, finishValues, null, null)
        } catch (_: Throwable) {
        }

        val nowMs = System.currentTimeMillis()
        var actualSize = bytesWritten
        try {
            resolver.query(insertedUri, arrayOf(MediaStore.Audio.Media.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val s = c.getLong(0)
                    if (s > 0L) actualSize = s
                }
            }
        } catch (_: Throwable) {
        }

        return DiscoveredCandidate(
            id = insertedUri.toString(),
            uri = insertedUri,
            parentTreeUri = null,
            lrcUriString = null,
            fileName = uniqueName,
            fileSize = actualSize,
            dateAddedMs = nowMs,
            modifiedMs = nowMs,
            cached = null
        )
    }

    @Suppress("DEPRECATION")
    private suspend fun saveAudioToPublicMusicApi28(
        srcUri: Uri,
        originalName: String,
        ext: String,
        rawMime: String?,
        batchUsedNames: MutableSet<String>
    ): DiscoveredCandidate? {
        val publicDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
            "PulseDSP"
        )
        val usePublic = try {
            if (!publicDir.exists()) publicDir.mkdirs()
            publicDir.exists() && publicDir.canWrite()
        } catch (_: Throwable) {
            false
        }

        val targetDir = if (usePublic) publicDir else importedMusicDir.apply { mkdirs() }
        val existingLower = targetDir.listFiles()
            ?.map { it.name.lowercase(Locale.ROOT) }
            ?.toSet()
            ?: emptySet()
        val uniqueName = computeUniqueName(originalName, existingLower, batchUsedNames)
        val destFile = File(targetDir, uniqueName)

        val copied = try {
            context.contentResolver.openInputStream(srcUri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
                true
            } ?: false
        } catch (_: Throwable) {
            false
        }

        if (!copied || !destFile.exists()) {
            destFile.delete()
            return null
        }

        var resolvedUri: Uri = Uri.fromFile(destFile)
        if (usePublic) {
            val deferred = CompletableDeferred<Uri?>()
            MediaScannerConnection.scanFile(
                context,
                arrayOf(destFile.absolutePath),
                arrayOf(mimeForExtension(ext, rawMime))
            ) { _, uri ->
                deferred.complete(uri)
            }
            val scanned = withTimeoutOrNull(1500L) { deferred.await() }
            if (scanned != null) {
                resolvedUri = scanned
            }
        }

        val nowMs = System.currentTimeMillis()
        return DiscoveredCandidate(
            id = resolvedUri.toString(),
            uri = resolvedUri,
            parentTreeUri = null,
            lrcUriString = null,
            fileName = uniqueName,
            fileSize = destFile.length(),
            dateAddedMs = nowMs,
            modifiedMs = destFile.lastModified().takeIf { it > 0L } ?: nowMs,
            cached = null
        )
    }

    private fun mimeForExtension(ext: String, fallbackMime: String?): String {
        val mapped = when (ext.lowercase(Locale.ROOT)) {
            "mp3" -> "audio/mpeg"
            "flac" -> "audio/flac"
            "m4a", "alac" -> "audio/mp4"
            "aac" -> "audio/aac"
            "wav" -> "audio/wav"
            "aiff", "aif" -> "audio/x-aiff"
            "ogg" -> "audio/ogg"
            "opus" -> "audio/opus"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        }
        if (!mapped.isNullOrBlank()) return mapped
        return fallbackMime?.takeIf { it.startsWith("audio/") } ?: "audio/*"
    }

    private fun extensionForMime(mime: String?): String? {
        if (mime.isNullOrBlank()) return null
        return when (mime.lowercase(Locale.ROOT)) {
            "audio/mpeg", "audio/mp3" -> "mp3"
            "audio/flac", "audio/x-flac" -> "flac"
            "audio/mp4", "audio/m4a", "audio/x-m4a" -> "m4a"
            "audio/aac", "audio/aacp" -> "aac"
            "audio/wav", "audio/x-wav", "audio/wave" -> "wav"
            "audio/aiff", "audio/x-aiff" -> "aiff"
            "audio/ogg", "application/ogg" -> "ogg"
            "audio/opus" -> "opus"
            else -> MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.lowercase(Locale.ROOT)
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun toggleFavorite(track: Track) {
        val next = !track.isFavorite
        _tracks.value = _tracks.value.map {
            if (it.id == track.id) it.copy(isFavorite = next) else it
        }
        onFavoriteChanged?.invoke(track.id, next)
        scope.launch {
            trackDao.setFavorite(track.id, next)
        }
    }

    fun recordPlay(track: Track) {
        _tracks.value = _tracks.value.map {
            if (it.id == track.id) it.copy(playCount = it.playCount + 1) else it
        }
        scope.launch {
            trackDao.incrementPlayCount(track.id)
        }
    }

    fun cachedThumbnail(artworkFileName: String?, targetSizePx: Int = DEFAULT_THUMBNAIL_PX): Bitmap? {
        val name = artworkFileName ?: return null
        val bucket = normalizeSizeBucket(targetSizePx)
        return thumbnailMemCache.get("${name}_$bucket") ?: artworkMemCache.get(name)
    }

    fun cachedArtwork(artworkFileName: String?): Bitmap? =
        artworkFileName?.let { artworkMemCache.get(it) }

    /**
     * Loads a crisp RGB_565 thumbnail sized for cards/lists/mini-player (half RAM/GPU vs ARGB_8888;
     * BitmapFactory preserves alpha automatically if a source PNG has transparency).
     * Uses normalized size buckets so similar UI elements share cached bitmaps.
     */
    suspend fun loadSizedArtwork(artworkFileName: String?, targetSizePx: Int): Bitmap? {
        val name = artworkFileName ?: return null
        val bucket = normalizeSizeBucket(targetSizePx)
        val cacheKey = "${name}_$bucket"
        thumbnailMemCache.get(cacheKey)?.let { return it }
        artworkMemCache.get(name)?.let { return it }
        return withContext(Dispatchers.IO) {
            thumbnailMemCache.get(cacheKey)?.let { return@withContext it }
            artworkMemCache.get(name)?.let { return@withContext it }
            val file = File(artworkDir, name)
            if (!file.exists()) return@withContext null
            val bmp = decodeBitmapCapped(file, bucket, Bitmap.Config.RGB_565) ?: return@withContext null
            bmp.prepareToDraw()
            thumbnailMemCache.put(cacheKey, bmp)
            bmp
        }
    }

    suspend fun loadThumbnail128(artworkFileName: String?): Bitmap? =
        loadSizedArtwork(artworkFileName, DEFAULT_THUMBNAIL_PX)

    /**
     * Low-resolution bitmap strictly for generating static blurred backdrops (never for foreground covers).
     */
    suspend fun loadBackdropSource(artworkFileName: String?): Bitmap? {
        val name = artworkFileName ?: return null
        backdropSourceCache.get(name)?.let { return it }
        return withContext(Dispatchers.IO) {
            backdropSourceCache.get(name)?.let { return@withContext it }
            val file = File(artworkDir, name)
            if (!file.exists()) return@withContext null
            val bmp = decodeBitmapCapped(file, 160, Bitmap.Config.RGB_565) ?: return@withContext null
            backdropSourceCache.put(name, bmp)
            bmp
        }
    }

    private fun decodeBitmapCapped(file: File, maxSizePx: Int, config: Bitmap.Config): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        if (maxDim <= 0) return null
        var sampleSize = 1
        while ((maxDim / (sampleSize * 2)) >= maxSizePx) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = config
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val decodedMax = maxOf(decoded.width, decoded.height)
        return if (decodedMax > maxSizePx) {
            val scale = maxSizePx.toFloat() / decodedMax.toFloat()
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1),
                true
            ).also { decoded.recycle() }
        } else {
            decoded
        }
    }

    // Single shared crisp bucket (360 px) so every card, collage, avatar, and mini-player
    // reuses the exact same decoded & GPU-prepared bitmap instead of re-decoding 3x while scrolling.
    private fun normalizeSizeBucket(targetSizePx: Int): Int = DEFAULT_THUMBNAIL_PX

    suspend fun loadFullArtwork(artworkFileName: String?): Bitmap? {
        val name = artworkFileName ?: return null
        artworkMemCache.get(name)?.let { return it }
        return withContext(Dispatchers.IO) {
            artworkMemCache.get(name)?.let { return@withContext it }
            val file = File(artworkDir, name)
            if (!file.exists()) return@withContext null
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return@withContext null
            bmp.prepareToDraw()
            artworkMemCache.put(name, bmp)
            bmp
        }
    }

    fun artworkBitmap(track: Track?): Bitmap? {
        val name = track?.artworkFileName ?: return null
        artworkMemCache.get(name)?.let { return it }
        val file = File(artworkDir, name)
        if (!file.exists()) return null
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        bmp.prepareToDraw()
        artworkMemCache.put(name, bmp)
        return bmp
    }

    fun artworkJpegBytes(track: Track?): ByteArray? {
        val name = track?.artworkFileName ?: return null
        artworkJpegCache.get(name)?.let { return it }
        val lower = name.lowercase()
        val file = File(artworkDir, name)
        if (file.exists() && (lower.endsWith(".jpg") || lower.endsWith(".jpeg"))) {
            try {
                val raw = file.readBytes()
                if (raw.isNotEmpty()) {
                    artworkJpegCache.put(name, raw)
                    return raw
                }
            } catch (_: Throwable) {
            }
        }
        val bmp = artworkBitmap(track) ?: return null
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
        val bytes = out.toByteArray()
        artworkJpegCache.put(name, bytes)
        return bytes
    }

    fun clearArtworkCache() {
        artworkMemCache.evictAll()
        thumbnailMemCache.evictAll()
        backdropSourceCache.evictAll()
        artworkJpegCache.evictAll()
        scope.launch {
            artworkDir.listFiles()?.forEach { it.delete() }
            trackDao.deleteAll()
            rescan(force = true, showProgress = true, userTriggered = true)
        }
    }

    fun favoriteTracks(list: List<Track> = _tracks.value): List<Track> =
        list.filter { it.isFavorite }

    fun tracksForFolder(treeUri: String?, list: List<Track> = _tracks.value): List<Track> =
        list.filter { it.parentTreeUri == treeUri }

    @Immutable
    data class AlbumGroup(
        val id: String,              // Normalized lowercase album key
        val title: String,           // Preserved readable original album title
        val artistDisplay: String?,  // Single shared artist name, null if multiple artists or none
        val tracks: List<Track>,     // Sorted by discNumber -> trackNumber (0 last) -> title -> fileName
        val coverTrack: Track?       // First track with artworkFileName, else first track
    )

    private val _albumsVersion = MutableStateFlow(0)
    val albumsVersion: StateFlow<Int> = _albumsVersion.asStateFlow()

    @Volatile
    private var cachedAlbumsVersion: Int = -1
    @Volatile
    private var cachedAlbumsResult: List<AlbumGroup> = emptyList()
    @Volatile
    private var cachedAlbumsByKey: Map<String, AlbumGroup> = emptyMap()

    /**
     * Groups tracks with a valid (signed) album name case-insensitively by album title.
     * Excludes tracks without an album name and single-track albums (singles, size < 2).
     * Cached by [_albumsVersion] so favorite toggles, play counts, sort changes, and playback ticks
     * never trigger a rebuild.
     */
    fun albumGroups(list: List<Track> = _tracks.value): List<AlbumGroup> {
        val useCache = (list === _tracks.value)
        if (useCache) {
            val currentVersion = _albumsVersion.value
            if (currentVersion == cachedAlbumsVersion) return cachedAlbumsResult
            val result = buildAlbumGroups(list)
            cachedAlbumsVersion = currentVersion
            cachedAlbumsResult = result
            cachedAlbumsByKey = result.associateBy { it.id }
            return result
        }
        return buildAlbumGroups(list)
    }

    fun albumGroup(key: String, list: List<Track> = _tracks.value): AlbumGroup? {
        val normalized = key.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return null
        albumGroups(list)
        return cachedAlbumsByKey[normalized]
    }

    fun tracksForArtist(rawArtist: String, list: List<Track> = _tracks.value): List<Track> {
        val targetKey = normalizedArtistKey(rawArtist) ?: return emptyList()
        return list.filter { normalizedArtistKey(it.artist) == targetKey }
    }

    fun recentlyAddedTracks(list: List<Track> = _tracks.value): List<Track> =
        list.sortedByDescending { it.dateAddedMs }.take(12)

    fun dailyMixTracks(list: List<Track> = _tracks.value): List<Track> {
        val played = list.filter { it.playCount > 0 }
        if (played.size < 3) return emptyList()
        return played.sortedByDescending { it.playCount }.take(15)
    }

    fun randomMixTracks(
        list: List<Track> = _tracks.value,
        excludeIds: Set<String> = emptySet(),
        maxTracks: Int = 15
    ): List<Track> {
        if (list.isEmpty()) return emptyList()
        val preferred = list.filter { it.id !in excludeIds }
        val pool = if (preferred.size >= minOf(6, list.size)) preferred else list
        return pool.shuffled().take(maxTracks)
    }

    private val _homeMixRevision = MutableStateFlow(0)
    val homeMixRevision: StateFlow<Int> = _homeMixRevision.asStateFlow()

    @Volatile
    private var cachedTopArtistMixSession: ArtistMix? = null
    @Volatile
    private var cachedFreshMixSession: List<Track> = emptyList()
    @Volatile
    private var cachedForgottenMixSession: List<Track> = emptyList()
    @Volatile
    private var cachedQuickStartSession: List<Track> = emptyList()
    @Volatile
    private var cachedMixTrackCount: Int = -1

    fun ensureHomeMixes(list: List<Track>) {
        if (list.isEmpty()) return
        if (cachedMixTrackCount == -1 || (cachedFreshMixSession.isEmpty() && list.isNotEmpty())) {
            refreshHomeMixes(list)
        }
    }

    fun refreshQuickStartTracks(list: List<Track> = _tracks.value) {
        if (list.isEmpty()) return
        cachedQuickStartSession = list.shuffled().take(8)
        _homeMixRevision.value++
    }

    fun refreshHomeMixes(list: List<Track> = _tracks.value) {
        if (list.isEmpty()) return
        val dailyIds = dailyMixTracks(list).mapTo(HashSet()) { it.id }
        cachedTopArtistMixSession = topArtistMix(list)
        cachedFreshMixSession = randomMixTracks(list, maxTracks = 15)
        cachedForgottenMixSession = forgottenTracks(list, excludeIds = dailyIds, maxTracks = 15)
        if (cachedQuickStartSession.isEmpty()) {
            cachedQuickStartSession = list.shuffled().take(8)
        }
        cachedMixTrackCount = list.size
        _homeMixRevision.value++
    }

    fun sessionQuickStartTracks(list: List<Track>): List<Track> {
        ensureHomeMixes(list)
        return cachedQuickStartSession
    }

    fun sessionTopArtistMix(list: List<Track>): ArtistMix? {
        ensureHomeMixes(list)
        return cachedTopArtistMixSession
    }

    fun sessionFreshMix(list: List<Track>): List<Track> {
        ensureHomeMixes(list)
        return cachedFreshMixSession
    }

    fun sessionForgottenMix(list: List<Track>): List<Track> {
        ensureHomeMixes(list)
        if (list.count { it.playCount > 0 } < 5) return emptyList()
        if (cachedForgottenMixSession.isEmpty()) {
            val dailyIds = dailyMixTracks(list).mapTo(HashSet()) { it.id }
            cachedForgottenMixSession = forgottenTracks(list, excludeIds = dailyIds, maxTracks = 15)
        }
        return cachedForgottenMixSession
    }

    fun forgottenTracks(
        list: List<Track> = _tracks.value,
        excludeIds: Set<String> = emptySet(),
        maxTracks: Int = 15
    ): List<Track> {
        if (list.isEmpty()) return emptyList()
        val playedCount = list.count { it.playCount > 0 }
        if (playedCount < 5) return emptyList()
        val filtered = list.filter { it.id !in excludeIds }
        val base = if (filtered.size >= minOf(6, list.size)) filtered else list
        val sorted = base.sortedWith(compareBy<Track> { it.playCount }.thenBy { it.dateAddedMs })
        return sorted.take(25).shuffled().take(maxTracks)
    }

    fun topArtistsList(list: List<Track> = _tracks.value, maxCount: Int = 12): List<ArtistMix> {
        if (list.isEmpty()) return emptyList()
        val byArtist = list
            .filter { it.artist != UNKNOWN_ARTIST && it.artist.isNotBlank() }
            .groupBy { it.artist }
        if (byArtist.isEmpty()) return emptyList()

        return byArtist.entries
            .map { (artist, artistTracks) ->
                val totalPlays = artistTracks.sumOf { it.playCount }
                val score = artistTracks.sumOf { maxOf(1, it.playCount) }
                // Avatar uses the artist's most-played track (with artwork preferred on tie)
                val avatar = artistTracks
                    .sortedWith(
                        compareByDescending<Track> { it.playCount }
                            .thenByDescending { it.artworkFileName != null }
                    )
                    .firstOrNull()
                Pair(score, ArtistMix(artist, artistTracks, totalPlays, avatar))
            }
            .sortedWith(
                compareByDescending<Pair<Int, ArtistMix>> { it.first }
                    .thenByDescending { it.second.tracks.size }
            )
            .take(maxCount)
            .map { it.second }
    }

    fun topArtistMix(list: List<Track> = _tracks.value): ArtistMix? {
        val grouped = list
            .filter { it.artist != UNKNOWN_ARTIST && it.artist.isNotBlank() }
            .groupBy { it.artist }
        if (grouped.isEmpty()) return null

        val eligible = grouped.filterValues { it.size >= 5 }
        val pool = if (eligible.isNotEmpty()) eligible else grouped
        val (artist, artistTracks) = pool.entries.random()
        val totalPlays = artistTracks.sumOf { it.playCount }
        val avatar = artistTracks.maxByOrNull { (it.playCount * 2) + if (it.artworkFileName != null) 1 else 0 }
        return ArtistMix(
            artist = artist,
            tracks = artistTracks.shuffled().take(15),
            totalPlays = totalPlays,
            avatarTrack = avatar
        )
    }

    companion object {
        private const val PREFS_NAME = "pulsedsp_library_prefs"
        private const val KEY_SORT_ORDER = "sort_order_v1"
        private const val KEY_ARTWORK_CACHE_VER = "artwork_cache_version"
        private const val DEFAULT_THUMBNAIL_PX = 256
        const val UNKNOWN_ARTIST = "Неизвестный исполнитель"
        const val UNKNOWN_ALBUM = "Неизвестный альбом"
        val SUPPORTED_EXTENSIONS = setOf("mp3", "flac", "m4a", "aac", "ogg", "opus", "wav", "aiff", "aif", "alac")

        private val IGNORED_ALBUM_NAMES = setOf(
            "неизвестный альбом",
            "unknown album",
            "<unknown>",
            "telegram",
            "telegram audio",
            "telegram files",
            "whatsapp audio",
            "whatsapp",
            "download",
            "downloads",
            "music",
            "recordings",
            "voice recorder",
            "pulsedsp"
        )

        fun validAlbumName(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val lower = trimmed.lowercase(Locale.ROOT)
            if (lower in IGNORED_ALBUM_NAMES) {
                return null
            }
            return trimmed
        }

        fun validArtistName(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val lower = trimmed.lowercase(Locale.ROOT)
            if (lower == "неизвестный исполнитель" || lower == "unknown artist" || lower == "<unknown>") {
                return null
            }
            return trimmed
        }

        fun normalizedAlbumKey(raw: String): String? =
            validAlbumName(raw)?.lowercase(Locale.ROOT)

        fun normalizedArtistKey(raw: String): String? =
            validArtistName(raw)?.lowercase(Locale.ROOT)

        private val artistSplitRegex = Regex(
            """\s*(?:,|;|/|&|\bfeat\.?|\bft\.?|\bfeaturing\b|×)\s*""",
            RegexOption.IGNORE_CASE
        )

        fun splitArtistNames(raw: String): List<String> {
            val valid = validArtistName(raw) ?: return emptyList()
            return valid.split(artistSplitRegex)
                .mapNotNull { validArtistName(it) }
                .distinctBy { it.lowercase(Locale.ROOT) }
        }

        fun buildAlbumGroups(list: List<Track>): List<AlbumGroup> {
            if (list.isEmpty()) return emptyList()

            val buckets = LinkedHashMap<String, Pair<String, MutableList<Track>>>()
            for (track in list) {
                val albumTitle = validAlbumName(track.album) ?: continue
                val key = albumTitle.lowercase(Locale.ROOT)
                val existing = buckets[key]
                if (existing == null) {
                    buckets[key] = albumTitle to mutableListOf(track)
                } else {
                    existing.second.add(track)
                }
            }

            return buckets.entries
                .mapNotNull { (key, pair) ->
                    if (pair.second.size < 2) return@mapNotNull null
                    val sortedTracks = sortedForAlbum(pair.second)
                    val artistBuckets = LinkedHashMap<String, Pair<String, Int>>()
                    for (track in sortedTracks) {
                        for (name in splitArtistNames(track.artist)) {
                            val k = name.lowercase(Locale.ROOT)
                            val existing = artistBuckets[k]
                            if (existing == null) {
                                artistBuckets[k] = name to 1
                            } else {
                                artistBuckets[k] = existing.first to (existing.second + 1)
                            }
                        }
                    }
                    val topArtists = artistBuckets.values
                        .sortedByDescending { it.second }
                        .take(2)
                        .map { it.first }
                    val artistDisplay = topArtists.takeIf { it.isNotEmpty() }?.joinToString(", ")
                    val coverTrack = sortedTracks.firstOrNull { it.artworkFileName != null } ?: sortedTracks.firstOrNull()
                    AlbumGroup(
                        id = key,
                        title = pair.first,
                        artistDisplay = artistDisplay,
                        tracks = sortedTracks,
                        coverTrack = coverTrack
                    )
                }
                .sortedWith { lhs, rhs -> NaturalStringComparator.compare(lhs.title, rhs.title) }
        }

        fun sortedForAlbum(list: List<Track>): List<Track> =
            list.sortedWith { lhs, rhs ->
                if (lhs.discNumber != rhs.discNumber) {
                    return@sortedWith lhs.discNumber.compareTo(rhs.discNumber)
                }
                if (lhs.trackNumber != rhs.trackNumber) {
                    if (lhs.trackNumber == 0) return@sortedWith 1
                    if (rhs.trackNumber == 0) return@sortedWith -1
                    return@sortedWith lhs.trackNumber.compareTo(rhs.trackNumber)
                }
                val titleCmp = NaturalStringComparator.compare(lhs.title, rhs.title)
                if (titleCmp != 0) return@sortedWith titleCmp
                NaturalStringComparator.compare(lhs.fileName, rhs.fileName)
            }

        fun sorted(list: List<Track>, order: TrackSortOrder): List<Track> {
            return when (order) {
                TrackSortOrder.TRACK_NUMBER -> list.sortedWith { lhs, rhs ->
                    if (lhs.discNumber != rhs.discNumber) {
                        return@sortedWith lhs.discNumber.compareTo(rhs.discNumber)
                    }
                    if (lhs.trackNumber != rhs.trackNumber) {
                        if (lhs.trackNumber == 0) return@sortedWith 1
                        if (rhs.trackNumber == 0) return@sortedWith -1
                        return@sortedWith lhs.trackNumber.compareTo(rhs.trackNumber)
                    }
                    NaturalStringComparator.compare(lhs.fileName, rhs.fileName)
                }
                TrackSortOrder.DATE_ADDED -> list.sortedByDescending { it.dateAddedMs }
                TrackSortOrder.TITLE -> list.sortedWith { a, b ->
                    NaturalStringComparator.compare(a.title, b.title)
                }
                TrackSortOrder.ARTIST -> list.sortedWith { a, b ->
                    val cmp = NaturalStringComparator.compare(a.artist, b.artist)
                    if (cmp != 0) cmp else NaturalStringComparator.compare(a.title, b.title)
                }
                TrackSortOrder.FILE_SIZE -> list.sortedByDescending { it.fileSize }
            }
        }
    }
}
