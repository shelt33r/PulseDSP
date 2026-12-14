package dev.shelt33r.pulsedsp.audio

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class AudioBackendOption(val rawValue: Int, val title: String, val subtitle: String) {
    AUTO_AAUDIO(0, "Авто (AAudio)", "Низкая задержка и энергосбережение"),
    COMPAT_OPENSL_ES(1, "Совместимость (OpenSL ES)", "Для root-модулей ViPER4Android / Dolby");

    companion object {
        fun fromRaw(raw: Int): AudioBackendOption =
            entries.firstOrNull { it.rawValue == raw } ?: AUTO_AAUDIO
    }
}

enum class BuiltInCompressorPreset(val rawValue: Int, val title: String) {
    ROUGH_RIDER_PUNCH(0, "RoughRider Punch"),
    WARM_GLUE(1, "Warm Glue"),
    VOCAL_PRESS(2, "Vocal Press"),
    HEAVY_SMASH(3, "Heavy Smash");

    companion object {
        fun fromRaw(raw: Int): BuiltInCompressorPreset =
            entries.firstOrNull { it.rawValue == raw } ?: ROUGH_RIDER_PUNCH
    }
}

data class DSPSettings(
    val speed: Float = 1.00f,
    val compressorPreset: BuiltInCompressorPreset = BuiltInCompressorPreset.ROUGH_RIDER_PUNCH,
    val compressorBypass: Boolean = false,
    val compressorOutputDb: Float = 0.0f,
    val eqBypass: Boolean = false,
    val eqBands: List<Float> = List(10) { 0.0f },
    val limiterEnabled: Boolean = true,
    val audioBackend: AudioBackendOption = AudioBackendOption.AUTO_AAUDIO
) {
    val isEqFlat: Boolean
        get() = eqBands.all { kotlin.math.abs(it) < 0.05f }

    companion object {
        private const val PREFS_NAME = "pulsedsp_dsp_prefs"
        private const val KEY_JSON = "settings_v1"

        val eqFrequencies: List<String> = listOf(
            "32", "64", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"
        )

        fun load(context: Context): DSPSettings {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_JSON, null) ?: return DSPSettings()
            return try {
                val obj = JSONObject(raw)
                val bandsArr = obj.optJSONArray("eqBands")
                val bands = if (bandsArr != null && bandsArr.length() == 10) {
                    List(10) { i -> bandsArr.optDouble(i, 0.0).toFloat().coerceIn(-12f, 12f) }
                } else {
                    List(10) { 0.0f }
                }
                DSPSettings(
                    speed = obj.optDouble("speed", 1.0).toFloat().coerceIn(0.50f, 2.00f),
                    compressorPreset = BuiltInCompressorPreset.fromRaw(obj.optInt("compressorPreset", 0)),
                    compressorBypass = obj.optBoolean("compressorBypass", false),
                    compressorOutputDb = obj.optDouble("compressorOutputDb", 0.0).toFloat().coerceIn(-18f, 12f),
                    eqBypass = obj.optBoolean("eqBypass", false),
                    eqBands = bands,
                    limiterEnabled = obj.optBoolean("limiterEnabled", true),
                    audioBackend = AudioBackendOption.fromRaw(obj.optInt("audioBackend", 0))
                )
            } catch (_: Throwable) {
                DSPSettings()
            }
        }
    }

    fun save(context: Context) {
        val obj = JSONObject().apply {
            put("speed", speed.toDouble())
            put("compressorPreset", compressorPreset.rawValue)
            put("compressorBypass", compressorBypass)
            put("compressorOutputDb", compressorOutputDb.toDouble())
            put("eqBypass", eqBypass)
            put("eqBands", JSONArray().apply { eqBands.forEach { put(it.toDouble()) } })
            put("limiterEnabled", limiterEnabled)
            put("audioBackend", audioBackend.rawValue)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_JSON, obj.toString())
            .apply()
    }
}
