package dev.shelt33r.pulsedsp.audio

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.audiofx.AudioEffect

/**
 * Manages a dedicated Android AudioSessionId and broadcasts
 * ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION / ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION
 * so system & root DSP modules (JamesDSP, ViPER4Android, Dolby Atmos) attach automatically.
 */
class AudioEffectSessionManager(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val audioSessionId: Int = audioManager.generateAudioSessionId()
    private var isOpen = false
    var onSessionStateChanged: ((Boolean) -> Unit)? = null

    val isSessionOpen: Boolean
        get() = isOpen

    fun openSession() {
        if (isOpen || audioSessionId == AudioManager.ERROR) return
        val intent = Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION).apply {
            putExtra(AudioEffect.EXTRA_AUDIO_SESSION, audioSessionId)
            putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
            putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
        }
        context.sendBroadcast(intent)
        isOpen = true
        onSessionStateChanged?.invoke(true)
    }

    fun closeSession() {
        if (!isOpen || audioSessionId == AudioManager.ERROR) return
        val intent = Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).apply {
            putExtra(AudioEffect.EXTRA_AUDIO_SESSION, audioSessionId)
            putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
        }
        context.sendBroadcast(intent)
        isOpen = false
        onSessionStateChanged?.invoke(false)
    }
}
