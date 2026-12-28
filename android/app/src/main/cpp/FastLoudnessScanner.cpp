#define DR_MP3_IMPLEMENTATION
#define DR_FLAC_IMPLEMENTATION
#define DR_WAV_IMPLEMENTATION

#include "third_party/dr_mp3.h"
#include "third_party/dr_flac.h"
#include "third_party/dr_wav.h"
#include "PulseDSP/LoudnessMeter.hpp"

#include <jni.h>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <unistd.h>
#include <vector>

namespace {

constexpr size_t kChunkFrames = 8192;

struct FileReaderCtx {
    FILE* fp{nullptr};

    static size_t onReadMp3(void* pUserData, void* pBufferOut, size_t bytesToRead) {
        auto* ctx = static_cast<FileReaderCtx*>(pUserData);
        return ctx && ctx->fp ? std::fread(pBufferOut, 1, bytesToRead, ctx->fp) : 0;
    }

    static drmp3_bool32 onSeekMp3(void* pUserData, int offset, drmp3_seek_origin origin) {
        auto* ctx = static_cast<FileReaderCtx*>(pUserData);
        if (!ctx || !ctx->fp) return DRMP3_FALSE;
        const int whence = (origin == DRMP3_SEEK_CUR) ? SEEK_CUR : (origin == DRMP3_SEEK_END ? SEEK_END : SEEK_SET);
        return std::fseek(ctx->fp, static_cast<long>(offset), whence) == 0 ? DRMP3_TRUE : DRMP3_FALSE;
    }

    static drmp3_bool32 onTellMp3(void* pUserData, drmp3_int64* pCursor) {
        auto* ctx = static_cast<FileReaderCtx*>(pUserData);
        if (!ctx || !ctx->fp || !pCursor) return DRMP3_FALSE;
        const long pos = std::ftell(ctx->fp);
        if (pos < 0) return DRMP3_FALSE;
        *pCursor = static_cast<drmp3_int64>(pos);
        return DRMP3_TRUE;
    }

    static size_t onReadFlac(void* pUserData, void* pBufferOut, size_t bytesToRead) {
        auto* ctx = static_cast<FileReaderCtx*>(pUserData);
        return ctx && ctx->fp ? std::fread(pBufferOut, 1, bytesToRead, ctx->fp) : 0;
    }

    static drflac_bool32 onSeekFlac(void* pUserData, int offset, drflac_seek_origin origin) {
        auto* ctx = static_cast<FileReaderCtx*>(pUserData);
        if (!ctx || !ctx->fp) return DRFLAC_FALSE;
        const int whence = (origin == DRFLAC_SEEK_CUR) ? SEEK_CUR : (origin == DRFLAC_SEEK_END ? SEEK_END : SEEK_SET);
        return std::fseek(ctx->fp, static_cast<long>(offset), whence) == 0 ? DRFLAC_TRUE : DRFLAC_FALSE;
    }

    static drflac_bool32 onTellFlac(void* pUserData, drflac_int64* pCursor) {
        auto* ctx = static_cast<FileReaderCtx*>(pUserData);
        if (!ctx || !ctx->fp || !pCursor) return DRFLAC_FALSE;
        const long pos = std::ftell(ctx->fp);
        if (pos < 0) return DRFLAC_FALSE;
        *pCursor = static_cast<drflac_int64>(pos);
        return DRFLAC_TRUE;
    }

    static size_t onReadWav(void* pUserData, void* pBufferOut, size_t bytesToRead) {
        auto* ctx = static_cast<FileReaderCtx*>(pUserData);
        return ctx && ctx->fp ? std::fread(pBufferOut, 1, bytesToRead, ctx->fp) : 0;
    }

    static drwav_bool32 onSeekWav(void* pUserData, int offset, drwav_seek_origin origin) {
        auto* ctx = static_cast<FileReaderCtx*>(pUserData);
        if (!ctx || !ctx->fp) return DRWAV_FALSE;
        const int whence = (origin == DRWAV_SEEK_CUR) ? SEEK_CUR : (origin == DRWAV_SEEK_END ? SEEK_END : SEEK_SET);
        return std::fseek(ctx->fp, static_cast<long>(offset), whence) == 0 ? DRWAV_TRUE : DRWAV_FALSE;
    }

