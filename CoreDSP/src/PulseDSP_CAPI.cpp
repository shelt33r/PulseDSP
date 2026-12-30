#include "PulseDSP/PulseDSP_CAPI.h"
#include "PulseDSP/DSPPipeline.hpp"
#include "PulseDSP/LoudnessMeter.hpp"
#include "PulseDSP/LrcParser.hpp"
#include <cstdlib>
#include <cstring>

struct PulseDSPContext {
    pulsedsp::DSPPipeline pipeline;
};

extern "C" {

PulseDSPHandle pulse_dsp_create(double sample_rate) {
    auto* ctx = new PulseDSPContext();
    ctx->pipeline.setSampleRate(sample_rate);
    return ctx;
}

void pulse_dsp_destroy(PulseDSPHandle handle) {
    delete handle;
}

void pulse_dsp_set_sample_rate(PulseDSPHandle handle, double sample_rate) {
    if (handle) {
        handle->pipeline.setSampleRate(sample_rate);
    }
}

void pulse_dsp_reset(PulseDSPHandle handle) {
    if (handle) {
        handle->pipeline.resetDSPState();
    }
}

size_t pulse_dsp_ring_available_read(PulseDSPHandle handle) {
    return handle ? handle->pipeline.ringBuffer().availableRead() : 0;
}

size_t pulse_dsp_ring_available_write(PulseDSPHandle handle) {
    return handle ? handle->pipeline.ringBuffer().availableWrite() : 0;
}

size_t pulse_dsp_ring_write(PulseDSPHandle handle, const float* interleaved_stereo, size_t frames) {
    return handle ? handle->pipeline.ringBuffer().write(interleaved_stereo, frames) : 0;
}

void pulse_dsp_ring_clear(PulseDSPHandle handle) {
    if (handle) {
        handle->pipeline.ringBuffer().clear();
    }
}

void pulse_dsp_set_speed(PulseDSPHandle handle, float speed) {
    if (handle) {
        handle->pipeline.setSpeed(speed);
    }
}

void pulse_dsp_set_replay_gain_db(PulseDSPHandle handle, float gain_db) {
    if (handle) {
        handle->pipeline.setReplayGainDb(gain_db);
    }
}

void pulse_dsp_set_compressor_bypass(PulseDSPHandle handle, int32_t bypass) {
    if (handle) {
        handle->pipeline.setCompressorBypass(bypass != 0);
    }
}

void pulse_dsp_set_compressor_preset(PulseDSPHandle handle, int32_t preset) {
    if (handle) {
        handle->pipeline.setCompressorPreset(static_cast<pulsedsp::CompressorPreset>(preset));
    }
}

void pulse_dsp_set_compressor_params(PulseDSPHandle handle,
                                     float threshold_db,
                                     float ratio,
                                     float attack_ms,
                                     float release_ms,
                                     float mix) {
    if (handle) {
        handle->pipeline.setCompressorParams(threshold_db, ratio, attack_ms, release_ms, mix);
    }
}

void pulse_dsp_set_compressor_output_db(PulseDSPHandle handle, float gain_db) {
    if (handle) {
        handle->pipeline.setCompressorOutputGainDb(gain_db);
    }
}

void pulse_dsp_set_compressor_makeup_db(PulseDSPHandle handle, float makeup_db) {
    if (handle) {
        handle->pipeline.setCompressorMakeupDb(makeup_db);
    }
}

void pulse_dsp_set_compressor_sidechain_hpf_hz(PulseDSPHandle handle, float hz) {
    if (handle) {
        handle->pipeline.setCompressorSidechainHpfHz(hz);
    }
}

float pulse_dsp_get_compressor_gr_db(PulseDSPHandle handle) {
    return handle ? handle->pipeline.getCompressorGainReductionDb() : 0.0f;
}

void pulse_dsp_set_peak_meter_enabled(PulseDSPHandle handle, int32_t enabled) {
    if (handle) {
        handle->pipeline.setPeakMeterEnabled(enabled != 0);
    }
}

float pulse_dsp_get_output_peak_db(PulseDSPHandle handle) {
    return handle ? handle->pipeline.getOutputPeakDb() : -96.0f;
}

void pulse_dsp_set_post_eq_output_db(PulseDSPHandle handle, float gain_db) {
    if (handle) {
        handle->pipeline.setPostEqOutputGainDb(gain_db);
    }
}

void pulse_dsp_set_eq_bypass(PulseDSPHandle handle, int32_t bypass) {
    if (handle) {
        handle->pipeline.setEQBypass(bypass != 0);
    }
}

void pulse_dsp_set_eq_band(PulseDSPHandle handle, size_t band_index, float gain_db) {
    if (handle) {
        handle->pipeline.setEQBandGain(band_index, gain_db);
    }
}

void pulse_dsp_set_global_bypass(PulseDSPHandle handle, int32_t bypass) {
    if (handle) {
        handle->pipeline.setGlobalBypass(bypass != 0);
    }
}

void pulse_dsp_set_limiter_enabled(PulseDSPHandle handle, int32_t enabled) {
    if (handle) {
        handle->pipeline.setLimiterEnabled(enabled != 0);
    }
}

void pulse_dsp_set_stereo_width(PulseDSPHandle handle, float width) {
    if (handle) {
        handle->pipeline.setStereoWidth(width);
    }
}

void pulse_dsp_set_bass_mono_hz(PulseDSPHandle handle, float hz) {
    if (handle) {
        handle->pipeline.setBassMonoHz(hz);
    }
}

void pulse_dsp_set_balance_db(PulseDSPHandle handle, float db) {
    if (handle) {
        handle->pipeline.setBalanceDb(db);
    }
}

void pulse_dsp_set_crossfeed_level(PulseDSPHandle handle, float level) {
    if (handle) {
        handle->pipeline.setCrossfeedLevel(level);
    }
}

void pulse_dsp_set_auto_gain_match(PulseDSPHandle handle, int32_t enabled) {
    if (handle) {
        handle->pipeline.setAutoGainMatch(enabled != 0);
    }
}

size_t pulse_dsp_process_full(PulseDSPHandle handle,
                              float* interleaved_out,
                              size_t frames,
                              double* out_source_frames_consumed) {
    if (!handle || !interleaved_out || frames == 0) {
        if (out_source_frames_consumed) *out_source_frames_consumed = 0.0;
        return 0;
    }
    double consumed = 0.0;
    const size_t produced = handle->pipeline.processFull(interleaved_out, frames, consumed);
    if (out_source_frames_consumed) {
        *out_source_frames_consumed = consumed;
    }
    return produced;
}

PulseLrcDocumentC pulse_lrc_parse(const char* utf8_content) {
    PulseLrcDocumentC out{};
    if (!utf8_content) {
        return out;
    }
    const pulsedsp::LrcDocument doc = pulsedsp::LrcParser::parse(std::string(utf8_content));
    out.offset_ms = doc.offsetMs;
    out.has_synced_timestamps = doc.hasSyncedTimestamps ? 1 : 0;
    out.line_count = doc.lines.size();
    if (out.line_count > 0) {
        out.lines = static_cast<PulseLrcLineC*>(std::calloc(out.line_count, sizeof(PulseLrcLineC)));
        if (!out.lines) {
            return PulseLrcDocumentC{};
        }
        for (size_t i = 0; i < out.line_count; ++i) {
            out.lines[i].time_ms = doc.lines[i].timeMs;
            const size_t len = doc.lines[i].text.size();
            out.lines[i].text = static_cast<char*>(std::malloc(len + 1));
            if (!out.lines[i].text) {
                pulse_lrc_free(out);
                return PulseLrcDocumentC{};
            }
            std::memcpy(out.lines[i].text, doc.lines[i].text.c_str(), len + 1);
        }
    }
    return out;
}

void pulse_lrc_free(PulseLrcDocumentC doc) {
    if (doc.lines) {
        for (size_t i = 0; i < doc.line_count; ++i) {
            std::free(doc.lines[i].text);
        }
        std::free(doc.lines);
    }
}

struct PulseLoudnessMeterContext {
    pulsedsp::LoudnessMeter meter;
    explicit PulseLoudnessMeterContext(double sr) : meter(sr) {}
};

PulseLoudnessMeterHandle pulse_loudness_create(double sample_rate) {
    return new PulseLoudnessMeterContext(sample_rate);
}

void pulse_loudness_destroy(PulseLoudnessMeterHandle handle) {
    delete handle;
}

void pulse_loudness_reset(PulseLoudnessMeterHandle handle) {
    if (handle) {
        handle->meter.reset();
    }
}

void pulse_loudness_process(PulseLoudnessMeterHandle handle, const float* interleaved_stereo, size_t frames) {
    if (handle) {
        handle->meter.process(interleaved_stereo, frames);
    }
}

float pulse_loudness_get_integrated_lufs(PulseLoudnessMeterHandle handle) {
    return handle ? handle->meter.integratedLufs() : pulsedsp::LoudnessMeter::kMinValidLufs;
}

float pulse_loudness_get_sample_peak(PulseLoudnessMeterHandle handle) {
    return handle ? handle->meter.samplePeak() : 0.0f;
}

float pulse_loudness_compute_gain_db(float lufs, float sample_peak, float target_lufs, float preamp_db) {
    return pulsedsp::LoudnessMeter::computeGainDb(lufs, sample_peak, target_lufs, preamp_db);
}

} // extern "C"
