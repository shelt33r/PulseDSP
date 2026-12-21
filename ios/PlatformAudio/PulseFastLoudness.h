#pragma once

#ifdef __cplusplus
extern "C" {
#endif

/// Fast in-process ReplayGain loudness measurement using dr_libs (mp3, flac, wav)
/// and CoreDSP's LoudnessMeter.
/// formatType: 1 = mp3, 2 = flac, 3 = wav
/// Returns 1 on success, 0 on unsupported/failed decode.
int pulse_fast_measure_loudness(const char* filePath, int formatType, float* outLufs, float* outPeak);

#ifdef __cplusplus
}
#endif
