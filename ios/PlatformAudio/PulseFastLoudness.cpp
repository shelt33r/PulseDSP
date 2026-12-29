#include "PulseFastLoudness.h"
#include "SharedLoudnessScanner.hpp"

#include <cstdio>

extern "C" int pulse_fast_measure_loudness(const char* filePath, int formatType, float* outLufs, float* outPeak) {
    if (!filePath || !outLufs || !outPeak) return 0;
    FILE* fp = std::fopen(filePath, "rb");
    if (!fp) return 0;
    std::setvbuf(fp, nullptr, _IOFBF, 64 * 1024);

    float lufs = -100.0f;
    float peak = 0.0f;
    const bool ok = pulsedsp_scanner::measureLoudnessFile(fp, formatType, lufs, peak);
    std::fclose(fp);
    if (!ok) return 0;

    *outLufs = lufs;
    *outPeak = peak;
    return 1;
}
