#pragma once

// Shared dr_libs + CoreDSP LoudnessMeter scanner used by both Android (JNI) and iOS (C API).
// Include this header in exactly ONE translation unit per binary.

#define DR_MP3_NO_STDIO
#define DR_FLAC_NO_STDIO
#define DR_FLAC_NO_OGG
#define DR_WAV_NO_STDIO

#define DR_MP3_IMPLEMENTATION
#define DR_FLAC_IMPLEMENTATION
#define DR_WAV_IMPLEMENTATION

#include "dr_mp3.h"
#include "dr_flac.h"
#include "dr_wav.h"
#include "PulseDSP/LoudnessMeter.hpp"

#include <cstdint>
#include <cstdio>
#include <vector>

namespace pulsedsp_scanner {

constexpr size_t kChunkFrames = 8192;

inline int seekFile64(FILE* fp, int64_t offset, int whence) noexcept {
#if defined(_WIN32)
    return _fseeki64(fp, static_cast<__int64>(offset), whence);
#else
    return fseeko(fp, static_cast<off_t>(offset), whence);
#endif
}

inline int64_t tellFile64(FILE* fp) noexcept {
#if defined(_WIN32)
    return static_cast<int64_t>(_ftelli64(fp));
#else
    return static_cast<int64_t>(ftello(fp));
#endif
}

struct FileReaderCtx {
    FILE* fp{nullptr};

    static size_t onRead(void* pUserData, void* pBufferOut, size_t bytesToRead) {
        auto* ctx = static_cast<FileReaderCtx*>(pUserData);
        return ctx && ctx->fp ? std::fread(pBufferOut, 1, bytesToRead, ctx->fp) : 0;
    }

    static drmp3_bool32 onSeekMp3(void* pUserData, int offset, drmp3_seek_origin origin) {
        auto* ctx = static_cast<FileReaderCtx*>(pUserData);
        if (!ctx || !ctx->fp) return DRMP3_FALSE;
        const int whence = (origin == DRMP3_SEEK_CUR) ? SEEK_CUR : (origin == DRMP3_SEEK_END ? SEEK_END : SEEK_SET);
        return seekFile64(ctx->fp, static_cast<int64_t>(offset), whence) == 0 ? DRMP3_TRUE : DRMP3_FALSE;
    }

    static drmp3_bool32 onTellMp3(void* pUserData, drmp3_int64* pCursor) {
        auto* ctx = static_cast<FileReaderCtx*>(pUserData);
        if (!ctx || !ctx->fp || !pCursor) return DRMP3_FALSE;
        const int64_t pos = tellFile64(ctx->fp);
        if (pos < 0) return DRMP3_FALSE;
        *pCursor = static_cast<drmp3_int64>(pos);
        return DRMP3_TRUE;
    }

    static drflac_bool32 onSeekFlac(void* pUserData, int offset, drflac_seek_origin origin) {
        auto* ctx = static_cast<FileReaderCtx*>(pUserData);
        if (!ctx || !ctx->fp) return DRFLAC_FALSE;
        const int whence = (origin == DRFLAC_SEEK_CUR) ? SEEK_CUR : (origin == DRFLAC_SEEK_END ? SEEK_END : SEEK_SET);
        return seekFile64(ctx->fp, static_cast<int64_t>(offset), whence) == 0 ? DRFLAC_TRUE : DRFLAC_FALSE;
    }

    static drflac_bool32 onTellFlac(void* pUserData, drflac_int64* pCursor) {
        auto* ctx = static_cast<FileReaderCtx*>(pUserData);
        if (!ctx || !ctx->fp || !pCursor) return DRFLAC_FALSE;
        const int64_t pos = tellFile64(ctx->fp);
        if (pos < 0) return DRFLAC_FALSE;
        *pCursor = static_cast<drflac_int64>(pos);
        return DRFLAC_TRUE;
    }

    static drwav_bool32 onSeekWav(void* pUserData, int offset, drwav_seek_origin origin) {
        auto* ctx = static_cast<FileReaderCtx*>(pUserData);
        if (!ctx || !ctx->fp) return DRWAV_FALSE;
        const int whence = (origin == DRWAV_SEEK_CUR) ? SEEK_CUR : (origin == DRWAV_SEEK_END ? SEEK_END : SEEK_SET);
        return seekFile64(ctx->fp, static_cast<int64_t>(offset), whence) == 0 ? DRWAV_TRUE : DRWAV_FALSE;
    }

    static drwav_bool32 onTellWav(void* pUserData, drwav_int64* pCursor) {
        auto* ctx = static_cast<FileReaderCtx*>(pUserData);
        if (!ctx || !ctx->fp || !pCursor) return DRWAV_FALSE;
        const int64_t pos = tellFile64(ctx->fp);
        if (pos < 0) return DRWAV_FALSE;
        *pCursor = static_cast<drwav_int64>(pos);
        return DRWAV_TRUE;
    }
};

inline void feedInterleavedToMeter(pulsedsp::LoudnessMeter& meter,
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
    constexpr float kInvSqrt2 = 0.70710678f;
    for (size_t i = 0; i < frames; ++i) {
        const float* frame = src + i * channels;
        float l = 0.0f;
        float r = 0.0f;
        if (channels == 1) {
            l = frame[0];
            r = l;
        } else if (channels >= 6) {
            l = (frame[0] + kInvSqrt2 * (frame[2] + frame[4])) * 0.5f;
            r = (frame[1] + kInvSqrt2 * (frame[2] + frame[5])) * 0.5f;
        } else if (channels >= 3) {
            l = (frame[0] + kInvSqrt2 * frame[2]) * kInvSqrt2;
            r = (frame[1] + kInvSqrt2 * frame[2]) * kInvSqrt2;
        } else {
            l = frame[0];
            r = frame[1];
        }
        stereoBuf[i * 2] = l;
        stereoBuf[i * 2 + 1] = r;
    }
    meter.process(stereoBuf.data(), frames);
}

inline bool measureMp3(FILE* fp, float& outLufs, float& outPeak) {
    FileReaderCtx ctx{fp};
    drmp3 mp3{};
    if (!drmp3_init(&mp3, &FileReaderCtx::onRead, &FileReaderCtx::onSeekMp3, &FileReaderCtx::onTellMp3, nullptr, &ctx, nullptr)) {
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

inline bool measureFlac(FILE* fp, float& outLufs, float& outPeak) {
    FileReaderCtx ctx{fp};
    drflac* flac = drflac_open(&FileReaderCtx::onRead, &FileReaderCtx::onSeekFlac, &FileReaderCtx::onTellFlac, &ctx, nullptr);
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

inline bool measureWav(FILE* fp, float& outLufs, float& outPeak) {
    FileReaderCtx ctx{fp};
    drwav wav{};
    if (!drwav_init(&wav, &FileReaderCtx::onRead, &FileReaderCtx::onSeekWav, &FileReaderCtx::onTellWav, &ctx, nullptr)) {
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

// formatType: 1 = mp3, 2 = flac, 3 = wav
inline bool measureLoudnessFile(FILE* fp, int formatType, float& outLufs, float& outPeak) {
    if (!fp) return false;
    try {
        switch (formatType) {
            case 1: return measureMp3(fp, outLufs, outPeak);
            case 2: return measureFlac(fp, outLufs, outPeak);
            case 3: return measureWav(fp, outLufs, outPeak);
            default: return false;
        }
    } catch (...) {
        return false;
    }
}

} // namespace pulsedsp_scanner
