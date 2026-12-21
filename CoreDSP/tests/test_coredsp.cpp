#include "PulseDSP/BiquadEQ.hpp"
#include "PulseDSP/Compressor.hpp"
#include "PulseDSP/DSPPipeline.hpp"
#include "PulseDSP/LrcParser.hpp"
#include "PulseDSP/PeakLimiter.hpp"
#include "PulseDSP/PulseDSP_CAPI.h"
#include "PulseDSP/RingBuffer.hpp"
#include "PulseDSP/VarispeedResampler.hpp"

#include <cassert>
#include <cmath>
#include <cstdio>
#include <vector>

namespace {
constexpr double kPi = 3.14159265358979323846;

void testRingBuffer() {
    pulsedsp::RingBuffer rb;
    assert(rb.availableRead() == 0);
    assert(rb.availableWrite() == pulsedsp::RingBuffer::kCapacityFrames);

    // Write 1000 frames, read 600, repeat many times to force wrap-around
    std::vector<float> in(1000 * 2);
    std::vector<float> out(600 * 2);
    uint64_t writeCounter = 0;
    uint64_t readCounter = 0;

    for (int iter = 0; iter < 400; ++iter) {
        for (size_t i = 0; i < 1000; ++i) {
            in[i * 2] = static_cast<float>(writeCounter + i);
            in[i * 2 + 1] = -static_cast<float>(writeCounter + i);
        }
        const size_t w = rb.write(in.data(), 1000);
        assert(w == 1000);
        writeCounter += 1000;

        const size_t r = rb.read(out.data(), 600);
        assert(r == 600);
        for (size_t i = 0; i < 600; ++i) {
            assert(std::fabs(out[i * 2] - static_cast<float>(readCounter + i)) < 1e-5f);
            assert(std::fabs(out[i * 2 + 1] + static_cast<float>(readCounter + i)) < 1e-5f);
        }
        readCounter += 600;
    }
    rb.clear();
    assert(rb.availableRead() == 0);
}

void testVarispeedResampler() {
    pulsedsp::RingBuffer rb;
    pulsedsp::VarispeedResampler resampler;

    constexpr size_t kFrames = 4096;
    std::vector<float> src(kFrames * 2);
    for (size_t i = 0; i < kFrames; ++i) {
        const float v = std::sin(2.0f * static_cast<float>(kPi) * 440.0f * static_cast<float>(i) / 48000.0f);
        src[i * 2] = v;
        src[i * 2 + 1] = v * 0.5f;
    }

    // 1.00x bit-exact bypass
    rb.write(src.data(), 1024);
    std::vector<float> out(1024 * 2, 0.0f);
    double consumed = 0.0;
    const size_t produced = resampler.process(rb, out.data(), 1024, 1.00f, consumed);
    assert(produced == 1024);
    assert(std::fabs(consumed - 1024.0) < 1e-6);
    for (size_t i = 0; i < 1024 * 2; ++i) {
        assert(out[i] == src[i]);
    }

    // 0.50x consumes ~half as many source frames per output block
    rb.clear();
    resampler.reset();
    rb.write(src.data(), kFrames);
    consumed = 0.0;
    const size_t producedHalf = resampler.process(rb, out.data(), 1024, 0.50f, consumed);
    assert(producedHalf == 1024);
    assert(std::fabs(consumed - 512.0) < 1.5);

    // 2.00x consumes ~twice as many source frames
    rb.clear();
    resampler.reset();
    rb.write(src.data(), kFrames);
    consumed = 0.0;
    const size_t producedDouble = resampler.process(rb, out.data(), 1024, 2.00f, consumed);
    assert(producedDouble == 1024);
    assert(std::fabs(consumed - 2048.0) < 1.5);
}

void testBiquadEQ() {
    pulsedsp::BiquadEQ eq;
    eq.setSampleRate(48000.0);
    assert(eq.isFlatOrBypassed());

    std::vector<float> buf(512 * 2, 0.25f);
    std::vector<float> orig = buf;
    eq.process(buf.data(), 512);
    assert(buf == orig); // Zero-CPU flat bypass

    eq.setBandGain(0, 6.0f);
    assert(!eq.isFlatOrBypassed());
    eq.setBypass(true);
    assert(eq.isFlatOrBypassed());
    eq.process(buf.data(), 512);
    assert(buf == orig);

    eq.setBypass(false);
    for (size_t i = 0; i < 512; ++i) {
        const float s = 0.25f * std::sin(2.0f * static_cast<float>(kPi) * 32.0f * static_cast<float>(i) / 48000.0f);
        buf[i * 2] = s;
        buf[i * 2 + 1] = s;
    }
    eq.process(buf.data(), 512);
    float maxVal = 0.0f;
    for (float v : buf) {
        maxVal = std::max(maxVal, std::fabs(v));
    }
    assert(maxVal > 0.26f); // 32 Hz boosted
}

void testPeakLimiterAndCompressor() {
    pulsedsp::Compressor comp;
    comp.setSampleRate(48000.0);
    comp.setPreset(pulsedsp::CompressorPreset::RoughRiderPunch);

    pulsedsp::PeakLimiter limiter;
    limiter.setSampleRate(48000.0);
    limiter.setEnabled(true);

    // +12 dB sine input (amplitude ~4.0)
    std::vector<float> buf(2048 * 2);
    for (size_t i = 0; i < 2048; ++i) {
        const float s = 4.0f * std::sin(2.0f * static_cast<float>(kPi) * 1000.0f * static_cast<float>(i) / 48000.0f);
        buf[i * 2] = s;
        buf[i * 2 + 1] = s;
    }

    comp.process(buf.data(), 2048);
    limiter.process(buf.data(), 2048);

    for (float v : buf) {
        assert(std::fabs(v) <= pulsedsp::PeakLimiter::kCeilingLinear + 1e-6f);
    }
}

void testLrcParser() {
    const std::string lrc =
        "[ar:Artist]\n"
        "[ti:Song]\n"
        "[offset:500]\n"
        "[00:10.50][00:20.00] Chorus line\n"
        "[00:05.00] First line\n";

    const auto doc = pulsedsp::LrcParser::parse(lrc);
    assert(doc.hasSyncedTimestamps);
    assert(doc.offsetMs == 500);
    assert(doc.lines.size() == 3);
    assert(doc.lines[0].timeMs == 4500 && doc.lines[0].text == "First line");
    assert(doc.lines[1].timeMs == 10000 && doc.lines[1].text == "Chorus line");
    assert(doc.lines[2].timeMs == 19500 && doc.lines[2].text == "Chorus line");

    PulseLrcDocumentC cdoc = pulse_lrc_parse(lrc.c_str());
    assert(cdoc.has_synced_timestamps == 1);
    assert(cdoc.line_count == 3);
    pulse_lrc_free(cdoc);
}

void testDSPPipelineControls() {
    pulsedsp::DSPPipeline pipe;
    pipe.setSampleRate(48000.0);
    assert(std::fabs(pipe.speed() - 1.0f) < 1e-6f);

    constexpr size_t kFrames = 1024;
    std::vector<float> src(kFrames * 2);
    for (size_t i = 0; i < kFrames; ++i) {
        const float v = 0.5f * std::sin(2.0f * static_cast<float>(kPi) * 200.0f * static_cast<float>(i) / 48000.0f);
        src[i * 2] = v;
        src[i * 2 + 1] = v;
    }

    // 1) Bypassed compressor + flat EQ + limiter off -> unity after 64-sample fade-in
    pipe.setCompressorBypass(true);
    pipe.setEQBypass(true);
    pipe.setLimiterEnabled(false);
    pipe.ringBuffer().write(src.data(), kFrames);
    std::vector<float> out(kFrames * 2, 0.0f);
    double consumed = 0.0;
    const size_t n = pipe.processFull(out.data(), kFrames, consumed);
    assert(n == kFrames);
    for (size_t i = 128; i < kFrames * 2; ++i) {
        assert(std::fabs(out[i] - src[i]) < 1e-5f);
    }

    // 2) Active compressor with custom params & output gain measurably changes output
    pipe.setCompressorBypass(false);
    pipe.setCompressorParams(-28.0f, 8.0f, 2.0f, 40.0f, 1.0f);
    pipe.setCompressorOutputGainDb(6.0f);
    pipe.ringBuffer().clear();
    pipe.resetDSPState();
    pipe.ringBuffer().write(src.data(), kFrames);
    std::vector<float> compOut(kFrames * 2, 0.0f);
    pipe.processFull(compOut.data(), kFrames, consumed);
    double diffEnergy = 0.0;
    for (size_t i = 128; i < kFrames * 2; ++i) {
        const double d = static_cast<double>(compOut[i]) - static_cast<double>(src[i]);
        diffEnergy += d * d;
    }
    assert(diffEnergy > 0.1);

    // 3) Limiter enabled clamps peaks to -0.5 dB even with +12 dB output gain
    pipe.setLimiterEnabled(true);
    pipe.setCompressorOutputGainDb(12.0f);
    pipe.ringBuffer().clear();
    pipe.resetDSPState();
    pipe.ringBuffer().write(src.data(), kFrames);
    pipe.processFull(compOut.data(), kFrames, consumed);
    for (float v : compOut) {
        assert(std::fabs(v) <= pulsedsp::PeakLimiter::kCeilingLinear + 1e-5f);
    }

    // 4) EQ band gain triggers dirty recalculation
    pipe.setCompressorBypass(true);
    pipe.setLimiterEnabled(false);
    pipe.setEQBypass(false);
    pipe.setEQBandGain(2, 9.0f);
    pipe.ringBuffer().clear();
    pipe.resetDSPState();
    pipe.ringBuffer().write(src.data(), kFrames);
    std::vector<float> eqOut(kFrames * 2, 0.0f);
    pipe.processFull(eqOut.data(), kFrames, consumed);
    double eqDiff = 0.0;
    for (size_t i = 128; i < kFrames * 2; ++i) {
        const double d = static_cast<double>(eqOut[i]) - static_cast<double>(src[i]);
        eqDiff += d * d;
    }
    assert(eqDiff > 0.05);

    // 5) Gain reduction meter tracks compression & sidechain HPF attenuates 50 Hz detector energy
    std::vector<float> bass(4096 * 2);
    for (size_t i = 0; i < 4096; ++i) {
        const float v = 0.8f * std::sin(2.0f * static_cast<float>(kPi) * 50.0f * static_cast<float>(i) / 48000.0f);
        bass[i * 2] = v;
        bass[i * 2 + 1] = v;
    }
    pipe.setEQBypass(true);
    pipe.setCompressorBypass(false);
    pipe.setCompressorParams(-28.0f, 8.0f, 2.0f, 40.0f, 1.0f);
    pipe.setCompressorSidechainHpfHz(20.0f);
    pipe.ringBuffer().clear();
    pipe.resetDSPState();
    pipe.ringBuffer().write(bass.data(), 4096);
    std::vector<float> bassOut(4096 * 2, 0.0f);
    pipe.processFull(bassOut.data(), 4096, consumed);
    const float grLowHpf = pipe.getCompressorGainReductionDb();
    assert(grLowHpf < -3.0f);

    pipe.setCompressorSidechainHpfHz(400.0f);
    pipe.ringBuffer().clear();
    pipe.resetDSPState();
    pipe.ringBuffer().write(bass.data(), 4096);
    pipe.processFull(bassOut.data(), 4096, consumed);
    const float grHighHpf = pipe.getCompressorGainReductionDb();
    assert(grHighHpf > grLowHpf + 3.0f);

    pipe.setCompressorBypass(true);
    assert(pipe.getCompressorGainReductionDb() == 0.0f);
}

} // namespace

int main() {
    testRingBuffer();
    testVarispeedResampler();
    testBiquadEQ();
    testPeakLimiterAndCompressor();
    testLrcParser();
    testDSPPipelineControls();
    std::printf("All CoreDSP unit tests passed.\n");
    return 0;
}
