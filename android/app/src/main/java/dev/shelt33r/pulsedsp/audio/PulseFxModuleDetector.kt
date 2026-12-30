package dev.shelt33r.pulsedsp.audio

import android.media.audiofx.AudioEffect
import java.util.UUID

/**
 * One-shot detector for the system-wide PulseFX CoreDSP AudioFlinger module
 * (`libpulsefx_effect.so`). Uses zero background polling — called only on
 * playback start or when the DSP settings sheet opens.
 */
object PulseFxModuleDetector {
    val PULSEFX_EFFECT_UUID: UUID = UUID.fromString("b8e4c190-8b2d-11ef-9a21-0242ac120002")

    fun isPulseFxModuleInstalled(): Boolean = runCatching {
        AudioEffect.queryEffects()?.any { it.uuid == PULSEFX_EFFECT_UUID } == true
    }.getOrDefault(false)
}
