package dev.shelt33r.pulsedsp.audio

import android.content.Context
import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject

enum class AudioBackendOption(val rawValue: Int, val title: String, val subtitle: String) {
    AUTO_AAUDIO(0, "Авто (AAudio)", "Низкая задержка и энергосбережение"),
    COMPAT_OPENSL_ES(1, "OpenSL ES", "Для root-модулей ViPER4Android / Dolby");

    companion object {
        fun fromRaw(raw: Int): AudioBackendOption =
            entries.firstOrNull { it.rawValue == raw } ?: AUTO_AAUDIO
    }
}

enum class ReplayGainMode(val rawValue: Int) {
    OFF(0),
    TRACK(1),
    ALBUM(2);

    companion object {
        fun fromRaw(raw: Int): ReplayGainMode =
            entries.firstOrNull { it.rawValue == raw } ?: OFF
    }
}

enum class PulseFxCompatMode(val rawValue: Int) {
    AUTO_BYPASS(0),
    INDEPENDENT(1);

    companion object {
        fun fromRaw(raw: Int): PulseFxCompatMode =
            entries.firstOrNull { it.rawValue == raw } ?: INDEPENDENT
    }
}

@Immutable
data class CompressorPresetParams(
    val thresholdDb: Float,
    val ratio: Float,
    val attackMs: Float,
    val releaseMs: Float,
    val mix: Float
)

enum class BuiltInCompressorPreset(val rawValue: Int, val title: String) {
    ROUGH_RIDER_PUNCH(0, "RoughRider Punch"),
    WARM_GLUE(1, "Warm Glue"),
    VOCAL_PRESS(2, "Vocal Press"),
    HEAVY_SMASH(3, "Heavy Smash");

    fun defaultParams(): CompressorPresetParams = when (this) {
        ROUGH_RIDER_PUNCH -> CompressorPresetParams(-16f, 2.0f, 50f, 80f, 0.50f)
        WARM_GLUE -> CompressorPresetParams(-14f, 2.5f, 20f, 140f, 0.80f)
        VOCAL_PRESS -> CompressorPresetParams(-18f, 3.5f, 8f, 100f, 0.90f)
        HEAVY_SMASH -> CompressorPresetParams(-22f, 7.0f, 3f, 60f, 0.90f)
    }

    companion object {
        fun fromRaw(raw: Int): BuiltInCompressorPreset =
            entries.firstOrNull { it.rawValue == raw } ?: ROUGH_RIDER_PUNCH
    }
}

