package dev.shelt33r.pulsedsp.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper

class AudioFocusAndNoisyManager(
    private val context: Context,
    private val onPauseRequested: () -> Unit,
    private val onResumeRequested: () -> Unit,
    private val onDuckChanged: (Boolean) -> Unit = {},
    private val onOutputRouteChanged: () -> Unit = {}
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var resumeOnFocusGain = false
    private var isDucked = false
    private var noisyRegistered = false
    private var deviceCallbackRegistered = false
    private var ignoreInitialDeviceCallback = true
    private val routeChangedRunnable = Runnable { onOutputRouteChanged() }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            if (ignoreInitialDeviceCallback) {
                ignoreInitialDeviceCallback = false
                return
            }
            if (hasExternalAudioSink(addedDevices)) {
                scheduleRouteChanged()
            }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            if (hasExternalAudioSink(removedDevices)) {
                scheduleRouteChanged()
            }
        }
    }

    private fun hasExternalAudioSink(devices: Array<out AudioDeviceInfo>): Boolean {
        return devices.any {
            it.isSink &&
                it.type != AudioDeviceInfo.TYPE_BUILTIN_EARPIECE &&
                it.type != AudioDeviceInfo.TYPE_TELEPHONY
        }
    }

    private fun scheduleRouteChanged() {
        mainHandler.removeCallbacks(routeChangedRunnable)
        mainHandler.postDelayed(routeChangedRunnable, 180L)
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                resumeOnFocusGain = false
                if (isDucked) {
                    isDucked = false
                    onDuckChanged(false)
                }
                onPauseRequested()
            }
        }
    }

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocusGain = false
                if (isDucked) {
                    isDucked = false
                    onDuckChanged(false)
                }
                onPauseRequested()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                resumeOnFocusGain = true
                if (isDucked) {
                    isDucked = false
                    onDuckChanged(false)
                }
                onPauseRequested()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (!isDucked) {
                    isDucked = true
                    onDuckChanged(true)
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (isDucked) {
                    isDucked = false
                    onDuckChanged(false)
                }
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    onResumeRequested()
                }
            }
        }
    }

    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        )
        .setWillPauseWhenDucked(false)
        .setAcceptsDelayedFocusGain(true)
        .setOnAudioFocusChangeListener(focusChangeListener)
        .build()

    fun requestFocus(): Boolean {
        val res = audioManager.requestAudioFocus(focusRequest)
        return res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    fun abandonFocus() {
        resumeOnFocusGain = false
        if (isDucked) {
            isDucked = false
            onDuckChanged(false)
        }
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    fun registerNoisyReceiver() {
        if (noisyRegistered) return
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(noisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(noisyReceiver, filter)
        }
        noisyRegistered = true
    }

    fun unregisterNoisyReceiver() {
        if (!noisyRegistered) return
        try {
            context.unregisterReceiver(noisyReceiver)
        } catch (_: IllegalArgumentException) {
        }
        noisyRegistered = false
    }

    fun registerAudioDeviceCallback() {
        if (deviceCallbackRegistered) return
        ignoreInitialDeviceCallback = true
        audioManager.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)
        deviceCallbackRegistered = true
    }

    fun unregisterAudioDeviceCallback() {
        mainHandler.removeCallbacks(routeChangedRunnable)
        if (!deviceCallbackRegistered) return
        audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
        deviceCallbackRegistered = false
    }
}
