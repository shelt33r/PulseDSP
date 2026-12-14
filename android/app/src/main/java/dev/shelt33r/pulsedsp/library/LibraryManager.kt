package dev.shelt33r.pulsedsp.library

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CancellationException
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
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.coroutineContext

data class ArtistMix(
    val artist: String,
    val tracks: List<Track>,
    val totalPlays: Int
)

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
    val cached: TrackEntity?
)

class LibraryManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val db = PulseDatabase.getInstance(context)
    private val trackDao = db.trackDao()
    private val folderDao = db.folderDao()

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val artworkDir = File(context.cacheDir, "pulsedsp/artwork").apply { mkdirs() }
    private val importedMusicDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir, "PulseDSP").apply { mkdirs() }
    private val artworkMemCache = object : LruCache<String, Bitmap>(120) {}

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

    private var scanJob: Job? = null
    var onFavoriteChanged: ((String, Boolean) -> Unit)? = null

    init {
        scope.launch {
            if (prefs.getInt(KEY_ARTWORK_CACHE_VER, 1) < 2) {
                artworkDir.listFiles()?.forEach { it.delete() }
                trackDao.deleteAll()
                prefs.edit().putInt(KEY_ARTWORK_CACHE_VER, 2).apply()
            }
            _folders.value = folderDao.getAll()
            val cached = trackDao.getAll().map { it.toDomain() }
            _tracks.value = sorted(cached, _sortOrder.value)
            rescan()
        }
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
            rescan()
        }
    }

    fun removeMusicFolder(treeUri: String) {
        scope.launch {
            folderDao.delete(treeUri)
            _folders.value = folderDao.getAll()
            rescan()
        }
    }

    fun cancelScan() {
        scanJob?.cancel()
        scanJob = null
        _isScanning.value = false
        _scanProgress.value = null
    }

    fun rescan() {
        if (scanJob?.isActive == true) return
        scanJob = scope.launch {
            _isScanning.value = true
            _scanProgress.value = ScanProgress(
                isScanning = true,
                processedCount = 0,
                totalCount = 0,
                currentFileName = "",
                stageTitle = "Поиск файлов..."
            )
            try {
                performTwoStageScan()
            } catch (_: CancellationException) {
                _scanProgress.value = null
            } finally {
                _isScanning.value = false
            }
        }
    }

    private suspend fun performTwoStageScan() {
        val existingById = trackDao.getAll().associateBy { it.id }
        val discovered = LinkedHashMap<String, DiscoveredCandidate>()

        // Stage 1: Fast file discovery via DocumentsContract + local folder + MediaStore
        val currentFolders = folderDao.getAll()
        _folders.value = currentFolders
        for (folder in currentFolders) {
            coroutineContext.ensureActive()
            val treeUri = Uri.parse(folder.treeUri)
            val rootDocId = try {
                DocumentsContract.getTreeDocumentId(treeUri)
            } catch (_: Throwable) {
                null
            } ?: continue
            scanSafTreeFast(treeUri, rootDocId, folder.treeUri, existingById, discovered)
        }

        coroutineContext.ensureActive()
        scanLocalDirectoryFast(importedMusicDir, existingById, discovered)

        coroutineContext.ensureActive()
        scanMediaStorePulseDspFolderFast(existingById, discovered)

        val candidates = discovered.values.toList()
        val totalCount = candidates.size

        if (totalCount == 0) {
            trackDao.deleteAll()
            _tracks.value = emptyList()
            _scanProgress.value = ScanProgress(false, 0, 0, "", "Готово: 0 треков")
            delay(1000L)
            _scanProgress.value = null
            return
        }

        // Partition into unchanged (skip MediaMetadataRetriever) and new/modified
        val resultMap = LinkedHashMap<String, TrackEntity>(totalCount)
        val toParse = mutableListOf<DiscoveredCandidate>()

        for (c in candidates) {
            val cached = c.cached
            if (cached != null &&
                cached.modifiedMs > 0L &&
                kotlin.math.abs(cached.modifiedMs - c.modifiedMs) < 1000L &&
                cached.fileSize == c.fileSize
            ) {
                resultMap[c.id] = if (cached.lrcUriString != c.lrcUriString) {
                    cached.copy(lrcUriString = c.lrcUriString)
                } else {
                    cached
                }
            } else {
                toParse.add(c)
                // Quick placeholder so the track list appears immediately
                val ext = c.fileName.substringAfterLast('.', "").uppercase().ifBlank { "PCM" }
                resultMap[c.id] = cached ?: TrackEntity(
                    id = c.id,
                    uriString = c.uri.toString(),
                    parentTreeUri = c.parentTreeUri,
                    fileName = c.fileName,
                    title = c.fileName.substringBeforeLast('.', c.fileName),
                    artist = UNKNOWN_ARTIST,
                    album = UNKNOWN_ALBUM,
                    discNumber = 1,
                    trackNumber = 0,
                    durationSec = 0.0,
                    formatLabel = ext,
                    sampleRateHz = 44100,
                    fileSize = c.fileSize,
                    dateAddedMs = c.dateAddedMs,
                    modifiedMs = -1L, // Mark unparsed so resume/rescan finishes tags if cancelled
                    artworkFileName = null,
                    lrcUriString = c.lrcUriString,
                    isFavorite = false,
                    playCount = 0
                )
            }
        }

        // Batch-upsert initial list & prune deleted tracks so UI updates immediately
        val initialEntities = resultMap.values.toList()
        trackDao.upsertAll(initialEntities)
        trackDao.deleteNotIn(initialEntities.map { it.id })
        _tracks.value = sorted(initialEntities.map { it.toDomain() }, _sortOrder.value)

        // Stage 2: Background metadata & artwork extraction for new/changed files
        val parseTotal = toParse.size
        if (parseTotal > 0) {
            val pendingBatch = mutableListOf<TrackEntity>()
            for ((idx, c) in toParse.withIndex()) {
                coroutineContext.ensureActive()
                val processed = idx + 1
                if (idx == 0 || processed % 5 == 0 || processed == parseTotal) {
                    _scanProgress.value = ScanProgress(
                        isScanning = true,
                        processedCount = processed,
                        totalCount = parseTotal,
                        currentFileName = c.fileName,
                        stageTitle = "Чтение тегов: $processed / $parseTotal"
                    )
                }

                val parsed = extractTrackMetadata(
                    id = c.id,
                    uri = c.uri,
                    parentTreeUri = c.parentTreeUri,
                    lrcUriString = c.lrcUriString,
                    fileName = c.fileName,
                    fileSize = c.fileSize,
                    dateAddedMs = c.dateAddedMs,
                    modifiedMs = c.modifiedMs,
                    isFavorite = c.cached?.isFavorite ?: false,
                    playCount = c.cached?.playCount ?: 0
                )
                resultMap[c.id] = parsed
                pendingBatch.add(parsed)

                if (pendingBatch.size >= 8 || processed == parseTotal) {
                    trackDao.upsertAll(pendingBatch.toList())
                    pendingBatch.clear()
                    _tracks.value = sorted(resultMap.values.map { it.toDomain() }, _sortOrder.value)
                }
            }
        }

        _scanProgress.value = ScanProgress(
            isScanning = false,
            processedCount = totalCount,
            totalCount = totalCount,
            currentFileName = "",
            stageTitle = "Готово: $totalCount треков"
        )
        delay(1000L)
        _scanProgress.value = null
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

                    out[id] = DiscoveredCandidate(
                        id = id,
                        uri = uri,
                        parentTreeUri = null,
                        lrcUriString = cached?.lrcUriString,
                        fileName = fileName,
                        fileSize = size,
                        dateAddedMs = cached?.dateAddedMs ?: addedMs,
                        modifiedMs = modMs,
                        cached = cached
                    )
                }
            }
        } catch (_: SecurityException) {
        } catch (_: Throwable) {
        }
    }

    private fun extractTrackMetadata(
        id: String,
        uri: Uri,
        parentTreeUri: String?,
        lrcUriString: String?,
        fileName: String,
        fileSize: Long,
        dateAddedMs: Long,
        modifiedMs: Long,
        isFavorite: Boolean,
        playCount: Int
    ): TrackEntity {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        var title = fileName.substringBeforeLast('.', fileName)
        var artist = UNKNOWN_ARTIST
        var album = UNKNOWN_ALBUM
        var discNumber = 1
        var trackNumber = 0
        var durationSec = 0.0
        var sampleRateHz = 44100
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

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)
                    ?.toIntOrNull()?.takeIf { it > 0 }?.let { sampleRateHz = it }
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

        // Exact sample rate fallback via MediaExtractor on API 28-30 or if MMR missed it
        if (sampleRateHz == 44100 || durationSec <= 0.0) {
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
            parentTreeUri = parentTreeUri,
            fileName = fileName,
            title = title,
            artist = artist,
            album = album,
            discNumber = discNumber,
            trackNumber = trackNumber,
            durationSec = durationSec,
            formatLabel = formatLabel,
            sampleRateHz = sampleRateHz,
            fileSize = fileSize,
            dateAddedMs = dateAddedMs,
            modifiedMs = modifiedMs,
            artworkFileName = artworkFileName,
            lrcUriString = lrcUriString,
            isFavorite = isFavorite,
            playCount = playCount
        )
    }

    private fun saveCompressedArtwork(data: ByteArray, trackId: String): String? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            var sampleSize = 1
            while ((maxDim / (sampleSize * 2)) >= 600) {
                sampleSize *= 2
            }

            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val bmp = BitmapFactory.decodeByteArray(data, 0, data.size, opts) ?: return null
            val scale = minOf(1f, 600f / maxOf(bmp.width, bmp.height).toFloat())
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

            val hash = trackId.hashCode().toUInt().toString(16)
            val fileName = "art_$hash.jpg"
            val outFile = File(artworkDir, fileName)
            FileOutputStream(outFile).use { fos ->
                finalBmp.compress(Bitmap.CompressFormat.JPEG, 90, fos)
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

    fun artworkBitmap(track: Track?): Bitmap? {
        val name = track?.artworkFileName ?: return null
        artworkMemCache.get(name)?.let { return it }
        val file = File(artworkDir, name)
        if (!file.exists()) return null
        val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return null
        artworkMemCache.put(name, bmp)
        return bmp
    }

    fun clearArtworkCache() {
        artworkMemCache.evictAll()
        scope.launch {
            artworkDir.listFiles()?.forEach { it.delete() }
            trackDao.deleteAll()
            rescan()
        }
    }

    fun favoriteTracks(list: List<Track> = _tracks.value): List<Track> =
        list.filter { it.isFavorite }

    fun recentlyAddedTracks(list: List<Track> = _tracks.value): List<Track> =
        list.sortedByDescending { it.dateAddedMs }.take(12)

    fun dailyMixTracks(list: List<Track> = _tracks.value): List<Track> =
        list.sortedByDescending { it.playCount }.take(25)

    fun topArtistMix(list: List<Track> = _tracks.value): ArtistMix? {
        val artistPlays = mutableMapOf<String, Int>()
        for (track in list) {
            if (track.artist == UNKNOWN_ARTIST) continue
            artistPlays[track.artist] = (artistPlays[track.artist] ?: 0) + maxOf(1, track.playCount)
        }
        val top = artistPlays.maxByOrNull { it.value } ?: return null
        val matching = list.filter { it.artist == top.key }
        val plays = matching.sumOf { it.playCount }
        return ArtistMix(top.key, matching, plays)
    }

    companion object {
        private const val PREFS_NAME = "pulsedsp_library_prefs"
        private const val KEY_SORT_ORDER = "sort_order_v1"
        private const val KEY_ARTWORK_CACHE_VER = "artwork_cache_version"
        const val UNKNOWN_ARTIST = "Неизвестный исполнитель"
        const val UNKNOWN_ALBUM = "Неизвестный альбом"
        val SUPPORTED_EXTENSIONS = setOf("mp3", "flac", "m4a", "aac", "ogg", "opus", "wav", "aiff", "aif", "alac")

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
