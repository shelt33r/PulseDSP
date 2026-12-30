#pragma once

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct PulseDSPContext* PulseDSPHandle;

typedef struct PulseLrcLineC {
    int64_t time_ms; // -1 if unsynced
    char* text;
} PulseLrcLineC;

typedef struct PulseLrcDocumentC {
    int64_t offset_ms;
    int32_t has_synced_timestamps;
    size_t line_count;
    PulseLrcLineC* lines;
} PulseLrcDocumentC;

// --- DSP Pipeline C API (cross-platform handle for Android JNI / C callers) ---
PulseDSPHandle pulse_dsp_create(double sample_rate);
void pulse_dsp_destroy(PulseDSPHandle handle);
void pulse_dsp_set_sample_rate(PulseDSPHandle handle, double sample_rate);
void pulse_dsp_reset(PulseDSPHandle handle);

size_t pulse_dsp_ring_available_read(PulseDSPHandle handle);
size_t pulse_dsp_ring_available_write(PulseDSPHandle handle);
size_t pulse_dsp_ring_write(PulseDSPHandle handle, const float* interleaved_stereo, size_t frames);
void pulse_dsp_ring_clear(PulseDSPHandle handle);

void pulse_dsp_set_speed(PulseDSPHandle handle, float speed);
void pulse_dsp_set_replay_gain_db(PulseDSPHandle handle, float gain_db);
void pulse_dsp_set_compressor_bypass(PulseDSPHandle handle, int32_t bypass);
void pulse_dsp_set_compressor_preset(PulseDSPHandle handle, int32_t preset);
void pulse_dsp_set_compressor_params(PulseDSPHandle handle,
                                     float threshold_db,
                                     float ratio,
                                     float attack_ms,
                                     float release_ms,
                                     float mix);
void pulse_dsp_set_compressor_output_db(PulseDSPHandle handle, float gain_db);
void pulse_dsp_set_compressor_makeup_db(PulseDSPHandle handle, float makeup_db);
void pulse_dsp_set_compressor_sidechain_hpf_hz(PulseDSPHandle handle, float hz);
float pulse_dsp_get_compressor_gr_db(PulseDSPHandle handle);
void pulse_dsp_set_post_eq_output_db(PulseDSPHandle handle, float gain_db);
void pulse_dsp_set_eq_bypass(PulseDSPHandle handle, int32_t bypass);
void pulse_dsp_set_eq_band(PulseDSPHandle handle, size_t band_index, float gain_db);
void pulse_dsp_set_global_bypass(PulseDSPHandle handle, int32_t bypass);
void pulse_dsp_set_limiter_enabled(PulseDSPHandle handle, int32_t enabled);
void pulse_dsp_set_stereo_width(PulseDSPHandle handle, float width);
void pulse_dsp_set_bass_mono_hz(PulseDSPHandle handle, float hz);
void pulse_dsp_set_balance_db(PulseDSPHandle handle, float db);
void pulse_dsp_set_crossfeed_level(PulseDSPHandle handle, float level);
void pulse_dsp_set_auto_gain_match(PulseDSPHandle handle, int32_t enabled);
void pulse_dsp_set_peak_meter_enabled(PulseDSPHandle handle, int32_t enabled);
float pulse_dsp_get_output_peak_db(PulseDSPHandle handle);

size_t pulse_dsp_process_full(PulseDSPHandle handle,
                              float* interleaved_out,
                              size_t frames,
                              double* out_source_frames_consumed);

// --- LRC Parser C API ---
PulseLrcDocumentC pulse_lrc_parse(const char* utf8_content);
void pulse_lrc_free(PulseLrcDocumentC doc);

// --- Loudness Meter C API (ITU-R BS.1770-4 / EBU R128) ---
typedef struct PulseLoudnessMeterContext* PulseLoudnessMeterHandle;

PulseLoudnessMeterHandle pulse_loudness_create(double sample_rate);
void pulse_loudness_destroy(PulseLoudnessMeterHandle handle);
void pulse_loudness_reset(PulseLoudnessMeterHandle handle);
void pulse_loudness_process(PulseLoudnessMeterHandle handle, const float* interleaved_stereo, size_t frames);
float pulse_loudness_get_integrated_lufs(PulseLoudnessMeterHandle handle);
float pulse_loudness_get_sample_peak(PulseLoudnessMeterHandle handle);
float pulse_loudness_compute_gain_db(float lufs, float sample_peak, float target_lufs, float preamp_db);

#ifdef __cplusplus
}
#endif
