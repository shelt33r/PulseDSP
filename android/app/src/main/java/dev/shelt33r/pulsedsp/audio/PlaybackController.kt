package dev.shelt33r.pulsedsp.audio

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import dev.shelt33r.pulsedsp.library.LibraryManager
import dev.shelt33r.pulsedsp.library.PulseDatabase
import dev.shelt33r.pulsedsp.library.ReplayGainManager
import dev.shelt33r.pulsedsp.library.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class RepeatMode(val rawValue: Int) {
    OFF(0),
    ALL(1),
    ONE(2);

    fun next(): RepeatMode = when (this) {
        OFF -> ALL
        ALL -> ONE
        ONE -> OFF
    }
}

data class AudioDiagnostics(
    val hardwareSampleRate: Double = 48000.0,
    val sourceSampleRate: Double = 44100.0,
    val actualBufferMs: Double = 23.0,
    val activeAudioApi: Int = 0, // 0 = AAudio, 1 = OpenSL ES
    val audioSessionId: Int = 0
)

data class PlaybackAnchor(
    val positionMs: Long = 0L,
    val anchorNanos: Long = System.nanoTime(),
    val isPlaying: Boolean = false,
    val playbackRate: Float = 1.0f,
    val trackId: String? = null,
    val outputLatencyMs: Double = 0.0
)

