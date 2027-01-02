#include "OboeAudioEngine.h"
#include "PulseDSP/LoudnessMeter.hpp"
#include "PulseDSP/LrcParser.hpp"
#include <jni.h>
#include <memory>
#include <mutex>
#include <string>
#include <unistd.h>

using pulsedsp_android::OboeAudioEngine;

namespace {
JavaVM* gJavaVm = nullptr;

jstring utf8ToJString(JNIEnv* env, const std::string& utf8) {
    if (!env) return nullptr;
    std::u16string u16;
    u16.reserve(utf8.size());
    const unsigned char* s = reinterpret_cast<const unsigned char*>(utf8.data());
    const size_t n = utf8.size();
    size_t i = 0;
    while (i < n) {
        uint32_t cp = 0xFFFD;
        const unsigned char b0 = s[i];
        if (b0 < 0x80) {
            cp = b0;
            i += 1;
        } else if ((b0 & 0xE0) == 0xC0 && i + 1 < n && (s[i + 1] & 0xC0) == 0x80) {
            cp = ((b0 & 0x1F) << 6) | (s[i + 1] & 0x3F);
            if (cp < 0x80) cp = 0xFFFD;
            i += 2;
        } else if ((b0 & 0xF0) == 0xE0 && i + 2 < n &&
                   (s[i + 1] & 0xC0) == 0x80 && (s[i + 2] & 0xC0) == 0x80) {
            cp = ((b0 & 0x0F) << 12) | ((s[i + 1] & 0x3F) << 6) | (s[i + 2] & 0x3F);
            if (cp < 0x800 || (cp >= 0xD800 && cp <= 0xDFFF)) cp = 0xFFFD;
            i += 3;
        } else if ((b0 & 0xF8) == 0xF0 && i + 3 < n &&
                   (s[i + 1] & 0xC0) == 0x80 && (s[i + 2] & 0xC0) == 0x80 && (s[i + 3] & 0xC0) == 0x80) {
            cp = ((b0 & 0x07) << 18) | ((s[i + 1] & 0x3F) << 12) |
                 ((s[i + 2] & 0x3F) << 6) | (s[i + 3] & 0x3F);
            if (cp < 0x10000 || cp > 0x10FFFF) cp = 0xFFFD;
            i += 4;
        } else {
            i += 1;
        }
        if (cp <= 0xFFFF) {
            u16.push_back(static_cast<char16_t>(cp));
        } else {
            cp -= 0x10000;
            u16.push_back(static_cast<char16_t>(0xD800 + (cp >> 10)));
            u16.push_back(static_cast<char16_t>(0xDC00 + (cp & 0x3FF)));
        }
    }
    return env->NewString(reinterpret_cast<const jchar*>(u16.data()), static_cast<jsize>(u16.size()));
}

struct JniCallbackHolder {
    jobject globalRef{nullptr};
    jmethodID onTrackFinishedMethod{nullptr};
    jmethodID onSeekCompletedMethod{nullptr};
    jmethodID onErrorMethod{nullptr};