    static drwav_bool32 onTellWav(void* pUserData, drwav_int64* pCursor) {
        auto* ctx = static_cast<FileReaderCtx*>(pUserData);
        if (!ctx || !ctx->fp || !pCursor) return DRWAV_FALSE;
        const long pos = std::ftell(ctx->fp);
        if (pos < 0) return DRWAV_FALSE;
        *pCursor = static_cast<drwav_int64>(pos);
        return DRWAV_TRUE;
    }
};

void feedInterleavedToMeter(pulsedsp::LoudnessMeter& meter,
                            const float* src,
                            size_t frames,
                            uint32_t channels,
                            std::vector<float>& stereoBuf) {
    if (frames == 0 || channels == 0) return;
    if (channels == 2) {
        meter.process(src, frames);
        return;
    }
    if (stereoBuf.size() < frames * 2) {
        stereoBuf.resize(frames * 2);
    }
    for (size_t i = 0; i < frames; ++i) {
        const float l = src[i * channels];
        const float r = (channels > 1) ? src[i * channels + 1] : l;
        stereoBuf[i * 2] = l;
        stereoBuf[i * 2 + 1] = r;
    }
    meter.process(stereoBuf.data(), frames);
}

bool measureMp3(FILE* fp, float& outLufs, float& outPeak) {
    FileReaderCtx ctx{fp};
    drmp3 mp3{};
    if (!drmp3_init(&mp3, &FileReaderCtx::onReadMp3, &FileReaderCtx::onSeekMp3, &FileReaderCtx::onTellMp3, nullptr, &ctx, nullptr)) {
        return false;
    }
    const uint32_t channels = mp3.channels;
    const uint32_t sr = mp3.sampleRate;
    if (channels == 0 || channels > 32 || sr < 8000 || sr > 768000) {
        drmp3_uninit(&mp3);
        return false;
    }

    pulsedsp::LoudnessMeter meter(static_cast<double>(sr));
    std::vector<float> decodeBuf(kChunkFrames * channels);
    std::vector<float> stereoBuf;
    while (true) {
        const drmp3_uint64 read = drmp3_read_pcm_frames_f32(&mp3, kChunkFrames, decodeBuf.data());
        if (read == 0) break;
        feedInterleavedToMeter(meter, decodeBuf.data(), static_cast<size_t>(read), channels, stereoBuf);
    }
    drmp3_uninit(&mp3);
    outLufs = meter.integratedLufs();
    outPeak = meter.samplePeak();
    return outLufs > -99.0f;
}

bool measureFlac(FILE* fp, float& outLufs, float& outPeak) {
    FileReaderCtx ctx{fp};
    drflac* flac = drflac_open(&FileReaderCtx::onReadFlac, &FileReaderCtx::onSeekFlac, &FileReaderCtx::onTellFlac, &ctx, nullptr);
    if (!flac) return false;
    const uint32_t channels = flac->channels;
    const uint32_t sr = flac->sampleRate;
    if (channels == 0 || channels > 32 || sr < 8000 || sr > 768000) {
        drflac_close(flac);
        return false;
    }

    pulsedsp::LoudnessMeter meter(static_cast<double>(sr));
    std::vector<float> decodeBuf(kChunkFrames * channels);
    std::vector<float> stereoBuf;
    while (true) {
        const drflac_uint64 read = drflac_read_pcm_frames_f32(flac, kChunkFrames, decodeBuf.data());
        if (read == 0) break;
        feedInterleavedToMeter(meter, decodeBuf.data(), static_cast<size_t>(read), channels, stereoBuf);
    }
    drflac_close(flac);
    outLufs = meter.integratedLufs();
    outPeak = meter.samplePeak();
    return outLufs > -99.0f;
}

bool measureWav(FILE* fp, float& outLufs, float& outPeak) {
    FileReaderCtx ctx{fp};
    drwav wav{};
    if (!drwav_init(&wav, &FileReaderCtx::onReadWav, &FileReaderCtx::onSeekWav, &FileReaderCtx::onTellWav, &ctx, nullptr)) {
        return false;
    }
    const uint32_t channels = wav.channels;
    const uint32_t sr = wav.sampleRate;
    if (channels == 0 || channels > 32 || sr < 8000 || sr > 768000) {
        drwav_uninit(&wav);
        return false;
    }

    pulsedsp::LoudnessMeter meter(static_cast<double>(sr));
    std::vector<float> decodeBuf(kChunkFrames * channels);
    std::vector<float> stereoBuf;
    while (true) {
        const drwav_uint64 read = drwav_read_pcm_frames_f32(&wav, kChunkFrames, decodeBuf.data());
        if (read == 0) break;
        feedInterleavedToMeter(meter, decodeBuf.data(), static_cast<size_t>(read), channels, stereoBuf);
    }
    drwav_uninit(&wav);
    outLufs = meter.integratedLufs();
    outPeak = meter.samplePeak();
    return outLufs > -99.0f;
}

} // namespace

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
    std::fseek(fp, 0, SEEK_SET);

    float lufs = -100.0f;
    float peak = 0.0f;
    bool ok = false;
    try {
        switch (formatType) {
            case 1: ok = measureMp3(fp, lufs, peak); break;
            case 2: ok = measureFlac(fp, lufs, peak); break;
            case 3: ok = measureWav(fp, lufs, peak); break;
            default: ok = false; break;
        }
    } catch (...) {
        ok = false;
    }
    std::fclose(fp);
    if (!ok) return nullptr;

    jfloatArray out = env->NewFloatArray(2);
    if (!out) return nullptr;
    jfloat vals[2] = {lufs, peak};
    env->SetFloatArrayRegion(out, 0, 2, vals);
    return out;
}