@Immutable
data class DSPSettings(
    val speed: Float = 1.00f,
    val compressorPreset: BuiltInCompressorPreset = BuiltInCompressorPreset.ROUGH_RIDER_PUNCH,
    val compressorBypass: Boolean = false,
    val compressorThresholdDb: Float = -16.0f,
    val compressorRatio: Float = 2.0f,
    val compressorAttackMs: Float = 50.0f,
    val compressorReleaseMs: Float = 80.0f,
    val compressorMakeupDb: Float = 4.0f,
    val compressorSidechainHpfHz: Float = 160.0f,
    val compressorMix: Float = 0.50f,
    val compressorOutputDb: Float = -2.5f,
    val postEqOutputDb: Float = 0.0f,
    val eqBypass: Boolean = false,
    val eqAutoPreamp: Boolean = false,
    val eqBands: List<Float> = List(10) { 0.0f },
    val limiterEnabled: Boolean = false,
    val stereoWidth: Float = 1.00f,
    val bassMonoHz: Float = 0.0f,
    val balanceDb: Float = 0.0f,
    val crossfeedLevel: Float = 0.0f,
    val autoGainMatch: Boolean = false,
    val replayGainMode: ReplayGainMode = ReplayGainMode.OFF,
    val replayGainPreampDb: Float = 0.0f,
    val globalBypass: Boolean = false,
    val audioBackend: AudioBackendOption = AudioBackendOption.AUTO_AAUDIO,
    val pulseFxCompatMode: PulseFxCompatMode = PulseFxCompatMode.INDEPENDENT
) {
    val isEqFlat: Boolean
        get() = eqBands.all { kotlin.math.abs(it) < 0.05f }

    val eqAutoPreampDb: Float
        get() = if (eqAutoPreamp && !eqBypass) -(eqBands.maxOrNull()?.coerceAtLeast(0f) ?: 0f) else 0f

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
                val preset = BuiltInCompressorPreset.fromRaw(obj.optInt("compressorPreset", 0))
                val defaults = preset.defaultParams()
                val bandsArr = obj.optJSONArray("eqBands")
                val bands = if (bandsArr != null && bandsArr.length() == 10) {
                    List(10) { i -> bandsArr.optDouble(i, 0.0).toFloat().coerceIn(-12f, 12f) }
                } else {
                    List(10) { 0.0f }
                }
                val rawSpeed = obj.optDouble("speed", 1.0).toFloat()
                val safeSpeed = if (rawSpeed.isFinite()) rawSpeed.coerceIn(0.50f, 2.00f) else 1.0f
                DSPSettings(
                    speed = safeSpeed,
                    compressorPreset = preset,
                    compressorBypass = obj.optBoolean("compressorBypass", false),
                    compressorThresholdDb = obj.optDouble("compressorThresholdDb", defaults.thresholdDb.toDouble()).toFloat().coerceIn(-40f, 0f),
                    compressorRatio = obj.optDouble("compressorRatio", defaults.ratio.toDouble()).toFloat().coerceIn(1f, 20f),
                    compressorAttackMs = obj.optDouble("compressorAttackMs", defaults.attackMs.toDouble()).toFloat().coerceIn(1f, 100f),
                    compressorReleaseMs = obj.optDouble("compressorReleaseMs", defaults.releaseMs.toDouble()).toFloat().coerceIn(10f, 500f),
                    compressorMakeupDb = obj.optDouble("compressorMakeupDb", 4.0).toFloat().coerceIn(-12f, 24f),
                    compressorSidechainHpfHz = obj.optDouble("compressorSidechainHpfHz", 160.0).toFloat().coerceIn(20f, 500f),
                    compressorMix = obj.optDouble("compressorMix", defaults.mix.toDouble()).toFloat().coerceIn(0f, 1f),
                    compressorOutputDb = obj.optDouble("compressorOutputDb", -2.5).toFloat().coerceIn(-18f, 12f),
                    postEqOutputDb = obj.optDouble("postEqOutputDb", 0.0).toFloat().coerceIn(-18f, 12f),
                    eqBypass = obj.optBoolean("eqBypass", false),
                    eqAutoPreamp = obj.optBoolean("eqAutoPreamp", false),
                    eqBands = bands,
                    limiterEnabled = obj.optBoolean("limiterEnabled", false),
                    stereoWidth = obj.optDouble("stereoWidth", 1.0).toFloat().let { if (it.isFinite()) it.coerceIn(0f, 2f) else 1.0f },
                    bassMonoHz = obj.optDouble("bassMonoHz", 0.0).toFloat().let {
                        if (!it.isFinite() || it < 20f) 0f else it.coerceIn(60f, 200f)
                    },
                    balanceDb = obj.optDouble("balanceDb", 0.0).toFloat().let { if (it.isFinite()) it.coerceIn(-6f, 6f) else 0f },
                    crossfeedLevel = obj.optDouble("crossfeedLevel", 0.0).toFloat().let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f },
                    autoGainMatch = obj.optBoolean("autoGainMatch", false),
                    replayGainMode = ReplayGainMode.fromRaw(obj.optInt("replayGainMode", 0)),
                    replayGainPreampDb = obj.optDouble("replayGainPreampDb", 0.0).toFloat().let { if (it.isFinite()) it.coerceIn(-12f, 12f) else 0f },
                    globalBypass = obj.optBoolean("globalBypass", false),
                    audioBackend = AudioBackendOption.fromRaw(obj.optInt("audioBackend", 0)),
                    pulseFxCompatMode = PulseFxCompatMode.fromRaw(obj.optInt("pulseFxCompatMode", PulseFxCompatMode.INDEPENDENT.rawValue))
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
            put("compressorThresholdDb", compressorThresholdDb.toDouble())
            put("compressorRatio", compressorRatio.toDouble())
            put("compressorAttackMs", compressorAttackMs.toDouble())
            put("compressorReleaseMs", compressorReleaseMs.toDouble())
            put("compressorMakeupDb", compressorMakeupDb.toDouble())
            put("compressorSidechainHpfHz", compressorSidechainHpfHz.toDouble())
            put("compressorMix", compressorMix.toDouble())
            put("compressorOutputDb", compressorOutputDb.toDouble())
            put("postEqOutputDb", postEqOutputDb.toDouble())
            put("eqBypass", eqBypass)
            put("eqAutoPreamp", eqAutoPreamp)
            put("eqBands", JSONArray().apply { eqBands.forEach { put(it.toDouble()) } })
            put("limiterEnabled", limiterEnabled)
            put("stereoWidth", stereoWidth.toDouble())
            put("bassMonoHz", bassMonoHz.toDouble())
            put("balanceDb", balanceDb.toDouble())
            put("crossfeedLevel", crossfeedLevel.toDouble())
            put("autoGainMatch", autoGainMatch)
            put("replayGainMode", replayGainMode.rawValue)
            put("replayGainPreampDb", replayGainPreampDb.toDouble())
            put("globalBypass", globalBypass)
            put("audioBackend", audioBackend.rawValue)
            put("pulseFxCompatMode", pulseFxCompatMode.rawValue)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_JSON, obj.toString())
            .apply()
    }
}