    ~JniCallbackHolder() {
        if (globalRef && gJavaVm) {
            JNIEnv* env = nullptr;
            bool attached = false;
            if (gJavaVm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_EDETACHED) {
                if (gJavaVm->AttachCurrentThread(&env, nullptr) == JNI_OK) {
                    attached = true;
                }
            }
            if (env) {
                env->DeleteGlobalRef(globalRef);
            }
            if (attached) {
                gJavaVm->DetachCurrentThread();
            }
            globalRef = nullptr;
        }
    }
};

struct EngineWrapper {
    std::unique_ptr<OboeAudioEngine> engine;
    std::shared_ptr<JniCallbackHolder> callbackHolder;
};

EngineWrapper* fromHandle(jlong handle) {
    return reinterpret_cast<EngineWrapper*>(handle);
}

JNIEnv* attachCurrentThreadIfNeeded(bool& outAttached) {
    outAttached = false;
    if (!gJavaVm) return nullptr;
    JNIEnv* env = nullptr;
    const jint res = gJavaVm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
    if (res == JNI_EDETACHED) {
        if (gJavaVm->AttachCurrentThread(&env, nullptr) == JNI_OK) {
            outAttached = true;
            return env;
        }
        return nullptr;
    }
    return res == JNI_OK ? env : nullptr;
}
} // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void* /*reserved*/) {
    gJavaVm = vm;
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jlong JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeCreate(
    JNIEnv* /*env*/, jobject /*thiz*/, jint sessionId, jboolean useOpenSLES) {
    auto* wrapper = new EngineWrapper();
    wrapper->engine = std::make_unique<OboeAudioEngine>(
        static_cast<int32_t>(sessionId),
        useOpenSLES == JNI_TRUE
    );
    return reinterpret_cast<jlong>(wrapper);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeDestroy(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* wrapper = fromHandle(handle);
    if (!wrapper) return;
    wrapper->engine.reset();
    wrapper->callbackHolder.reset();
    delete wrapper;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetCallbackTarget(
    JNIEnv* env, jobject /*thiz*/, jlong handle, jobject target) {
    auto* wrapper = fromHandle(handle);
    if (!wrapper || !wrapper->engine) return;

    if (!target) {
        wrapper->engine->setTrackFinishedCallback(nullptr);
        wrapper->engine->setSeekCompletedCallback(nullptr);
        wrapper->engine->setErrorCallback(nullptr);
        wrapper->callbackHolder.reset();
        return;
    }

    auto holder = std::make_shared<JniCallbackHolder>();
    holder->globalRef = env->NewGlobalRef(target);
    jclass cls = env->GetObjectClass(target);
    holder->onTrackFinishedMethod = env->GetMethodID(cls, "onNativeTrackFinished", "()V");
    holder->onSeekCompletedMethod = env->GetMethodID(cls, "onNativeSeekCompleted", "(D)V");
    holder->onErrorMethod = env->GetMethodID(cls, "onNativeError", "(Ljava/lang/String;)V");
    env->DeleteLocalRef(cls);

    wrapper->callbackHolder = holder;

    wrapper->engine->setTrackFinishedCallback([holder]() {
        bool attached = false;
        JNIEnv* jEnv = attachCurrentThreadIfNeeded(attached);
        if (jEnv && holder->globalRef && holder->onTrackFinishedMethod) {
            jEnv->CallVoidMethod(holder->globalRef, holder->onTrackFinishedMethod);
            if (jEnv->ExceptionCheck()) {
                jEnv->ExceptionClear();
            }
        }
        if (attached && gJavaVm) {
            gJavaVm->DetachCurrentThread();
        }
    });

    wrapper->engine->setSeekCompletedCallback([holder](double posSeconds) {
        bool attached = false;
        JNIEnv* jEnv = attachCurrentThreadIfNeeded(attached);
        if (jEnv && holder->globalRef && holder->onSeekCompletedMethod) {
            jEnv->CallVoidMethod(holder->globalRef, holder->onSeekCompletedMethod, static_cast<jdouble>(posSeconds));
            if (jEnv->ExceptionCheck()) {
                jEnv->ExceptionClear();
            }
        }
        if (attached && gJavaVm) {
            gJavaVm->DetachCurrentThread();
        }
    });

    wrapper->engine->setErrorCallback([holder](const std::string& msg) {
        bool attached = false;
        JNIEnv* jEnv = attachCurrentThreadIfNeeded(attached);
        if (jEnv && holder->globalRef && holder->onErrorMethod) {
            jstring jMsg = utf8ToJString(jEnv, msg);
            if (jMsg && !jEnv->ExceptionCheck()) {
                jEnv->CallVoidMethod(holder->globalRef, holder->onErrorMethod, jMsg);
            }
            if (jMsg) {
                jEnv->DeleteLocalRef(jMsg);
            }
            if (jEnv->ExceptionCheck()) {
                jEnv->ExceptionClear();
            }
        }
        if (attached && gJavaVm) {
            gJavaVm->DetachCurrentThread();
        }
    });
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeLoadFd(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jint fd, jlong offset, jlong length, jboolean autoPlay, jdouble initialPositionSec) {
    auto* wrapper = fromHandle(handle);
    if (!wrapper || !wrapper->engine) {
        if (fd >= 0) ::close(fd);
        return JNI_FALSE;
    }
    return wrapper->engine->loadFd(fd, offset, length, autoPlay == JNI_TRUE, static_cast<double>(initialPositionSec)) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativePlay(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->play();
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativePause(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->pause();
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeStop(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->stop();
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSeek(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jdouble seconds) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->seekToSeconds(seconds);
}

extern "C" JNIEXPORT jdouble JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeGetPositionSeconds(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* wrapper = fromHandle(handle);
    return (wrapper && wrapper->engine) ? wrapper->engine->currentPositionSeconds() : 0.0;
}

extern "C" JNIEXPORT jdouble JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeGetDurationSeconds(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* wrapper = fromHandle(handle);
    return (wrapper && wrapper->engine) ? wrapper->engine->durationSeconds() : 0.0;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeIsPlaying(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* wrapper = fromHandle(handle);
    return (wrapper && wrapper->engine && wrapper->engine->isPlaying()) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jdouble JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeGetHardwareSampleRate(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* wrapper = fromHandle(handle);
    return (wrapper && wrapper->engine) ? wrapper->engine->hardwareSampleRate() : 48000.0;
}

extern "C" JNIEXPORT jdouble JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeGetSourceSampleRate(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* wrapper = fromHandle(handle);
    return (wrapper && wrapper->engine) ? wrapper->engine->sourceSampleRate() : 44100.0;
}

extern "C" JNIEXPORT jdouble JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeGetActualBufferMs(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* wrapper = fromHandle(handle);
    return (wrapper && wrapper->engine) ? wrapper->engine->actualBufferMs() : 23.0;
}

extern "C" JNIEXPORT jdouble JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeGetOutputLatencyMs(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* wrapper = fromHandle(handle);
    return (wrapper && wrapper->engine) ? wrapper->engine->getOutputLatencyMs() : 0.0;
}

extern "C" JNIEXPORT jdouble JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeRefreshOutputLatency(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* wrapper = fromHandle(handle);
    return (wrapper && wrapper->engine) ? wrapper->engine->refreshOutputLatency() : 0.0;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetExternalEffectSessionState(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jboolean active, jdouble extraLatencyMs) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) {
        wrapper->engine->setExternalEffectSessionState(active == JNI_TRUE, static_cast<double>(extraLatencyMs));
    }
}

extern "C" JNIEXPORT jint JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeGetActiveAudioApi(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* wrapper = fromHandle(handle);
    return (wrapper && wrapper->engine) ? wrapper->engine->activeAudioApi() : 0;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetBackgroundMode(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jboolean isBackground) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setBackgroundMode(isBackground == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetPowerSavingMode(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jboolean enabled) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setPowerSavingMode(enabled == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetDeepBufferInBackground(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jboolean enabled) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setDeepBufferInBackground(enabled == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetAudioBackend(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jboolean useOpenSLES) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setAudioBackend(useOpenSLES == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeOnAudioOutputRouteChanged(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->onAudioOutputRouteChanged();
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetSpeed(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat speed) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setSpeed(speed);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetCompressorBypass(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jboolean bypass) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setCompressorBypass(bypass == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetCompressorPreset(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jint presetIndex) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setCompressorPreset(presetIndex);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetCompressorParams(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle,
    jfloat thresholdDb, jfloat ratio, jfloat attackMs, jfloat releaseMs, jfloat mix) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) {
        wrapper->engine->setCompressorParams(thresholdDb, ratio, attackMs, releaseMs, mix);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetCompressorOutputDb(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat gainDb) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setCompressorOutputGainDb(gainDb);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetCompressorMakeupDb(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat makeupDb) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setCompressorMakeupDb(makeupDb);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetCompressorSidechainHpfHz(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat hz) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setCompressorSidechainHpfHz(hz);
}

extern "C" JNIEXPORT jfloat JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeGetCompressorGainReductionDb(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* wrapper = fromHandle(handle);
    return (wrapper && wrapper->engine) ? wrapper->engine->getCompressorGainReductionDb() : 0.0f;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetPeakMeterEnabled(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jboolean enabled) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setPeakMeterEnabled(enabled == JNI_TRUE);
}

extern "C" JNIEXPORT jfloat JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeGetOutputPeakDb(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* wrapper = fromHandle(handle);
    return (wrapper && wrapper->engine) ? wrapper->engine->getOutputPeakDb() : -96.0f;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetPostEqOutputDb(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat gainDb) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setPostEqOutputGainDb(gainDb);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetEqBypass(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jboolean bypass) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setEQBypass(bypass == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetEqBand(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jint bandIndex, jfloat gainDb) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine && bandIndex >= 0) {
        wrapper->engine->setEQBandGain(static_cast<size_t>(bandIndex), gainDb);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetGlobalBypass(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jboolean bypass) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setGlobalBypass(bypass == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetLimiterEnabled(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jboolean enabled) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setLimiterEnabled(enabled == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetStereoWidth(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat width) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setStereoWidth(width);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetBassMonoHz(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat hz) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setBassMonoHz(hz);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetBalanceDb(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat db) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setBalanceDb(db);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetCrossfeedLevel(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat level) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setCrossfeedLevel(level);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetAutoGainMatch(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jboolean enabled) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setAutoGainMatch(enabled == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetReplayGainDb(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat gainDb) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setReplayGainDb(gainDb);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeSetFadeMultiplier(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat multiplier) {
    auto* wrapper = fromHandle(handle);
    if (wrapper && wrapper->engine) wrapper->engine->setFadeMultiplier(multiplier);
}

// --- Background LoudnessMeter (EBU R128 / ITU-R BS.1770-4) JNI ---

extern "C" JNIEXPORT jlong JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeLoudnessCreate(
    JNIEnv* /*env*/, jobject /*thiz*/, jdouble sampleRate) {
    auto* meter = new pulsedsp::LoudnessMeter(sampleRate);
    return reinterpret_cast<jlong>(meter);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeLoudnessDestroy(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* meter = reinterpret_cast<pulsedsp::LoudnessMeter*>(handle);
    delete meter;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeLoudnessProcess(
    JNIEnv* env, jobject /*thiz*/, jlong handle, jfloatArray pcmInterleaved, jint frames) {
    auto* meter = reinterpret_cast<pulsedsp::LoudnessMeter*>(handle);
    if (!meter || !pcmInterleaved || frames <= 0) return;
    const jsize arrLen = env->GetArrayLength(pcmInterleaved);
    const size_t maxFrames = arrLen > 0 ? static_cast<size_t>(arrLen / 2) : 0;
    const size_t safeFrames = std::min(static_cast<size_t>(frames), maxFrames);
    if (safeFrames == 0) return;
    jfloat* ptr = env->GetFloatArrayElements(pcmInterleaved, nullptr);
    if (ptr) {
        meter->process(ptr, safeFrames);
        env->ReleaseFloatArrayElements(pcmInterleaved, ptr, JNI_ABORT);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeLoudnessSetSampleRate(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jdouble sampleRate) {
    auto* meter = reinterpret_cast<pulsedsp::LoudnessMeter*>(handle);
    if (meter) {
        meter->setSampleRate(sampleRate);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeLoudnessProcessDirect(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jobject directBuffer,
    jint offsetBytes,
    jint sizeBytes,
    jint channels,
    jboolean isFloat) {
    auto* meter = reinterpret_cast<pulsedsp::LoudnessMeter*>(handle);
    if (!meter || !directBuffer || offsetBytes < 0 || sizeBytes <= 0 || channels <= 0) return;
    const jlong capacity = env->GetDirectBufferCapacity(directBuffer);
    if (capacity <= 0) return;
    const jlong end = static_cast<jlong>(offsetBytes) + static_cast<jlong>(sizeBytes);
    if (end > capacity) return;

    void* baseAddr = env->GetDirectBufferAddress(directBuffer);
    if (!baseAddr) return;
    const uint8_t* data = static_cast<const uint8_t*>(baseAddr) + static_cast<size_t>(offsetBytes);
    const size_t bytesPerSample = isFloat ? sizeof(float) : sizeof(int16_t);
    const size_t bytesPerFrame = bytesPerSample * static_cast<size_t>(channels);
    const size_t totalFrames = static_cast<size_t>(sizeBytes) / bytesPerFrame;
    if (totalFrames == 0) return;

    const size_t ch = static_cast<size_t>(channels);
    if (isFloat && ch == 2) {
        // Zero-copy fast path for stereo Float32 DirectByteBuffer.
        meter->process(reinterpret_cast<const float*>(data), totalFrames);
        return;
    }

    constexpr size_t kChunkFrames = 1024;
    float stereoChunk[kChunkFrames * 2];

    if (isFloat) {
        const auto* src = reinterpret_cast<const float*>(data);
        size_t offset = 0;
        while (offset < totalFrames) {
            const size_t chunk = std::min(totalFrames - offset, kChunkFrames);
            const float* framePtr = src + offset * ch;
            for (size_t i = 0; i < chunk; ++i) {
                const float l = framePtr[i * ch];
                const float r = (ch > 1) ? framePtr[i * ch + 1] : l;
                stereoChunk[i * 2] = l;
                stereoChunk[i * 2 + 1] = r;
            }
            meter->process(stereoChunk, chunk);
            offset += chunk;
        }
    } else {
        constexpr float kScale = 1.0f / 32768.0f;
        const auto* src = reinterpret_cast<const int16_t*>(data);
        size_t offset = 0;
        while (offset < totalFrames) {
            const size_t chunk = std::min(totalFrames - offset, kChunkFrames);
            const int16_t* framePtr = src + offset * ch;
            if (ch == 2) {
                for (size_t i = 0; i < chunk * 2; ++i) {
                    stereoChunk[i] = static_cast<float>(framePtr[i]) * kScale;
                }
            } else {
                for (size_t i = 0; i < chunk; ++i) {
                    const float l = static_cast<float>(framePtr[i * ch]) * kScale;
                    const float r = (ch > 1) ? (static_cast<float>(framePtr[i * ch + 1]) * kScale) : l;
                    stereoChunk[i * 2] = l;
                    stereoChunk[i * 2 + 1] = r;
                }
            }
            meter->process(stereoChunk, chunk);
            offset += chunk;
        }
    }
}

extern "C" JNIEXPORT jfloat JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeLoudnessGetIntegratedLufs(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* meter = reinterpret_cast<pulsedsp::LoudnessMeter*>(handle);
    return meter ? meter->integratedLufs() : pulsedsp::LoudnessMeter::kMinValidLufs;
}

extern "C" JNIEXPORT jfloat JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeLoudnessGetSamplePeak(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* meter = reinterpret_cast<pulsedsp::LoudnessMeter*>(handle);
    return meter ? meter->samplePeak() : 0.0f;
}

extern "C" JNIEXPORT jfloat JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeLoudnessComputeGainDb(
    JNIEnv* /*env*/, jobject /*thiz*/, jfloat lufs, jfloat samplePeak, jfloat targetLufs, jfloat preampDb) {
    return pulsedsp::LoudnessMeter::computeGainDb(lufs, samplePeak, targetLufs, preampDb);
}

namespace {
struct CachedLrcClass {
    jclass cls = nullptr;
    jmethodID ctor = nullptr;
};

const CachedLrcClass& getCachedLrcClass(JNIEnv* env) {
    static std::mutex cacheMutex;
    static CachedLrcClass cache;
    std::lock_guard<std::mutex> lock(cacheMutex);
    if (!cache.cls) {
        jclass local = env->FindClass("dev/shelt33r/pulsedsp/audio/NativeLrcLine");
        if (local) {
            jmethodID ctor = env->GetMethodID(local, "<init>", "(JLjava/lang/String;)V");
            if (ctor) {
                cache.cls = reinterpret_cast<jclass>(env->NewGlobalRef(local));
                cache.ctor = ctor;
            }
            env->DeleteLocalRef(local);
        }
    }
    return cache;
}
} // namespace

extern "C" JNIEXPORT jobjectArray JNICALL
Java_dev_shelt33r_pulsedsp_audio_NativeAudioEngine_nativeParseLrc(
    JNIEnv* env, jobject /*thiz*/, jstring content) {
    const CachedLrcClass& cached = getCachedLrcClass(env);
    if (!cached.cls || !cached.ctor) return nullptr;

    if (!content) {
        return env->NewObjectArray(0, cached.cls, nullptr);
    }

    const char* utfChars = env->GetStringUTFChars(content, nullptr);
    std::string str = utfChars ? utfChars : "";
    if (utfChars) {
        env->ReleaseStringUTFChars(content, utfChars);
    }

    const pulsedsp::LrcDocument doc = pulsedsp::LrcParser::parse(str);
    jobjectArray result = env->NewObjectArray(static_cast<jsize>(doc.lines.size()), cached.cls, nullptr);
    if (!result) {
        return nullptr;
    }

    bool failed = false;
    for (size_t i = 0; i < doc.lines.size(); ++i) {
        jstring jText = utf8ToJString(env, doc.lines[i].text);
        if (!jText || env->ExceptionCheck()) {
            if (env->ExceptionCheck()) env->ExceptionClear();
            if (jText) env->DeleteLocalRef(jText);
            failed = true;
            break;
        }
        jobject item = env->NewObject(cached.cls, cached.ctor, static_cast<jlong>(doc.lines[i].timeMs), jText);
        if (!item || env->ExceptionCheck()) {
            if (env->ExceptionCheck()) env->ExceptionClear();
            if (item) env->DeleteLocalRef(item);
            env->DeleteLocalRef(jText);
            failed = true;
            break;
        }
        env->SetObjectArrayElement(result, static_cast<jsize>(i), item);
        env->DeleteLocalRef(jText);
        env->DeleteLocalRef(item);
    }

    if (failed) {
        env->DeleteLocalRef(result);
        return env->NewObjectArray(0, cached.cls, nullptr);
    }

    return result;
}