class PlaybackController(
    private val context: Context,
    private val library: LibraryManager,
    private val sessionManager: AudioEffectSessionManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var periodicSaveJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var isAppInBackground: Boolean = false
    private val longTrackPositions = LinkedHashMap<String, Double>()

    private val _sleepTimerEndEpochMs = MutableStateFlow<Long?>(null)
    val sleepTimerEndEpochMs: StateFlow<Long?> = _sleepTimerEndEpochMs.asStateFlow()

    private val _sleepTimerEndOfTrack = MutableStateFlow(false)
    val sleepTimerEndOfTrack: StateFlow<Boolean> = _sleepTimerEndOfTrack.asStateFlow()

    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val wakeLock: PowerManager.WakeLock? = powerManager?.newWakeLock(
        PowerManager.PARTIAL_WAKE_LOCK,
        "PulseDSP::PlaybackWakeLock"
    )?.apply { setReferenceCounted(false) }

    private val _dspSettings = MutableStateFlow(DSPSettings.load(context))
    val dspSettings: StateFlow<DSPSettings> = _dspSettings.asStateFlow()

    private val _isPulseFxModuleDetected = MutableStateFlow(false)
    val isPulseFxModuleDetected: StateFlow<Boolean> = _isPulseFxModuleDetected.asStateFlow()

    private val _isAutoBypassedByPulseFx = MutableStateFlow(false)
    val isAutoBypassedByPulseFx: StateFlow<Boolean> = _isAutoBypassedByPulseFx.asStateFlow()

    private val engine = NativeAudioEngine(
        sessionId = sessionManager.audioSessionId,
        useOpenSLES = _dspSettings.value.audioBackend == AudioBackendOption.COMPAT_OPENSL_ES
    )

    val replayGainManager = ReplayGainManager(
        context = context,
        dao = PulseDatabase.getInstance(context).replayGainDao(),
        engine = engine
    )

    private var duckJob: Job? = null
    private var latencyRefreshJob: Job? = null
    private var currentFadeMul: Float = 1.0f

    private val focusAndNoisy = AudioFocusAndNoisyManager(
        context = context,
        onPauseRequested = { pause() },
        onResumeRequested = { play() },
        onDuckChanged = { ducked -> setDucking(ducked) },
        onOutputRouteChanged = {
            engine.onAudioOutputRouteChanged()
            scheduleLatencyStabilizationRefresh(includeDiagnostics = true)
        }
    )

    private val _queue = MutableStateFlow<List<Track>>(emptyList())
    val queue: StateFlow<List<Track>> = _queue.asStateFlow()

    private val _currentIndex = MutableStateFlow(-1)
    val currentIndex: StateFlow<Int> = _currentIndex.asStateFlow()

    private val _currentTrack = MutableStateFlow<Track?>(null)
    val currentTrack: StateFlow<Track?> = _currentTrack.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _currentTimeSec = MutableStateFlow(0.0)
    val currentTimeSec: StateFlow<Double> = _currentTimeSec.asStateFlow()

    private val _durationSec = MutableStateFlow(0.0)
    val durationSec: StateFlow<Double> = _durationSec.asStateFlow()

    private val _isShuffleEnabled = MutableStateFlow(false)
    val isShuffleEnabled: StateFlow<Boolean> = _isShuffleEnabled.asStateFlow()

    private val _repeatMode = MutableStateFlow(RepeatMode.OFF)
    val repeatMode: StateFlow<RepeatMode> = _repeatMode.asStateFlow()

    private val _diagnostics = MutableStateFlow(
        AudioDiagnostics(audioSessionId = sessionManager.audioSessionId)
    )
    val diagnostics: StateFlow<AudioDiagnostics> = _diagnostics.asStateFlow()

    private val _playbackAnchor = MutableStateFlow(PlaybackAnchor())
    val playbackAnchor: StateFlow<PlaybackAnchor> = _playbackAnchor.asStateFlow()

    private var originalQueueBeforeShuffle: List<Track> = emptyList()
    // Event-driven play count tracking (zero polling timers).
    private var playTrackingTrack: Track? = null
    private var playTrackingAccumSec: Double = 0.0
    private var playTrackingSegmentStartNanos: Long? = null
    private var playTrackingRecorded: Boolean = false
    private val playbackStateFile = File(context.filesDir, "playback_state.json")
    private val stateWriteLock = Any()
    @Volatile
    private var isRestoringState: Boolean = false
    @Volatile
    private var hasUserPlaybackAction: Boolean = false
    var onMediaSessionStateChanged: (() -> Unit)? = null
    var onTrackChangedForLyrics: ((Track?) -> Unit)? = null

    init {
        engine.onTrackFinished = { handleTrackFinished() }
        engine.onSeekCompleted = { posSec -> handleNativeSeekCompleted(posSec) }
        engine.onError = { _ ->
            flushPlayTracking(keepRunning = false)
            _isPlaying.value = false
            stopPeriodicSaveJob()
            releaseWakeLock()
            updateAnchor(playing = false)
            notifyMediaSession()
        }
        sessionManager.onSessionStateChanged = { isActive ->
            engine.setExternalEffectSessionState(isActive, 0.0)
            updateAnchor()
        }
        refreshPulseFxModuleState()
        applyDspToEngine(_dspSettings.value)
        focusAndNoisy.registerAudioDeviceCallback()
        refreshDiagnostics()
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock?.isHeld == false) {
                wakeLock.acquire(4 * 60 * 60 * 1000L)
            }
        } catch (_: Throwable) {
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock.release()
            }
        } catch (_: Throwable) {
        }
    }

    private fun updateAnchor(
        positionMs: Long = currentPositionMs(),
        playing: Boolean = _isPlaying.value,
        outputLatencyMs: Double = engine.getOutputLatencyMs()
    ) {
        _playbackAnchor.value = PlaybackAnchor(
            positionMs = positionMs.coerceAtLeast(0L),
            anchorNanos = System.nanoTime(),
            isPlaying = playing,
            playbackRate = _dspSettings.value.speed,
            trackId = _currentTrack.value?.id,
            outputLatencyMs = outputLatencyMs
        )
    }

    private fun handleNativeSeekCompleted(positionSeconds: Double) {
        val latencyMs = engine.refreshOutputLatency()
        val dur = _durationSec.value
        val clamped = if (dur > 0.0) positionSeconds.coerceIn(0.0, dur) else positionSeconds.coerceAtLeast(0.0)
        _currentTimeSec.value = clamped
        updateAnchor(positionMs = (clamped * 1000.0).toLong(), outputLatencyMs = latencyMs)
        notifyMediaSession()
    }

    fun refreshOutputLatencyOnLyricTransition(): Double = engine.refreshOutputLatency()

    fun openAudioEffectSession() {
        sessionManager.openSession()
    }

    fun closeAudioEffectSession() {
        sessionManager.closeSession()
    }

    fun setAppInBackground(isBackground: Boolean) {
        isAppInBackground = isBackground
        engine.setBackgroundMode(isBackground)
        refreshDiagnostics()
        if (isBackground) {
            stopPeriodicSaveJob()
            if (_currentTrack.value != null && (_isPlaying.value || engine.durationSeconds > 0.0)) {
                _currentTimeSec.value = engine.currentPositionSeconds.coerceAtLeast(0.0)
            }
            persistStateSync()
        } else {
            updateAnchor()
            if (_isPlaying.value) {
                startPeriodicSaveJob()
            }
        }
    }

    private fun startPeriodicSaveJob() {
        periodicSaveJob?.cancel()
        if (isAppInBackground || !_isPlaying.value) return
        periodicSaveJob = scope.launch {
            while (isActive && _isPlaying.value && !isAppInBackground) {
                delay(15_000L)
                if (_isPlaying.value && !isAppInBackground) {
                    persistStateAsync()
                }
            }
        }
    }

    private fun stopPeriodicSaveJob() {
        periodicSaveJob?.cancel()
        periodicSaveJob = null
    }

    fun setPowerSavingMode(enabled: Boolean) {
        engine.setPowerSavingMode(enabled)
        refreshDiagnostics()
    }

    fun setDeepBufferInBackground(enabled: Boolean) {
        engine.setDeepBufferInBackground(enabled)
        refreshDiagnostics()
    }

    fun samplePositionNow() {
        _currentTimeSec.value = engine.currentPositionSeconds
        val dur = engine.durationSeconds
        if (dur > 0.0) {
            _durationSec.value = dur
        }
    }

    fun currentPositionMs(): Long = (engine.currentPositionSeconds * 1000.0).toLong().coerceAtLeast(0L)

    fun currentDurationMs(): Long {
        val dur = _durationSec.value
        return if (dur > 0.0) (dur * 1000.0).toLong() else 0L
    }

    fun parseLrc(content: String): Array<NativeLrcLine> = engine.parseLrc(content)

    fun refreshDiagnostics() {
        _diagnostics.value = AudioDiagnostics(
            hardwareSampleRate = engine.hardwareSampleRate,
            sourceSampleRate = engine.sourceSampleRate,
            actualBufferMs = engine.actualBufferMs,
            activeAudioApi = engine.activeAudioApi,
            audioSessionId = sessionManager.audioSessionId
        )
    }

    fun playTrack(track: Track, inList: List<Track>, startShuffled: Boolean = false) {
        hasUserPlaybackAction = true
        val baseList = if (inList.isEmpty()) listOf(track) else inList
        originalQueueBeforeShuffle = baseList

        if (startShuffled) {
            _isShuffleEnabled.value = true
            val rest = baseList.filter { it.id != track.id }.shuffled()
            _queue.value = listOf(track) + rest
            _currentIndex.value = 0
        } else if (_isShuffleEnabled.value) {
            val rest = baseList.filter { it.id != track.id }.shuffled()
            _queue.value = listOf(track) + rest
            _currentIndex.value = 0
        } else {
            _queue.value = baseList
            _currentIndex.value = baseList.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        }
        loadAndPlayCurrent()
    }

    fun playExternalUri(uri: Uri, displayName: String? = null) {
        hasUserPlaybackAction = true
        val track = Track(
            id = uri.toString(),
            uriString = uri.toString(),
            parentTreeUri = null,
            fileName = displayName ?: uri.lastPathSegment ?: "Audio",
            title = (displayName ?: uri.lastPathSegment ?: "Audio").substringBeforeLast('.'),
            artist = LibraryManager.UNKNOWN_ARTIST,
            album = LibraryManager.UNKNOWN_ALBUM,
            discNumber = 1,
            trackNumber = 0,
            durationSec = 0.0,
            formatLabel = (displayName ?: "").substringAfterLast('.', "PCM").uppercase(),
            sampleRateHz = 44100,
            fileSize = 0L,
            dateAddedMs = System.currentTimeMillis(),
            modifiedMs = System.currentTimeMillis(),
            artworkFileName = null
        )
        playTrack(track, listOf(track), startShuffled = false)
    }

    fun playNext(track: Track) {
        if (_queue.value.isEmpty() || _currentTrack.value == null) {
            playTrack(track, listOf(track), startShuffled = false)
            return
        }
        val q = _queue.value.toMutableList()
        val insertIdx = (_currentIndex.value + 1).coerceIn(0, q.size)
        q.add(insertIdx, track)
        _queue.value = q

        val orig = originalQueueBeforeShuffle
        if (orig.isNotEmpty()) {
            val activeId = _currentTrack.value?.id
            val origIdx = orig.indexOfFirst { it.id == activeId }
            val updated = orig.toMutableList()
            if (origIdx >= 0) {
                updated.add((origIdx + 1).coerceIn(0, updated.size), track)
            } else {
                updated.add(track)
            }
            originalQueueBeforeShuffle = updated
        }
        notifyMediaSession()
        persistStateAsync()
    }

    fun addToQueue(track: Track) {
        if (_queue.value.isEmpty() || _currentTrack.value == null) {
            playTrack(track, listOf(track), startShuffled = false)
            return
        }
        _queue.value = _queue.value + track
        if (originalQueueBeforeShuffle.isNotEmpty()) {
            originalQueueBeforeShuffle = originalQueueBeforeShuffle + track
        }
        notifyMediaSession()
        persistStateAsync()
    }

    fun jumpToQueueIndex(index: Int) {
        val q = _queue.value
        if (index !in q.indices) return
        hasUserPlaybackAction = true
        _currentIndex.value = index
        loadAndPlayCurrent()
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val q = _queue.value.toMutableList()
        if (fromIndex !in q.indices || toIndex !in q.indices || fromIndex == toIndex) return
        val activeId = _currentTrack.value?.id
        val item = q.removeAt(fromIndex)
        q.add(toIndex, item)
        _queue.value = q
        if (activeId != null) {
            _currentIndex.value = q.indexOfFirst { it.id == activeId }.coerceAtLeast(0)
        }
        notifyMediaSession()
        persistStateAsync()
    }

    fun togglePlayPause() {
        if (_currentTrack.value == null) {
            val first = library.tracks.value.firstOrNull() ?: return
            playTrack(first, library.tracks.value)
            return
        }
        if (_isPlaying.value) {
            pause()
        } else {
            play()
        }
    }

    private fun scheduleLatencyStabilizationRefresh(includeDiagnostics: Boolean = false) {
        latencyRefreshJob?.cancel()
        latencyRefreshJob = scope.launch {
            delay(250)
            val lat1 = engine.refreshOutputLatency()
            if (includeDiagnostics || kotlin.math.abs(lat1 - _playbackAnchor.value.outputLatencyMs) >= 8.0) {
                updateAnchor(outputLatencyMs = lat1)
            }
            if (includeDiagnostics) {
                refreshDiagnostics()
            }
            delay(750)
            if (_isPlaying.value) {
                val lat2 = engine.refreshOutputLatency()
                if (kotlin.math.abs(lat2 - _playbackAnchor.value.outputLatencyMs) >= 8.0) {
                    updateAnchor(outputLatencyMs = lat2)
                }
            }
        }
    }

    private fun cancelLatencyStabilizationRefresh() {
        latencyRefreshJob?.cancel()
        latencyRefreshJob = null
    }

    fun play() {
        if (_currentTrack.value == null) return
        refreshPulseFxModuleState()
        sessionManager.openSession()
        focusAndNoisy.requestFocus()
        focusAndNoisy.registerNoisyReceiver()
        acquireWakeLock()
        engine.play()
        _isPlaying.value = true
        if (playTrackingTrack?.id != _currentTrack.value?.id) {
            beginPlayTracking(_currentTrack.value, playing = true)
        } else {
            startPlayTrackingSegment()
        }
        startPeriodicSaveJob()
        updateAnchor(playing = true)
        notifyMediaSession()
        scheduleLatencyStabilizationRefresh(includeDiagnostics = false)
    }

    fun pause() {
        // Cancel sleep timer on manual pause.
        cancelSleepTimer()
        cancelLatencyStabilizationRefresh()
        flushPlayTracking(keepRunning = false)
        engine.pause()
        _isPlaying.value = false
        stopPeriodicSaveJob()
        if (engine.durationSeconds > 0.0) {
            _currentTimeSec.value = engine.currentPositionSeconds.coerceAtLeast(0.0)
        }
        releaseWakeLock()
        updateAnchor(playing = false)
        focusAndNoisy.unregisterNoisyReceiver()
        notifyMediaSession()
        persistStateAsync()
    }

    /**
     * Pauses playback and releases active audio/focus resources when the task
     * is swiped away from Recents, preserving the current playback position
     * without re-posting a MediaSession notification update.
     */
    fun pauseForTaskRemoval() {
        cancelSleepTimer()
        flushPlayTracking(keepRunning = false)
        engine.pause()
        _isPlaying.value = false
        stopPeriodicSaveJob()
        if (engine.durationSeconds > 0.0) {
            _currentTimeSec.value = engine.currentPositionSeconds.coerceAtLeast(0.0)
        }
        releaseWakeLock()
        updateAnchor(playing = false)
        focusAndNoisy.unregisterNoisyReceiver()
        focusAndNoisy.unregisterAudioDeviceCallback()
        focusAndNoisy.abandonFocus()
    }

    fun startSleepTimer(minutes: Int) {
        cancelSleepTimer()
        val clampedMin = minutes.coerceIn(1, 720)
        val totalMs = clampedMin * 60_000L
        _sleepTimerEndOfTrack.value = false
        _sleepTimerEndEpochMs.value = System.currentTimeMillis() + totalMs
        val fadeMs = 6_000L
        val waitMs = (totalMs - fadeMs).coerceAtLeast(0L)
        sleepTimerJob = scope.launch {
            if (waitMs > 0L) delay(waitMs)
            val steps = 20
            val stepMs = fadeMs / steps
            for (i in 1..steps) {
                val mul = (1f - i.toFloat() / steps.toFloat()).coerceIn(0f, 1f)
                engine.setFadeMultiplier(mul)
                delay(stepMs)
            }
            _sleepTimerEndEpochMs.value = null
            _sleepTimerEndOfTrack.value = false
            flushPlayTracking(keepRunning = false)
            engine.pause()
            _isPlaying.value = false
            stopPeriodicSaveJob()
            engine.setFadeMultiplier(1.0f)
            releaseWakeLock()
            updateAnchor(playing = false)
            focusAndNoisy.unregisterNoisyReceiver()
            notifyMediaSession()
            persistStateAsync()
        }
    }

    fun setSleepTimerEndOfTrack() {
        cancelSleepTimer()
        _sleepTimerEndOfTrack.value = true
    }

    private fun setDucking(ducked: Boolean) {
        duckJob?.cancel()
        val target = if (ducked) 0.30f else 1.0f
        val start = currentFadeMul
        if (kotlin.math.abs(target - start) < 0.01f) {
            currentFadeMul = target
            engine.setFadeMultiplier(target)
            return
        }
        val steps = 6
        val stepMs = if (ducked) 20L else 35L
        duckJob = scope.launch {
            for (i in 1..steps) {
                val frac = i.toFloat() / steps.toFloat()
                val mul = (start + (target - start) * frac).coerceIn(0f, 1f)
                currentFadeMul = mul
                engine.setFadeMultiplier(mul)
                delay(stepMs)
            }
            duckJob = null
        }
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        _sleepTimerEndEpochMs.value = null
        _sleepTimerEndOfTrack.value = false
        currentFadeMul = 1.0f
        engine.setFadeMultiplier(1.0f)
    }

    fun sleepTimerRemainingSeconds(): Int {
        val endMs = _sleepTimerEndEpochMs.value ?: return 0
        return ((endMs - System.currentTimeMillis()).coerceAtLeast(0L) + 999L).toInt() / 1000
    }

    fun stop() {
        hasUserPlaybackAction = true
        cancelSleepTimer()
        cancelLatencyStabilizationRefresh()
        engine.stop()
        _isPlaying.value = false
        stopPeriodicSaveJob()
        _currentTimeSec.value = 0.0
        releaseWakeLock()
        updateAnchor(positionMs = 0L, playing = false)
        focusAndNoisy.unregisterNoisyReceiver()
        focusAndNoisy.unregisterAudioDeviceCallback()
        focusAndNoisy.abandonFocus()
        notifyMediaSession()
        persistStateAsync()
    }

    fun nextTrack() {
        val q = _queue.value
        if (q.isEmpty()) return
        if (_repeatMode.value == RepeatMode.ONE) {
            restartPlayTracking(playing = _isPlaying.value)
            seekToSeconds(0.0)
            return
        }
        val idx = _currentIndex.value
        if (idx + 1 < q.size) {
            _currentIndex.value = idx + 1
            loadAndPlayCurrent()
        } else if (_repeatMode.value == RepeatMode.ALL) {
            _currentIndex.value = 0
            loadAndPlayCurrent()
        } else {
            pause()
            seekToSeconds(0.0)
        }
    }

    fun previousTrackForce() {
        val q = _queue.value
        if (q.isEmpty()) return
        val idx = _currentIndex.value
        if (idx - 1 >= 0) {
            _currentIndex.value = idx - 1
            loadAndPlayCurrent()
        } else if (_repeatMode.value == RepeatMode.ALL) {
            _currentIndex.value = q.size - 1
            loadAndPlayCurrent()
        } else {
            seekToSeconds(0.0)
        }
    }

    fun previousTrack() {
        val q = _queue.value
        if (q.isEmpty()) return
        if (engine.currentPositionSeconds > 3.0) {
            seekToSeconds(0.0)
            return
        }
        val idx = _currentIndex.value
        if (idx - 1 >= 0) {
            _currentIndex.value = idx - 1
            loadAndPlayCurrent()
        } else if (_repeatMode.value == RepeatMode.ALL) {
            _currentIndex.value = q.size - 1
            loadAndPlayCurrent()
        } else {
            seekToSeconds(0.0)
        }
    }

    fun seekToSeconds(seconds: Double) {
        flushPlayTracking(keepRunning = _isPlaying.value)
        val dur = _durationSec.value
        val clamped = if (dur > 0.0) seconds.coerceIn(0.0, dur) else seconds.coerceAtLeast(0.0)
        engine.seekToSeconds(clamped)
        _currentTimeSec.value = clamped
        updateAnchor(positionMs = (clamped * 1000.0).toLong())
        notifyMediaSession()
        persistStateAsync()
    }

    fun toggleShuffle() {
        val nextShuffle = !_isShuffleEnabled.value
        _isShuffleEnabled.value = nextShuffle
        val active = _currentTrack.value ?: run {
            notifyMediaSession()
            persistStateAsync()
            return
        }

        if (nextShuffle) {
            if (originalQueueBeforeShuffle.isEmpty()) {
                originalQueueBeforeShuffle = _queue.value
            }
            val rest = originalQueueBeforeShuffle.filter { it.id != active.id }.shuffled()
            _queue.value = listOf(active) + rest
            _currentIndex.value = 0
        } else if (originalQueueBeforeShuffle.isNotEmpty()) {
            _queue.value = originalQueueBeforeShuffle
            _currentIndex.value = originalQueueBeforeShuffle.indexOfFirst { it.id == active.id }.coerceAtLeast(0)
        }
        notifyMediaSession()
        persistStateAsync()
    }

    fun cycleRepeatMode() {
        _repeatMode.value = _repeatMode.value.next()
        notifyMediaSession()
        persistStateAsync()
    }

    fun setRepeatMode(mode: RepeatMode) {
        _repeatMode.value = mode
        notifyMediaSession()
        persistStateAsync()
    }

    fun setShuffleEnabled(enabled: Boolean) {
        if (_isShuffleEnabled.value != enabled) {
            toggleShuffle()
        }
    }

    fun refreshPulseFxModuleState() {
        val detected = PulseFxModuleDetector.isPulseFxModuleInstalled()
        val prevDetected = _isPulseFxModuleDetected.value
        val prevAutoBypass = _isAutoBypassedByPulseFx.value
        val autoBypass = detected && _dspSettings.value.pulseFxCompatMode == PulseFxCompatMode.AUTO_BYPASS
        _isPulseFxModuleDetected.value = detected
        _isAutoBypassedByPulseFx.value = autoBypass
        if (prevDetected != detected || prevAutoBypass != autoBypass) {
            applyDspToEngine(_dspSettings.value)
            refreshDiagnostics()
        }
    }

    fun updateDspSettings(transform: (DSPSettings) -> DSPSettings) {
        val prev = _dspSettings.value
        val next = transform(prev)
        if (prev == next) return
        _dspSettings.value = next
        next.save(context)

        val autoBypassForPulseFx = _isPulseFxModuleDetected.value &&
            next.pulseFxCompatMode == PulseFxCompatMode.AUTO_BYPASS
        val compatChanged = _isAutoBypassedByPulseFx.value != autoBypassForPulseFx
        _isAutoBypassedByPulseFx.value = autoBypassForPulseFx

        if (prev.audioBackend != next.audioBackend) {
            engine.setAudioBackend(next.audioBackend == AudioBackendOption.COMPAT_OPENSL_ES)
            engine.refreshOutputLatency()
            updateAnchor()
            scope.launch {
                delay(220)
                engine.refreshOutputLatency()
                updateAnchor()
                refreshDiagnostics()
            }
        }
        if (prev.globalBypass != next.globalBypass || next.globalBypass || compatChanged) {
            applyDspToEngine(next)
            updateAnchor()
            notifyMediaSession()
            refreshDiagnostics()
            return
        }
        if (prev.speed != next.speed) {
            engine.setSpeed(next.speed)
            updateAnchor()
            notifyMediaSession()
        }
        if (!autoBypassForPulseFx) {
            if (prev.compressorPreset != next.compressorPreset) {
                engine.setCompressorPreset(next.compressorPreset.rawValue)
            }
            if (prev.compressorThresholdDb != next.compressorThresholdDb ||
                prev.compressorRatio != next.compressorRatio ||
                prev.compressorAttackMs != next.compressorAttackMs ||
                prev.compressorReleaseMs != next.compressorReleaseMs ||
                prev.compressorMix != next.compressorMix
            ) {
                engine.setCompressorParams(
                    thresholdDb = next.compressorThresholdDb,
                    ratio = next.compressorRatio,
                    attackMs = next.compressorAttackMs,
                    releaseMs = next.compressorReleaseMs,
                    mix = next.compressorMix
                )
            }
            if (prev.compressorBypass != next.compressorBypass) {
                engine.setCompressorBypass(next.compressorBypass)
            }
            if (prev.compressorOutputDb != next.compressorOutputDb) {
                engine.setCompressorOutputDb(next.compressorOutputDb)
            }
            if (prev.compressorMakeupDb != next.compressorMakeupDb) {
                engine.setCompressorMakeupDb(next.compressorMakeupDb)
            }
            if (prev.compressorSidechainHpfHz != next.compressorSidechainHpfHz) {
                engine.setCompressorSidechainHpfHz(next.compressorSidechainHpfHz)
            }
            if (prev.postEqOutputDb != next.postEqOutputDb ||
                prev.eqAutoPreamp != next.eqAutoPreamp ||
                prev.eqBypass != next.eqBypass ||
                prev.eqBands != next.eqBands
            ) {
                engine.setPostEqOutputDb((next.postEqOutputDb + next.eqAutoPreampDb).coerceIn(-18f, 12f))
            }
            if (prev.eqBypass != next.eqBypass) {
                engine.setEqBypass(next.eqBypass)
            }
            if (prev.eqBands != next.eqBands) {
                next.eqBands.forEachIndexed { idx, gain ->
                    if (prev.eqBands.getOrNull(idx) != gain) {
                        engine.setEqBand(idx, gain)
                    }
                }
            }
            if (prev.limiterEnabled != next.limiterEnabled) {
                engine.setLimiterEnabled(next.limiterEnabled)
            }
            if (prev.stereoWidth != next.stereoWidth) {
                engine.setStereoWidth(next.stereoWidth)
            }
            if (prev.bassMonoHz != next.bassMonoHz) {
                engine.setBassMonoHz(next.bassMonoHz)
            }
            if (prev.balanceDb != next.balanceDb) {
                engine.setBalanceDb(next.balanceDb)
            }
            if (prev.crossfeedLevel != next.crossfeedLevel) {
                engine.setCrossfeedLevel(next.crossfeedLevel)
            }
        }
        if (prev.autoGainMatch != next.autoGainMatch) {
            engine.setAutoGainMatch(next.autoGainMatch)
        }
        if (prev.replayGainMode != next.replayGainMode ||
            prev.replayGainPreampDb != next.replayGainPreampDb ||
            prev.globalBypass != next.globalBypass
        ) {
            applyCurrentReplayGain(next)
        }
        refreshDiagnostics()
    }

    fun getCompressorGainReductionDb(): Float = engine.getCompressorGainReductionDb()

    fun setPeakMeterEnabled(enabled: Boolean) {
        engine.setPeakMeterEnabled(enabled)
    }

    fun getOutputPeakDb(): Float = engine.getOutputPeakDb()

    fun syncFavoriteState(trackId: String, isFavorite: Boolean) {
        _currentTrack.value?.let { cur ->
            if (cur.id == trackId) {
                _currentTrack.value = cur.copy(isFavorite = isFavorite)
            }
        }
        _queue.value = _queue.value.map {
            if (it.id == trackId) it.copy(isFavorite = isFavorite) else it
        }
    }

    private fun applyDspToEngine(s: DSPSettings) {
        engine.setAutoGainMatch(s.autoGainMatch)
        engine.setGlobalBypass(s.globalBypass)
        if (s.globalBypass) {
            engine.setSpeed(1.0f)
            engine.setCompressorBypass(true)
            engine.setCompressorOutputDb(0.0f)
            engine.setEqBypass(true)
            engine.setPostEqOutputDb(0.0f)
            engine.setStereoWidth(1.0f)
            engine.setBassMonoHz(0.0f)
            engine.setBalanceDb(0.0f)
            engine.setCrossfeedLevel(0.0f)
            engine.setReplayGainDb(0.0f)
            engine.setLimiterEnabled(false)
            return
        }
        engine.setSpeed(s.speed)
        if (_isAutoBypassedByPulseFx.value) {
            // Avoid double DSP when system PulseFX CoreDSP module is active;
            // keep Varispeed and ReplayGain 2.0 active.
            engine.setGlobalBypass(false)
            engine.setCompressorBypass(true)
            engine.setCompressorOutputDb(0.0f)
            engine.setEqBypass(true)
            engine.setPostEqOutputDb(0.0f)
            engine.setStereoWidth(1.0f)
            engine.setBassMonoHz(0.0f)
            engine.setBalanceDb(0.0f)
            engine.setCrossfeedLevel(0.0f)
            engine.setLimiterEnabled(false)
            applyCurrentReplayGain(s)
            return
        }
        engine.setCompressorPreset(s.compressorPreset.rawValue)
        engine.setCompressorParams(
            thresholdDb = s.compressorThresholdDb,
            ratio = s.compressorRatio,
            attackMs = s.compressorAttackMs,
            releaseMs = s.compressorReleaseMs,
            mix = s.compressorMix
        )
        engine.setCompressorBypass(s.compressorBypass)
        engine.setCompressorOutputDb(s.compressorOutputDb)
        engine.setCompressorMakeupDb(s.compressorMakeupDb)
        engine.setCompressorSidechainHpfHz(s.compressorSidechainHpfHz)
        engine.setPostEqOutputDb((s.postEqOutputDb + s.eqAutoPreampDb).coerceIn(-18f, 12f))
        engine.setEqBypass(s.eqBypass)
        s.eqBands.forEachIndexed { idx, gain ->
            engine.setEqBand(idx, gain)
        }
        engine.setLimiterEnabled(s.limiterEnabled)
        engine.setStereoWidth(s.stereoWidth)
        engine.setBassMonoHz(s.bassMonoHz)
        engine.setBalanceDb(s.balanceDb)
        engine.setCrossfeedLevel(s.crossfeedLevel)
        applyCurrentReplayGain(s)
    }

    fun applyCurrentReplayGain(s: DSPSettings = _dspSettings.value) {
        val gainDb = replayGainManager.computeGainDbForTrack(_currentTrack.value, s)
        engine.setReplayGainDb(gainDb)
    }

    private fun handleTrackFinished() {
        flushPlayTracking(keepRunning = false)
        _currentTrack.value?.let { finished ->
            longTrackPositions.remove(finished.id)
        }
        if (_sleepTimerEndOfTrack.value) {
            _sleepTimerEndOfTrack.value = false
            cancelSleepTimer()
            engine.pause()
            _isPlaying.value = false
            stopPeriodicSaveJob()
            releaseWakeLock()
            updateAnchor(playing = false)
            focusAndNoisy.unregisterNoisyReceiver()
            notifyMediaSession()
            persistStateAsync()
            return
        }
        val q = _queue.value
        if (q.isEmpty()) return
        if (_repeatMode.value == RepeatMode.ONE) {
            refreshPulseFxModuleState()
            sessionManager.openSession()
            focusAndNoisy.requestFocus()
            focusAndNoisy.registerNoisyReceiver()
            acquireWakeLock()
            engine.play()
            _isPlaying.value = true
            restartPlayTracking(playing = true)
            startPeriodicSaveJob()
            seekToSeconds(0.0)
            scheduleLatencyStabilizationRefresh(includeDiagnostics = false)
            return
        }
        val idx = _currentIndex.value
        if (idx + 1 < q.size) {
            _currentIndex.value = idx + 1
            loadAndPlayCurrent()
        } else if (_repeatMode.value == RepeatMode.ALL) {
            _currentIndex.value = 0
            loadAndPlayCurrent()
        } else {
            _isPlaying.value = false
            stopPeriodicSaveJob()
            releaseWakeLock()
            updateAnchor(playing = false)
            focusAndNoisy.unregisterNoisyReceiver()
            notifyMediaSession()
            persistStateAsync()
        }
    }

    private fun loadAndPlayCurrent() {
        val q = _queue.value
        val idx = _currentIndex.value
        if (idx !in q.indices) return
        val track = q[idx]
        refreshPulseFxModuleState()

        _currentTrack.value = track
        _currentTimeSec.value = 0.0
        _durationSec.value = track.durationSec
        onTrackChangedForLyrics?.invoke(track)

        val uri = Uri.parse(track.uriString)
        val pfd: ParcelFileDescriptor? = try {
            context.contentResolver.openFileDescriptor(uri, "r")
        } catch (_: Throwable) {
            null
        }

        if (pfd == null) {
            _isPlaying.value = false
            stopPeriodicSaveJob()
            releaseWakeLock()
            updateAnchor(positionMs = 0L, playing = false)
            notifyMediaSession()
            persistStateAsync()
            return
        }

        sessionManager.openSession()
        focusAndNoisy.requestFocus()
        focusAndNoisy.registerNoisyReceiver()

        val fd = pfd.detachFd()
        applyCurrentReplayGain()
        val ok = engine.loadFd(fd, 0L, -1L, autoPlay = true)
        if (ok) {
            acquireWakeLock()
            _isPlaying.value = true
            beginPlayTracking(track, playing = true)
            startPeriodicSaveJob()
            updateAnchor(positionMs = 0L, playing = true)
            notifyMediaSession()
            persistStateAsync()

            // One-shot metadata/duration + output latency sync after decoder opens headers (no recurring timer)
            scope.launch {
                delay(180)
                val dur = engine.durationSeconds
                if (dur > 0.0) {
                    _durationSec.value = dur
                }
                val latencyMs = engine.refreshOutputLatency()
                updateAnchor(outputLatencyMs = latencyMs)
                refreshDiagnostics()
                notifyMediaSession()
                scheduleLatencyStabilizationRefresh(includeDiagnostics = false)
            }
        } else {
            _isPlaying.value = false
            stopPeriodicSaveJob()
            releaseWakeLock()
            updateAnchor(positionMs = 0L, playing = false)
            notifyMediaSession()
            persistStateAsync()
        }
    }

    private fun buildStateJsonString(): String {
        val curTrack = _currentTrack.value
        val livePos = if (curTrack != null) {
            val engPos = engine.currentPositionSeconds
            if (_isPlaying.value || engine.durationSeconds > 0.0) engPos.coerceAtLeast(0.0) else _currentTimeSec.value.coerceAtLeast(0.0)
        } else {
            0.0
        }
        val root = JSONObject().apply {
            if (curTrack != null && curTrack.durationSec >= LONG_TRACK_THRESHOLD_SEC) {
                if (livePos > 1.0 && livePos < curTrack.durationSec - 2.0) {
                    longTrackPositions[curTrack.id] = livePos
                } else if (livePos >= curTrack.durationSec - 2.0) {
                    longTrackPositions.remove(curTrack.id)
                }
            }
            put("queueTrackIds", JSONArray(_queue.value.map { it.id }))
            put("originalQueueTrackIds", JSONArray(originalQueueBeforeShuffle.map { it.id }))
            put("currentTrackId", curTrack?.id ?: JSONObject.NULL)
            put("currentIndex", _currentIndex.value)
            put("positionSeconds", livePos)
            put("isShuffleEnabled", _isShuffleEnabled.value)
            put("repeatModeRaw", _repeatMode.value.rawValue)
            if (longTrackPositions.isNotEmpty()) {
                val longObj = JSONObject()
                longTrackPositions.forEach { (id, pos) -> longObj.put(id, pos) }
                put("longTrackPositions", longObj)
            }
        }
        return root.toString()
    }

    private fun writeStateJson(jsonStr: String) {
        synchronized(stateWriteLock) {
            try {
                val tmp = File(playbackStateFile.parentFile, "${playbackStateFile.name}.tmp")
                tmp.writeText(jsonStr, Charsets.UTF_8)
                if (!tmp.renameTo(playbackStateFile)) {
                    playbackStateFile.writeText(jsonStr, Charsets.UTF_8)
                    tmp.delete()
                }
            } catch (_: Throwable) {
            }
        }
    }

    fun persistStateSync() {
        if (isRestoringState) return
        writeStateJson(buildStateJsonString())
    }

    private fun persistStateAsync() {
        if (isRestoringState) return
        val jsonStr = buildStateJsonString()
        scope.launch(Dispatchers.IO) {
            writeStateJson(jsonStr)
        }
    }

    fun restorePersistedState() {
        scope.launch {
            val savedJson = withContext(Dispatchers.IO) {
                try {
                    if (playbackStateFile.exists()) playbackStateFile.readText(Charsets.UTF_8) else null
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
            } ?: return@launch

            library.awaitInitialLoad()
            if (hasUserPlaybackAction || _currentTrack.value != null) return@launch

            val parsed = try {
                val obj = JSONObject(savedJson)
                val qArr = obj.optJSONArray("queueTrackIds") ?: JSONArray()
                val qIds = List(qArr.length()) { idx -> qArr.optString(idx) }.filter { it.isNotEmpty() }
                val origArr = obj.optJSONArray("originalQueueTrackIds") ?: JSONArray()
                val origIds = List(origArr.length()) { idx -> origArr.optString(idx) }.filter { it.isNotEmpty() }
                val curId = obj.optString("currentTrackId").takeIf { it.isNotBlank() && it != "null" }
                val curIdx = obj.optInt("currentIndex", -1)
                val posSec = obj.optDouble("positionSeconds", 0.0).let { if (it.isFinite() && it >= 0.0) it else 0.0 }
                val shuffle = obj.optBoolean("isShuffleEnabled", false)
                val repeatRaw = obj.optInt("repeatModeRaw", 0)
                obj.optJSONObject("longTrackPositions")?.let { longObj ->
                    val keys = longObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = longObj.optDouble(k, 0.0)
                        if (v.isFinite() && v > 1.0) {
                            longTrackPositions[k] = v
                        }
                    }
                }
                Triple(Pair(qIds, origIds), Triple(curId, curIdx, posSec), Pair(shuffle, repeatRaw))
            } catch (_: Throwable) {
                null
            } ?: return@launch

            val (lists, curInfo, modeInfo) = parsed
            val (qIds, origIds) = lists
            if (qIds.isEmpty()) return@launch

            val tracksById = library.tracks.value.associateBy { it.id }
            val restoredQueue = qIds.mapNotNull { tracksById[it] }
            if (restoredQueue.isEmpty()) return@launch

            val restoredOriginal = origIds.mapNotNull { tracksById[it] }
            val (savedTrackId, savedIndex, savedPos) = curInfo
            val matchedIndex = savedTrackId?.let { tid -> restoredQueue.indexOfFirst { it.id == tid } }?.takeIf { it >= 0 }
            val resolvedIndex = matchedIndex ?: savedIndex.coerceIn(0, restoredQueue.lastIndex)
            val track = restoredQueue[resolvedIndex]
            val clampedPos = if (matchedIndex != null) {
                if (track.durationSec > 0.0) savedPos.coerceIn(0.0, track.durationSec) else savedPos
            } else {
                0.0
            }

            isRestoringState = true
            try {
                _isShuffleEnabled.value = modeInfo.first
                _repeatMode.value = RepeatMode.entries.firstOrNull { it.rawValue == modeInfo.second } ?: RepeatMode.OFF
                originalQueueBeforeShuffle = restoredOriginal.ifEmpty { restoredQueue }
                _queue.value = restoredQueue
                _currentIndex.value = resolvedIndex
                _currentTrack.value = track
                _durationSec.value = track.durationSec
                _currentTimeSec.value = clampedPos
                _isPlaying.value = false
                updateAnchor(positionMs = (clampedPos * 1000.0).toLong(), playing = false)
                onTrackChangedForLyrics?.invoke(track)
            } finally {
                isRestoringState = false
            }

            val uri = Uri.parse(track.uriString)
            val pfd: ParcelFileDescriptor? = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openFileDescriptor(uri, "r")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
            }

            if (hasUserPlaybackAction) {
                try { pfd?.close() } catch (_: Throwable) {}
                return@launch
            }

            if (pfd != null) {
                val fd = pfd.detachFd()
                engine.loadFd(fd, 0L, -1L, autoPlay = false, initialPositionSec = clampedPos)
                notifyMediaSession()
                delay(180)
                if (!hasUserPlaybackAction && _currentTrack.value?.id == track.id) {
                    val dur = engine.durationSeconds
                    if (dur > 0.0) {
                        _durationSec.value = dur
                    }
                    val latencyMs = engine.refreshOutputLatency()
                    updateAnchor(
                        positionMs = (clampedPos * 1000.0).toLong(),
                        playing = false,
                        outputLatencyMs = latencyMs
                    )
                    refreshDiagnostics()
                    notifyMediaSession()
                }
            } else {
                // Silently reset to start of queue if saved track file is unavailable
                if (resolvedIndex != 0 && restoredQueue.isNotEmpty()) {
                    val first = restoredQueue[0]
                    _currentIndex.value = 0
                    _currentTrack.value = first
                    _durationSec.value = first.durationSec
                    _currentTimeSec.value = 0.0
                    updateAnchor(positionMs = 0L, playing = false)
                    onTrackChangedForLyrics?.invoke(first)
                }
                notifyMediaSession()
            }
        }
    }

    private fun effectivePlayRate(): Double {
        val rate = if (_dspSettings.value.globalBypass) 1.0 else _dspSettings.value.speed.toDouble()
        return if (rate > 0.0 && rate.isFinite()) rate else 1.0
    }

    private fun playCountThresholdSec(track: Track): Double {
        val trackDur = if (_currentTrack.value?.id == track.id && _durationSec.value > 0.0) {
            _durationSec.value
        } else {
            track.durationSec
        }
        if (trackDur <= 0.0 || !trackDur.isFinite()) return 30.0
        return (trackDur * 0.5).coerceIn(5.0, 30.0)
    }

    private fun startPlayTrackingSegment() {
        if (playTrackingTrack != null && playTrackingSegmentStartNanos == null) {
            playTrackingSegmentStartNanos = System.nanoTime()
        }
    }

    private fun flushPlayTracking(keepRunning: Boolean) {
        val now = System.nanoTime()
        val start = playTrackingSegmentStartNanos
        if (start != null) {
            val wallDeltaSec = ((now - start).coerceAtLeast(0L)) / 1_000_000_000.0
            playTrackingAccumSec += wallDeltaSec * effectivePlayRate()
            playTrackingSegmentStartNanos = null
        }
        val track = playTrackingTrack
        if (!playTrackingRecorded && track != null && playTrackingAccumSec >= playCountThresholdSec(track)) {
            playTrackingRecorded = true
            library.recordPlay(track)
        }
        if (keepRunning && playTrackingTrack != null) {
            playTrackingSegmentStartNanos = now
        }
    }

    private fun beginPlayTracking(track: Track?, playing: Boolean) {
        flushPlayTracking(keepRunning = false)
        playTrackingTrack = track
        playTrackingAccumSec = 0.0
        playTrackingRecorded = false
        playTrackingSegmentStartNanos = if (track != null && playing) System.nanoTime() else null
    }

    private fun restartPlayTracking(playing: Boolean) {
        flushPlayTracking(keepRunning = false)
        val track = _currentTrack.value
        playTrackingTrack = track
        playTrackingAccumSec = 0.0
        playTrackingRecorded = false
        playTrackingSegmentStartNanos = if (track != null && playing) System.nanoTime() else null
    }

    private fun notifyMediaSession() {
        onMediaSessionStateChanged?.invoke()
    }

    fun release() {
        cancelSleepTimer()
        stopPeriodicSaveJob()
        onMediaSessionStateChanged = null
        releaseWakeLock()
        focusAndNoisy.unregisterNoisyReceiver()
        focusAndNoisy.unregisterAudioDeviceCallback()
        focusAndNoisy.abandonFocus()
        sessionManager.closeSession()
        replayGainManager.release()
        scope.cancel()
        engine.destroy()
    }

    companion object {
        const val LONG_TRACK_THRESHOLD_SEC = 600.0
    }
}
