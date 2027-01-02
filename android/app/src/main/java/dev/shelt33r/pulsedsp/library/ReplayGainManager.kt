package dev.shelt33r.pulsedsp.library

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Process
import dev.shelt33r.pulsedsp.audio.DSPSettings
import dev.shelt33r.pulsedsp.audio.NativeAudioEngine
import dev.shelt33r.pulsedsp.audio.ReplayGainMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.pow

data class ReplayGainScanProgress(
    val processedCount: Int,
    val totalCount: Int,
    val currentFileName: String
)

class ReplayGainManager(
    private val context: Context,
    private val dao: ReplayGainDao,
    private val engine: NativeAudioEngine
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var scanJob: Job? = null

    private val _records = MutableStateFlow<Map<String, ReplayGainEntity>>(emptyMap())
    val records: StateFlow<Map<String, ReplayGainEntity>> = _records.asStateFlow()

    private val _scanProgress = MutableStateFlow<ReplayGainScanProgress?>(null)
    val scanProgress: StateFlow<ReplayGainScanProgress?> = _scanProgress.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _scannedCount = MutableStateFlow(0)
    val scannedCount: StateFlow<Int> = _scannedCount.asStateFlow()

    init {
        scope.launch {
            val all = dao.getAll()
            _records.value = all.associateBy { it.trackId }
            _scannedCount.value = all.size
        }
    }

    companion object {
        const val TARGET_LUFS = -14f
        // Standard ReplayGain tags (and R128 tags converted in EmbeddedTagReader) are referenced to -18 LUFS.
        const val TAG_REFERENCE_OFFSET_DB = TARGET_LUFS - (-18f)
    }

    fun computeGainDbForTrack(track: Track?, settings: DSPSettings): Float {
        if (track == null || settings.replayGainMode == ReplayGainMode.OFF) {
            return 0f
        }
        val rec = _records.value[track.id] ?: return 0f
        if (rec.fileSize != track.fileSize || rec.modifiedMs != track.modifiedMs) {
            return 0f
        }
        val preamp = settings.replayGainPreampDb
        return when (settings.replayGainMode) {
            ReplayGainMode.OFF -> 0f
            ReplayGainMode.TRACK -> {
                rec.trackGainTagDb?.let { (it + TAG_REFERENCE_OFFSET_DB + preamp).coerceIn(-24f, 24f) }
                    ?: rec.trackLufs?.let { lufs ->
                        (engine.loudnessComputeGainDb(lufs, rec.trackPeak ?: 0f, TARGET_LUFS, 0f) + preamp)
                            .coerceIn(-24f, 24f)
                    }
                    ?: 0f
            }
            ReplayGainMode.ALBUM -> {
                rec.albumGainTagDb?.let { (it + TAG_REFERENCE_OFFSET_DB + preamp).coerceIn(-24f, 24f) }
                    ?: rec.albumLufs?.let { lufs ->
                        (engine.loudnessComputeGainDb(lufs, rec.albumPeak ?: rec.trackPeak ?: 0f, TARGET_LUFS, 0f) + preamp)
                            .coerceIn(-24f, 24f)
                    }
                    ?: rec.trackGainTagDb?.let { (it + TAG_REFERENCE_OFFSET_DB + preamp).coerceIn(-24f, 24f) }
                    ?: rec.trackLufs?.let { lufs ->
                        (engine.loudnessComputeGainDb(lufs, rec.trackPeak ?: 0f, TARGET_LUFS, 0f) + preamp)
                            .coerceIn(-24f, 24f)
                    }
                    ?: 0f
            }
        }
    }

    fun startScan(tracks: List<Track>) {
        if (_isScanning.value || tracks.isEmpty()) return
        scanJob?.cancel()
        scanJob = scope.launch {
            _isScanning.value = true
            val existing = dao.getAll().associateByTo(HashMap()) { it.trackId }
            val stateMutex = Mutex()
            val pendingBatch = ArrayList<ReplayGainEntity>(16)

            try {
                val pending = tracks.filter { t ->
                    val rec = existing[t.id]
                    rec == null || rec.fileSize != t.fileSize || rec.modifiedMs != t.modifiedMs
                }

                val total = pending.size
                if (total > 0) {
                    // Use parallel workers (leave 2 cores for UI & playback) without THREAD_PRIORITY_BACKGROUND,
                    // which throttles Android cgroup CPU share and pins decoders to slow E-cores.
                    val workers = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(3, 6)
                    val semaphore = Semaphore(workers)
                    val processed = AtomicInteger(0)

                    coroutineScope {
                        pending.map { track ->
                            async(Dispatchers.IO) {
                                semaphore.withPermit {
                                    currentCoroutineContext().ensureActive()
                                    try {
                                        Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT)
                                    } catch (_: Throwable) {
                                    }

                                    val uri = Uri.parse(track.uriString)
                                    val ext = track.fileName.substringAfterLast('.', "").lowercase()
                                    val tags = EmbeddedTagReader.readReplayGainTags(context, uri, ext)
                                    val albumKey = LibraryManager.normalizedAlbumKey(track.album)

                                    val entity = if (tags.hasAnyGain) {
                                        ReplayGainEntity(
                                            trackId = track.id,
                                            fileSize = track.fileSize,
                                            modifiedMs = track.modifiedMs,
                                            trackLufs = null,
                                            trackPeak = tags.trackPeak,
                                            trackGainTagDb = tags.trackGainDb,
                                            albumGainTagDb = tags.albumGainDb,
                                            albumKey = albumKey
                                        )
                                    } else {
                                        val measured = measureTrackLoudness(uri, ext)
                                        if (measured != null) {
                                            ReplayGainEntity(
                                                trackId = track.id,
                                                fileSize = track.fileSize,
                                                modifiedMs = track.modifiedMs,
                                                trackLufs = measured.first,
                                                trackPeak = measured.second,
                                                albumKey = albumKey
                                            )
                                        } else {
                                            ReplayGainEntity(
                                                trackId = track.id,
                                                fileSize = track.fileSize,
                                                modifiedMs = track.modifiedMs,
                                                albumKey = albumKey
                                            )
                                        }
                                    }

                                    val done = processed.incrementAndGet()
                                    var flushBatch: List<ReplayGainEntity>? = null
                                    var newCount = 0
                                    stateMutex.withLock {
                                        existing[track.id] = entity
                                        pendingBatch.add(entity)
                                        newCount = existing.size
                                        if (pendingBatch.size >= 12 || done == total) {
                                            flushBatch = ArrayList(pendingBatch)
                                            pendingBatch.clear()
                                        }
                                    }
                                    if (flushBatch != null) {
                                        dao.upsertAll(flushBatch!!)
                                        if (done % 60 < 12 || done == total) {
                                            _records.value = stateMutex.withLock { existing.toMap() }
                                        }
                                    }
                                    if (done == 1 || done % 4 == 0 || done == total) {
                                        _scannedCount.value = newCount
                                        _scanProgress.value = ReplayGainScanProgress(
                                            processedCount = done,
                                            totalCount = total,
                                            currentFileName = track.fileName
                                        )
                                    }
                                }
                            }
                        }.awaitAll()
                    }
                }

                // Recompute energy-averaged album loudness across grouped tracks
                val byAlbum = existing.values
                    .filter { !it.albumKey.isNullOrBlank() && it.trackLufs != null && it.trackLufs > -99f }
                    .groupBy { it.albumKey!! }

                val albumUpdates = mutableListOf<ReplayGainEntity>()
                for ((_, group) in byAlbum) {
                    if (group.size < 2) continue
                    var energySum = 0.0
                    var peakMax = 0f
                    for (entry in group) {
                        val lufs = entry.trackLufs ?: continue
                        energySum += 10.0.pow((lufs + 0.691) / 10.0)
                        peakMax = max(peakMax, entry.trackPeak ?: 0f)
                    }
                    val avgEnergy = energySum / group.size.toDouble()
                    if (avgEnergy <= 0.0) continue
                    val albumLufs = (-0.691 + 10.0 * kotlin.math.log10(avgEnergy)).toFloat()
                    for (entry in group) {
                        val updated = entry.copy(albumLufs = albumLufs, albumPeak = peakMax)
                        albumUpdates.add(updated)
                        existing[entry.trackId] = updated
                    }
                }
                if (albumUpdates.isNotEmpty()) {
                    dao.upsertAll(albumUpdates)
                    _records.value = existing.toMap()
                }
            } catch (_: CancellationException) {
                // Flush any completed entries under NonCancellable because this coroutine is already cancelled
                withContext(NonCancellable) {
                    val remaining = stateMutex.withLock {
                        if (pendingBatch.isEmpty()) emptyList()
                        else ArrayList(pendingBatch).also { pendingBatch.clear() }
                    }
                    if (remaining.isNotEmpty()) {
                        dao.upsertAll(remaining)
                    }
                    val snapshot = stateMutex.withLock { existing.toMap() }
                    _records.value = snapshot
                    _scannedCount.value = snapshot.size
                }
            } finally {
                _isScanning.value = false
                _scanProgress.value = null
            }
        }
    }

    fun cancelScan() {
        scanJob?.cancel()
        scanJob = null
        _isScanning.value = false
        _scanProgress.value = null
    }

    fun release() {
        cancelScan()
        scope.cancel()
    }

    /** Clears only LoudnessMeter-measured entries, keeping values read from embedded file tags. */
    fun clearMeasured(onCleared: (() -> Unit)? = null) {
        if (_isScanning.value) return
        scope.launch {
            dao.deleteMeasuredOnly()
            val remaining = dao.getAll()
            _records.value = remaining.associateBy { it.trackId }
            _scannedCount.value = remaining.size
            onCleared?.invoke()
        }
    }

    private fun measureTrackLoudness(uri: Uri, extension: String): Pair<Float, Float>? {
        // Fast in-process native path for MP3 / FLAC / WAV via dr_libs (bypasses MediaCodec IPC overhead)
        val fastFormat = when (extension) {
            "mp3" -> 1
            "flac" -> 2
            "wav" -> 3
            else -> 0
        }
        if (fastFormat != 0) {
            val fastResult = try {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    engine.measureLoudnessFd(pfd.fd, fastFormat)
                }
            } catch (_: Throwable) {
                null
            }
            if (fastResult != null && fastResult.size >= 2 && fastResult[0] > -99f) {
                return fastResult[0] to fastResult[1]
            }
        }

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var meterHandle = 0L
        return try {
            if (uri.scheme == "content") {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    extractor.setDataSource(pfd.fileDescriptor)
                } ?: extractor.setDataSource(context, uri, null)
            } else {
                extractor.setDataSource(context, uri, null)
            }

            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = f
                    break
                }
            }
            if (audioTrackIndex < 0 || format == null) return null

            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 48000
            var channelCount = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            var pcmEncoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT

            extractor.selectTrack(audioTrackIndex)
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            meterHandle = engine.loudnessCreate(sampleRate.toDouble())
            val info = MediaCodec.BufferInfo()
            var inputEof = false
            var outputEof = false
            var stereoScratch = FloatArray(8192 * 2)
            var shortScratch = ShortArray(8192 * 2)
            var floatScratch = FloatArray(8192 * 2)

            while (!outputEof) {
                // Drain all queued input & output buffers tightly with minimal wait timeout
                if (!inputEof) {
                    var inAttempts = 0
                    while (!inputEof && inAttempts < 4) {
                        val inIdx = codec.dequeueInputBuffer(0L)
                        if (inIdx < 0) break
                        val inBuf = codec.getInputBuffer(inIdx) ?: break
                        val read = extractor.readSampleData(inBuf, 0)
                        if (read < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEof = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, read, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                        inAttempts++
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 500L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            val newSr = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            if (newSr > 0 && newSr != sampleRate) {
                                sampleRate = newSr
                                engine.loudnessSetSampleRate(meterHandle, sampleRate.toDouble())
                            }
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            pcmEncoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    }
                    outIdx >= 0 -> {
                        if (info.size > 0 && channelCount > 0) {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            if (outBuf != null) {
                                val isFloat = pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT
                                if (outBuf.isDirect) {
                                    // Zero-copy fast path directly from MediaCodec's native DirectByteBuffer.
                                    engine.loudnessProcessDirect(
                                        meterHandle,
                                        outBuf,
                                        info.offset,
                                        info.size,
                                        channelCount,
                                        isFloat
                                    )
                                } else {
                                    outBuf.position(info.offset)
                                    outBuf.limit(info.offset + info.size)
                                    outBuf.order(ByteOrder.LITTLE_ENDIAN)

                                    val sampleCount = info.size / (if (isFloat) 4 else 2)
                                    val frames = sampleCount / channelCount
                                    if (frames > 0) {
                                        if (stereoScratch.size < frames * 2) {
                                            stereoScratch = FloatArray(frames * 2)
                                        }
                                        if (isFloat) {
                                            if (floatScratch.size < sampleCount) {
                                                floatScratch = FloatArray(sampleCount)
                                            }
                                            outBuf.asFloatBuffer().get(floatScratch, 0, sampleCount)
                                            if (channelCount == 2) {
                                                System.arraycopy(floatScratch, 0, stereoScratch, 0, frames * 2)
                                            } else {
                                                var srcIdx = 0
                                                for (i in 0 until frames) {
                                                    val l = floatScratch[srcIdx]
                                                    val r = if (channelCount > 1) floatScratch[srcIdx + 1] else l
                                                    stereoScratch[i * 2] = l
                                                    stereoScratch[i * 2 + 1] = r
                                                    srcIdx += channelCount
                                                }
                                            }
                                        } else {
                                            if (shortScratch.size < sampleCount) {
                                                shortScratch = ShortArray(sampleCount)
                                            }
                                            outBuf.asShortBuffer().get(shortScratch, 0, sampleCount)
                                            val scale = 1.0f / 32768.0f
                                            if (channelCount == 2) {
                                                for (i in 0 until frames * 2) {
                                                    stereoScratch[i] = shortScratch[i] * scale
                                                }
                                            } else {
                                                var srcIdx = 0
                                                for (i in 0 until frames) {
                                                    val l = shortScratch[srcIdx] * scale
                                                    val r = if (channelCount > 1) shortScratch[srcIdx + 1] * scale else l
                                                    stereoScratch[i * 2] = l
                                                    stereoScratch[i * 2 + 1] = r
                                                    srcIdx += channelCount
                                                }
                                            }
                                        }
                                        engine.loudnessProcess(meterHandle, stereoScratch, frames)
                                    }
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputEof = true
                        }
                    }
                }
            }

            val lufs = engine.loudnessGetIntegratedLufs(meterHandle)
            val peak = engine.loudnessGetSamplePeak(meterHandle)
            if (lufs > -99f) lufs to peak else null
        } catch (_: Throwable) {
            null
        } finally {
            if (meterHandle != 0L) engine.loudnessDestroy(meterHandle)
            try { codec?.stop() } catch (_: Throwable) {}
            try { codec?.release() } catch (_: Throwable) {}
            try { extractor.release() } catch (_: Throwable) {}
        }
    }
}
