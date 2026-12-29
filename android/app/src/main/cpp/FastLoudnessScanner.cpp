#include "SharedLoudnessScanner.hpp"

#include <jni.h>
#include <cstdio>
#include <unistd.h>

// formatType: 1 = mp3, 2 = flac, 3 = wav
extern "C" JNIEXPORT jfloatArray JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeMeasureLoudnessFd(
    JNIEnv* env, jobject /*thiz*/, jint fd, jint formatType) {
    if (fd < 0) return nullptr;
    const int dupFd = dup(fd);
    if (dupFd < 0) return nullptr;
    FILE* fp = fdopen(dupFd, "rb");
    if (!fp) {
        close(dupFd);
        return nullptr;
    }
    // Larger stdio buffer reduces syscall overhead on sequential reads.
    std::setvbuf(fp, nullptr, _IOFBF, 64 * 1024);
    pulsedsp_scanner::seekFile64(fp, 0, SEEK_SET);

    float lufs = -100.0f;
    float peak = 0.0f;
    const bool ok = pulsedsp_scanner::measureLoudnessFile(fp, formatType, lufs, peak);
    std::fclose(fp);
    if (!ok) return nullptr;

    jfloatArray out = env->NewFloatArray(2);
    if (!out) return nullptr;
    jfloat vals[2] = {lufs, peak};
    env->SetFloatArrayRegion(out, 0, 2, vals);
    return out;
}
