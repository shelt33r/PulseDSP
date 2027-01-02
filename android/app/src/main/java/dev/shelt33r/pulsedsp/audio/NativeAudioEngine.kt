package dev.shelt33r.pulsedsp.audio

import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor

data class NativeLrcLine(
    val timeMs: Long,
    val text: String
)

class NativeAudioEngine(
    sessionId: Int,
    useOpenSLES: Boolean
) {
    companion object {
        init {
            System.loadLibrary("pulsedsp_native")
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var nativeHandle: Long = nativeCreate(sessionId, useOpenSLES)

    var onTrackFinished: (() -> Unit)? = null
    var onSeekCompleted: ((Double) -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    init {
        if (nativeHandle != 0L) {
            nativeSetCallbackTarget(nativeHandle, this)
        }
    }

    fun destroy() {
        val handle = nativeHandle
        if (handle != 0L) {
            nativeHandle = 0L
            nativeSetCallbackTarget(handle, null)
            nativeDestroy(handle)
        }
    }

    fun loadFd(
        fd: Int,
        offset: Long = 0L,
        length: Long = -1L,
        autoPlay: Boolean = true,
        initialPositionSec: Double = 0.0
    ): Boolean {
        val handle = nativeHandle
        if (handle == 0L) {
            runCatching { ParcelFileDescriptor.adoptFd(fd).close() }
            return false
        }
        return nativeLoadFd(handle, fd, offset, length, autoPlay, initialPositionSec)
    }

    fun play() {
        val handle = nativeHandle
        if (handle != 0L) nativePlay(handle)
    }

    fun pause() {
        val handle = nativeHandle
        if (handle != 0L) nativePause(handle)
    }

    fun stop() {
        val handle = nativeHandle
        if (handle != 0L) nativeStop(handle)
    }

    fun seekToSeconds(seconds: Double) {
        val handle = nativeHandle
        if (handle != 0L) nativeSeek(handle, seconds)
    }

    val currentPositionSeconds: Double
        get() = if (nativeHandle != 0L) nativeGetPositionSeconds(nativeHandle) else 0.0

    val durationSeconds: Double
        get() = if (nativeHandle != 0L) nativeGetDurationSeconds(nativeHandle) else 0.0

    val isPlaying: Boolean
        get() = if (nativeHandle != 0L) nativeIsPlaying(nativeHandle) else false

    val hardwareSampleRate: Double
        get() = if (nativeHandle != 0L) nativeGetHardwareSampleRate(nativeHandle) else 48000.0

    val sourceSampleRate: Double
        get() = if (nativeHandle != 0L) nativeGetSourceSampleRate(nativeHandle) else 44100.0

    val actualBufferMs: Double
        get() = if (nativeHandle != 0L) nativeGetActualBufferMs(nativeHandle) else 23.0

    fun getOutputLatencyMs(): Double =
        if (nativeHandle != 0L) nativeGetOutputLatencyMs(nativeHandle) else 0.0

    fun refreshOutputLatency(): Double =
        if (nativeHandle != 0L) nativeRefreshOutputLatency(nativeHandle) else 0.0

    fun setExternalEffectSessionState(active: Boolean, extraLatencyMs: Double = 0.0) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetExternalEffectSessionState(handle, active, extraLatencyMs)
    }

    val activeAudioApi: Int
        get() = if (nativeHandle != 0L) nativeGetActiveAudioApi(nativeHandle) else 0

    fun setBackgroundMode(isBackground: Boolean) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetBackgroundMode(handle, isBackground)
    }

    fun setPowerSavingMode(enabled: Boolean) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetPowerSavingMode(handle, enabled)
    }

    fun setDeepBufferInBackground(enabled: Boolean) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetDeepBufferInBackground(handle, enabled)
    }

    fun setAudioBackend(useOpenSLES: Boolean) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetAudioBackend(handle, useOpenSLES)
    }

    fun onAudioOutputRouteChanged() {
        val handle = nativeHandle
        if (handle != 0L) nativeOnAudioOutputRouteChanged(handle)
    }

    fun setSpeed(speed: Float) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetSpeed(handle, speed)
    }

    fun setCompressorBypass(bypass: Boolean) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetCompressorBypass(handle, bypass)
    }

    fun setCompressorPreset(presetIndex: Int) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetCompressorPreset(handle, presetIndex)
    }

    fun setCompressorParams(
        thresholdDb: Float,
        ratio: Float,
        attackMs: Float,
        releaseMs: Float,
        mix: Float
    ) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetCompressorParams(handle, thresholdDb, ratio, attackMs, releaseMs, mix)
    }

    fun setCompressorOutputDb(gainDb: Float) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetCompressorOutputDb(handle, gainDb)
    }

    fun setCompressorMakeupDb(makeupDb: Float) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetCompressorMakeupDb(handle, makeupDb)
    }

    fun setCompressorSidechainHpfHz(hz: Float) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetCompressorSidechainHpfHz(handle, hz)
    }

    fun getCompressorGainReductionDb(): Float {
        val handle = nativeHandle
        return if (handle != 0L) nativeGetCompressorGainReductionDb(handle) else 0f
    }

    fun setPeakMeterEnabled(enabled: Boolean) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetPeakMeterEnabled(handle, enabled)
    }

    fun getOutputPeakDb(): Float {
        val handle = nativeHandle
        return if (handle != 0L) nativeGetOutputPeakDb(handle) else -96f
    }

    fun setPostEqOutputDb(gainDb: Float) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetPostEqOutputDb(handle, gainDb)
    }

    fun setEqBypass(bypass: Boolean) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetEqBypass(handle, bypass)
    }

    fun setEqBand(bandIndex: Int, gainDb: Float) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetEqBand(handle, bandIndex, gainDb)
    }

    fun setGlobalBypass(bypass: Boolean) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetGlobalBypass(handle, bypass)
    }

    fun setLimiterEnabled(enabled: Boolean) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetLimiterEnabled(handle, enabled)
    }

    fun setStereoWidth(width: Float) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetStereoWidth(handle, width)
    }

    fun setBassMonoHz(hz: Float) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetBassMonoHz(handle, hz)
    }

    fun setBalanceDb(db: Float) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetBalanceDb(handle, db)
    }

    fun setCrossfeedLevel(level: Float) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetCrossfeedLevel(handle, level)
    }

    fun setAutoGainMatch(enabled: Boolean) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetAutoGainMatch(handle, enabled)
    }

    fun setReplayGainDb(gainDb: Float) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetReplayGainDb(handle, gainDb)
    }

    fun setFadeMultiplier(multiplier: Float) {
        val handle = nativeHandle
        if (handle != 0L) nativeSetFadeMultiplier(handle, multiplier)
    }

    fun loudnessCreate(sampleRate: Double): Long = nativeLoudnessCreate(sampleRate)
    fun loudnessDestroy(handle: Long) { if (handle != 0L) nativeLoudnessDestroy(handle) }
    fun loudnessSetSampleRate(handle: Long, sampleRate: Double) {
        if (handle != 0L && sampleRate >= 8000.0) nativeLoudnessSetSampleRate(handle, sampleRate)
    }
    fun loudnessProcess(handle: Long, pcmInterleaved: FloatArray, frames: Int) {
        if (handle != 0L && frames > 0) nativeLoudnessProcess(handle, pcmInterleaved, frames)
    }
    fun loudnessProcessDirect(
        handle: Long,
        buffer: java.nio.ByteBuffer,
        offsetBytes: Int,
        sizeBytes: Int,
        channels: Int,
        isFloat: Boolean
    ) {
        if (handle != 0L && buffer.isDirect && offsetBytes >= 0 && sizeBytes > 0 && channels > 0) {
            nativeLoudnessProcessDirect(handle, buffer, offsetBytes, sizeBytes, channels, isFloat)
        }
    }
    fun loudnessGetIntegratedLufs(handle: Long): Float =
        if (handle != 0L) nativeLoudnessGetIntegratedLufs(handle) else -100f
    fun loudnessGetSamplePeak(handle: Long): Float =
        if (handle != 0L) nativeLoudnessGetSamplePeak(handle) else 0f
    fun loudnessComputeGainDb(lufs: Float, samplePeak: Float, targetLufs: Float = -14f, preampDb: Float = 0f): Float =
        nativeLoudnessComputeGainDb(lufs, samplePeak, targetLufs, preampDb)

    /** Fast in-process dr_mp3/dr_flac/dr_wav loudness scan directly from file descriptor (formatType: 1=mp3, 2=flac, 3=wav). */
    fun measureLoudnessFd(fd: Int, formatType: Int): FloatArray? =
        if (fd >= 0 && formatType in 1..3) nativeMeasureLoudnessFd(fd, formatType) else null

    fun parseLrc(content: String): Array<NativeLrcLine> = nativeParseLrc(content)

    // Called from C++ decoder thread via JNI
    @Suppress("unused")
    private fun onNativeTrackFinished() {
        mainHandler.post { onTrackFinished?.invoke() }
    }

    // Called from C++ decoder thread via JNI
    @Suppress("unused")
    private fun onNativeSeekCompleted(positionSeconds: Double) {
        mainHandler.post { onSeekCompleted?.invoke(positionSeconds) }
    }

    // Called from C++ decoder thread via JNI
    @Suppress("unused")
    private fun onNativeError(message: String) {
        mainHandler.post { onError?.invoke(message) }
    }

    private external fun nativeCreate(sessionId: Int, useOpenSLES: Boolean): Long
    private external fun nativeDestroy(handle: Long)
    private external fun nativeSetCallbackTarget(handle: Long, target: Any?)

    private external fun nativeLoadFd(handle: Long, fd: Int, offset: Long, length: Long, autoPlay: Boolean, initialPositionSec: Double): Boolean
    private external fun nativePlay(handle: Long)
    private external fun nativePause(handle: Long)
    private external fun nativeStop(handle: Long)
    private external fun nativeSeek(handle: Long, seconds: Double)

    private external fun nativeGetPositionSeconds(handle: Long): Double
    private external fun nativeGetDurationSeconds(handle: Long): Double
    private external fun nativeIsPlaying(handle: Long): Boolean
    private external fun nativeGetHardwareSampleRate(handle: Long): Double
    private external fun nativeGetSourceSampleRate(handle: Long): Double
    private external fun nativeGetActualBufferMs(handle: Long): Double
    private external fun nativeGetOutputLatencyMs(handle: Long): Double
    private external fun nativeRefreshOutputLatency(handle: Long): Double
    private external fun nativeSetExternalEffectSessionState(handle: Long, active: Boolean, extraLatencyMs: Double)
    private external fun nativeGetActiveAudioApi(handle: Long): Int

    private external fun nativeSetBackgroundMode(handle: Long, isBackground: Boolean)
    private external fun nativeSetPowerSavingMode(handle: Long, enabled: Boolean)
    private external fun nativeSetDeepBufferInBackground(handle: Long, enabled: Boolean)
    private external fun nativeSetAudioBackend(handle: Long, useOpenSLES: Boolean)
    private external fun nativeOnAudioOutputRouteChanged(handle: Long)

    private external fun nativeSetSpeed(handle: Long, speed: Float)
    private external fun nativeSetCompressorBypass(handle: Long, bypass: Boolean)
    private external fun nativeSetCompressorPreset(handle: Long, presetIndex: Int)
    private external fun nativeSetCompressorParams(
        handle: Long,
        thresholdDb: Float,
        ratio: Float,
        attackMs: Float,
        releaseMs: Float,
        mix: Float
    )
    private external fun nativeSetCompressorOutputDb(handle: Long, gainDb: Float)
    private external fun nativeSetCompressorMakeupDb(handle: Long, makeupDb: Float)
    private external fun nativeSetCompressorSidechainHpfHz(handle: Long, hz: Float)
    private external fun nativeGetCompressorGainReductionDb(handle: Long): Float
    private external fun nativeSetPeakMeterEnabled(handle: Long, enabled: Boolean)
    private external fun nativeGetOutputPeakDb(handle: Long): Float
    private external fun nativeSetPostEqOutputDb(handle: Long, gainDb: Float)
    private external fun nativeSetEqBypass(handle: Long, bypass: Boolean)
    private external fun nativeSetEqBand(handle: Long, bandIndex: Int, gainDb: Float)
    private external fun nativeSetGlobalBypass(handle: Long, bypass: Boolean)
    private external fun nativeSetLimiterEnabled(handle: Long, enabled: Boolean)
    private external fun nativeSetStereoWidth(handle: Long, width: Float)
    private external fun nativeSetBassMonoHz(handle: Long, hz: Float)
    private external fun nativeSetBalanceDb(handle: Long, db: Float)
    private external fun nativeSetCrossfeedLevel(handle: Long, level: Float)
    private external fun nativeSetAutoGainMatch(handle: Long, enabled: Boolean)
    private external fun nativeSetReplayGainDb(handle: Long, gainDb: Float)
    private external fun nativeSetFadeMultiplier(handle: Long, multiplier: Float)
    private external fun nativeLoudnessCreate(sampleRate: Double): Long
    private external fun nativeLoudnessDestroy(handle: Long)
    private external fun nativeLoudnessSetSampleRate(handle: Long, sampleRate: Double)
    private external fun nativeLoudnessProcess(handle: Long, pcmInterleaved: FloatArray, frames: Int)
    private external fun nativeLoudnessProcessDirect(
        handle: Long,
        buffer: java.nio.ByteBuffer,
        offsetBytes: Int,
        sizeBytes: Int,
        channels: Int,
        isFloat: Boolean
    )
    private external fun nativeLoudnessGetIntegratedLufs(handle: Long): Float
    private external fun nativeLoudnessGetSamplePeak(handle: Long): Float
    private external fun nativeLoudnessComputeGainDb(lufs: Float, samplePeak: Float, targetLufs: Float, preampDb: Float): Float
    private external fun nativeMeasureLoudnessFd(fd: Int, formatType: Int): FloatArray?

    private external fun nativeParseLrc(content: String): Array<NativeLrcLine>
}
