#include "PulseDSP/BiquadEQ.hpp"
#include "PulseDSP/Compressor.hpp"
#include "PulseDSP/DSPPipeline.hpp"
#include "PulseDSP/LoudnessMeter.hpp"
#include "PulseDSP/LrcParser.hpp"
#include "PulseDSP/PeakLimiter.hpp"
#include "PulseDSP/PulseDSP_CAPI.h"
#include "PulseDSP/RingBuffer.hpp"
#include "PulseDSP/VarispeedResampler.hpp"

#include <algorithm>
#include <atomic>
#include <cassert>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <limits>
#include <memory>
#include <new>
#include <string>
#include <thread>
#include <vector>

namespace {
std::atomic<bool> gCountAllocs{false};
std::atomic<size_t> gAllocCount{0};
} // namespace

#if defined(__GNUC__) || defined(__clang__)
#define TEST_NOINLINE __attribute__((noinline))
#else
#define TEST_NOINLINE
#endif

TEST_NOINLINE void* operator new(size_t size) {
    if (gCountAllocs.load(std::memory_order_relaxed)) {
        gAllocCount.fetch_add(1, std::memory_order_relaxed);
    }
    void* p = std::malloc(size == 0 ? 1 : size);
    if (!p) throw std::bad_alloc();
    return p;
}

TEST_NOINLINE void operator delete(void* ptr) noexcept {
    std::free(ptr);
}

TEST_NOINLINE void operator delete(void* ptr, size_t) noexcept {
    std::free(ptr);
}

TEST_NOINLINE void* operator new[](size_t size) {
    if (gCountAllocs.load(std::memory_order_relaxed)) {
        gAllocCount.fetch_add(1, std::memory_order_relaxed);
    }
    void* p = std::malloc(size == 0 ? 1 : size);
    if (!p) throw std::bad_alloc();
    return p;
}

TEST_NOINLINE void operator delete[](void* ptr) noexcept {
    std::free(ptr);
}

TEST_NOINLINE void operator delete[](void* ptr, size_t) noexcept {
    std::free(ptr);
}

namespace {
constexpr double kPi = 3.14159265358979323846;

bool allFinite(const std::vector<float>& buf) {
    for (float v : buf) {
        if (!std::isfinite(v)) {
            return false;
        }
    }
    return true;
}

void testRingBuffer() {
    auto rbPtr = std::make_unique<pulsedsp::RingBuffer>();
    auto& rb = *rbPtr;
    assert(rb.availableRead() == 0);
    assert(rb.availableWrite() == pulsedsp::RingBuffer::kCapacityFrames);

    // Null pointer and zero-frame safety
    assert(rb.write(nullptr, 128) == 0);
    assert(rb.peek(nullptr, 128) == 0);
    assert(rb.read(nullptr, 128) == 0);
    float dummy[4]{};
    assert(rb.write(dummy, 0) == 0);
    assert(rb.peek(dummy, 0) == 0);
    assert(rb.read(dummy, 0) == 0);
    assert(rb.discard(0) == 0);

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

    // Peek does not advance readPos; discard does
    rb.clear();
    assert(rb.availableRead() == 0);
    std::vector<float> sample(8 * 2);
    for (size_t i = 0; i < 8; ++i) {
        sample[i * 2] = static_cast<float>(i + 1);
        sample[i * 2 + 1] = static_cast<float>(i + 101);
    }
    assert(rb.write(sample.data(), 8) == 8);
    std::vector<float> peeked(8 * 2, 0.0f);
    assert(rb.peek(peeked.data(), 8) == 8);
    assert(rb.availableRead() == 8);
    assert(peeked == sample);
    assert(rb.discard(3) == 3);
    assert(rb.availableRead() == 5);
    std::vector<float> tail(5 * 2, 0.0f);
    assert(rb.read(tail.data(), 5) == 5);
    assert(std::fabs(tail[0] - 4.0f) < 1e-6f);
    assert(rb.availableRead() == 0);

    // Full-capacity write rejection
    std::vector<float> big(pulsedsp::RingBuffer::kCapacityFrames * 2, 0.5f);
    assert(rb.write(big.data(), pulsedsp::RingBuffer::kCapacityFrames) == pulsedsp::RingBuffer::kCapacityFrames);
    assert(rb.availableWrite() == 0);
    assert(rb.write(sample.data(), 8) == 0);

    rb.clear();
    assert(rb.availableRead() == 0);
    assert(rb.availableWrite() == pulsedsp::RingBuffer::kCapacityFrames);
}

void testVarispeedResampler() {
    auto rbPtr = std::make_unique<pulsedsp::RingBuffer>();
    auto& rb = *rbPtr;
    pulsedsp::VarispeedResampler resampler;

    constexpr size_t kFrames = 4096;
    std::vector<float> src(kFrames * 2);
    for (size_t i = 0; i < kFrames; ++i) {
        const float v = std::sin(2.0f * static_cast<float>(kPi) * 440.0f * static_cast<float>(i) / 48000.0f);
        src[i * 2] = v;
        src[i * 2 + 1] = v * 0.5f;
    }

    // Null / zero-frame safety
    double consumed = 0.0;
    assert(resampler.process(rb, nullptr, 128, 1.0f, consumed) == 0);
    assert(consumed == 0.0);

    // 1.00x Zero-CPU bit-exact bypass
    rb.write(src.data(), 1024);
    std::vector<float> out(1024 * 2, 0.0f);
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

    // Smooth transitions 0.50x -> 0.75x -> 1.00x -> 1.35x -> 2.00x -> 1.00x -> 0.50x
    // Verify no clicks/discontinuities at buffer boundaries and accurate source consumption.
    constexpr size_t kLongFrames = 65536;
    std::vector<float> longSrc(kLongFrames * 2);
    for (size_t i = 0; i < kLongFrames; ++i) {
        const float v = 0.8f * std::sin(2.0f * static_cast<float>(kPi) * 440.0f * static_cast<float>(i) / 48000.0f);
        longSrc[i * 2] = v;
        longSrc[i * 2 + 1] = -v;
    }
    rb.clear();
    resampler.reset();
    rb.write(longSrc.data(), kLongFrames);
    const size_t initialAvail = rb.availableRead();

    const float rates[] = {0.50f, 0.75f, 1.00f, 1.35f, 2.00f, 1.35f, 1.00f, 0.75f, 0.50f};
    const size_t blockSizes[] = {256, 513, 128, 7, 1, 13, 512, 333, 256};
    bool hasPrevSample = false;
    float prevL = 0.0f;
    float prevR = 0.0f;
    double totalConsumed = 0.0;

    for (int step = 0; step < 36; ++step) {
        const float rate = rates[step % (sizeof(rates) / sizeof(rates[0]))];
        const size_t block = blockSizes[step % (sizeof(blockSizes) / sizeof(blockSizes[0]))];
        std::vector<float> chunk(block * 2, 0.0f);
        double c = 0.0;
        const size_t n = resampler.process(rb, chunk.data(), block, rate, c);
        assert(n == block);
        assert(allFinite(chunk));
        totalConsumed += c;

        // First few samples ramp from zero history only on very first block
        if (hasPrevSample && block > 0) {
            const float seamDiffL = std::fabs(chunk[0] - prevL);
            const float seamDiffR = std::fabs(chunk[1] - prevR);
            assert(seamDiffL < 0.15f);
            assert(seamDiffR < 0.15f);
        }
        if (step >= 1) {
            for (size_t i = 1; i < n; ++i) {
                assert(std::fabs(chunk[i * 2] - chunk[(i - 1) * 2]) < 0.15f);
                assert(std::fabs(chunk[i * 2 + 1] - chunk[(i - 1) * 2 + 1]) < 0.15f);
            }
        }
        prevL = chunk[(n - 1) * 2];
        prevR = chunk[(n - 1) * 2 + 1];
        hasPrevSample = true;
    }

    const size_t remaining = rb.availableRead();
    const double actualDepleted = static_cast<double>(initialAvail - remaining);
    assert(std::fabs(totalConsumed - actualDepleted) < 2.0);

    // Underrun zero-fill
    rb.clear();
    resampler.reset();
    rb.write(src.data(), 10);
    std::vector<float> under(64 * 2, 99.0f);
    const size_t underProduced = resampler.process(rb, under.data(), 64, 1.0f, consumed);
    assert(underProduced == 10);
    for (size_t i = 10 * 2; i < 64 * 2; ++i) {
        assert(under[i] == 0.0f);
    }

    // NaN / Inf / out-of-range rate sanitization
    rb.clear();
    resampler.reset();
    rb.write(src.data(), 2048);
    const float badRates[] = {
        std::numeric_limits<float>::quiet_NaN(),
        std::numeric_limits<float>::infinity(),
        -std::numeric_limits<float>::infinity(),
        0.1f,
        5.0f
    };
    for (float br : badRates) {
        std::vector<float> tmp(128 * 2, 0.0f);
        double c = 0.0;
        const size_t n = resampler.process(rb, tmp.data(), 128, br, c);
        assert(n == 128);
        assert(allFinite(tmp));
        assert(std::isfinite(c));
    }
}

void testBiquadEQ() {
    pulsedsp::BiquadEQ eq;
    eq.setSampleRate(48000.0);
    assert(eq.isFlatOrBypassed());

    std::vector<float> buf(512 * 2, 0.25f);
    std::vector<float> orig = buf;
    eq.process(nullptr, 512);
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

    // Extreme +12 dB on all bands stays finite
    std::array<float, pulsedsp::BiquadEQ::kNumBands> maxGains{};
    maxGains.fill(12.0f);
    eq.reset();
    eq.setAllBandGains(maxGains);
    std::vector<float> hot(1024 * 2);
    for (size_t i = 0; i < 1024; ++i) {
        const float s = 0.5f * std::sin(2.0f * static_cast<float>(kPi) * 1000.0f * static_cast<float>(i) / 48000.0f);
        hot[i * 2] = s;
        hot[i * 2 + 1] = s;
    }
    eq.process(hot.data(), 1024);
    assert(allFinite(hot));

    // NaN gain & NaN/Inf/denormal inputs do not poison filter state
    eq.setBandGain(0, std::numeric_limits<float>::quiet_NaN());
    eq.setBandGain(5, 6.0f);
    std::vector<float> dirty = {
        std::numeric_limits<float>::quiet_NaN(), std::numeric_limits<float>::infinity(),
        -std::numeric_limits<float>::infinity(), 1e-35f,
        0.1f, -0.1f,
        0.2f, -0.2f
    };
    eq.process(dirty.data(), dirty.size() / 2);
    assert(allFinite(dirty));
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
        assert(std::isfinite(v));
        assert(std::fabs(v) <= pulsedsp::PeakLimiter::kCeilingLinear + 1e-6f);
    }

    // Extreme +24 dB sine directly into PeakLimiter -> strictly clamped to -0.5 dB
    limiter.reset();
    std::vector<float> extreme(4096 * 2);
    for (size_t i = 0; i < 4096; ++i) {
        const float s = 16.0f * std::sin(2.0f * static_cast<float>(kPi) * 1000.0f * static_cast<float>(i) / 48000.0f);
        extreme[i * 2] = s;
        extreme[i * 2 + 1] = -s;
    }
    limiter.process(extreme.data(), 4096);
    for (float v : extreme) {
        assert(std::isfinite(v));
        assert(std::fabs(v) <= pulsedsp::PeakLimiter::kCeilingLinear + 1e-6f);
    }

    // Attack time comparison: fast (2 ms) vs slow (80 ms) on a sudden loud burst
    auto measureBurstEarlyGr = [](float attackMs, float releaseMs) {
        pulsedsp::Compressor c;
        c.setSampleRate(48000.0);
        c.setThresholdDb(-24.0f);
        c.setRatio(8.0f);
        c.setAttackMs(attackMs);
        c.setReleaseMs(releaseMs);
        c.setMakeupDb(0.0f);
        c.setMix(1.0f);
        constexpr size_t kEarlyFrames = 480; // 10 ms @ 48 kHz
        std::vector<float> b(kEarlyFrames * 2);
        for (size_t i = 0; i < kEarlyFrames; ++i) {
            const float s = 0.8f * std::sin(2.0f * static_cast<float>(kPi) * 1000.0f * static_cast<float>(i) / 48000.0f);
            b[i * 2] = s;
            b[i * 2 + 1] = s;
        }
        c.process(b.data(), kEarlyFrames);
        return c.getGainReductionDb();
    };
    const float grFastAttack = measureBurstEarlyGr(2.0f, 80.0f);
    const float grSlowAttack = measureBurstEarlyGr(80.0f, 80.0f);
    assert(grFastAttack < grSlowAttack - 2.0f);

    // Release time comparison: fast (20 ms) vs slow (400 ms) after loud burst -> quiet tail
    auto measureTailRecoveryGr = [](float releaseMs) {
        pulsedsp::Compressor c;
        c.setSampleRate(48000.0);
        c.setThresholdDb(-24.0f);
        c.setRatio(8.0f);
        c.setAttackMs(2.0f);
        c.setReleaseMs(releaseMs);
        c.setMakeupDb(0.0f);
        c.setMix(1.0f);
        constexpr size_t kBurst = 2400; // 50 ms loud
        constexpr size_t kTail = 1920;  // 40 ms quiet
        std::vector<float> burst(kBurst * 2);
        for (size_t i = 0; i < kBurst; ++i) {
            const float s = 0.8f * std::sin(2.0f * static_cast<float>(kPi) * 1000.0f * static_cast<float>(i) / 48000.0f);
            burst[i * 2] = s;
            burst[i * 2 + 1] = s;
        }
        c.process(burst.data(), kBurst);
        std::vector<float> quiet(kTail * 2, 0.0f);
        c.process(quiet.data(), kTail);
        // Check GR on one more quiet block after 100 ms
        std::vector<float> probe(256 * 2, 0.001f);
        c.process(probe.data(), 256);
        return c.getGainReductionDb();
    };
    const float grFastRelease = measureTailRecoveryGr(20.0f);
    const float grSlowRelease = measureTailRecoveryGr(400.0f);
    assert(grFastRelease > grSlowRelease + 2.0f);

    // NaN / Inf / huge / denormal resilience + NaN parameter setters
    comp.reset();
    comp.setThresholdDb(std::numeric_limits<float>::quiet_NaN());
    comp.setRatio(std::numeric_limits<float>::infinity());
    comp.setAttackMs(std::numeric_limits<float>::quiet_NaN());
    comp.setReleaseMs(-std::numeric_limits<float>::infinity());
    comp.setMakeupDb(std::numeric_limits<float>::quiet_NaN());
    comp.setSidechainHpfHz(std::numeric_limits<float>::quiet_NaN());
    comp.setMix(std::numeric_limits<float>::quiet_NaN());
    comp.setMix(1.0f);
    limiter.reset();
    std::vector<float> toxic(512 * 2, 0.0f);
    toxic[0] = std::numeric_limits<float>::quiet_NaN();
    toxic[1] = std::numeric_limits<float>::infinity();
    toxic[2] = -std::numeric_limits<float>::infinity();
    toxic[3] = 1e25f;
    toxic[4] = -1e25f;
    toxic[5] = 1e-35f;
    for (size_t i = 6; i < toxic.size(); ++i) {
        toxic[i] = 0.5f * std::sin(static_cast<float>(i) * 0.1f);
    }
    comp.process(toxic.data(), toxic.size() / 2);
    assert(allFinite(toxic));
    limiter.process(toxic.data(), toxic.size() / 2);
    for (float v : toxic) {
        assert(std::isfinite(v));
        assert(std::fabs(v) <= pulsedsp::PeakLimiter::kCeilingLinear + 1e-6f);
    }

    // Mix == 0 sanitizes non-finite samples without modifying normal ones
    comp.setMix(0.0f);
    std::vector<float> dryCheck = {std::numeric_limits<float>::quiet_NaN(), 0.25f, std::numeric_limits<float>::infinity(), -0.5f};
    comp.process(dryCheck.data(), 2);
    assert(allFinite(dryCheck));
    assert(std::fabs(dryCheck[1] - 0.25f) < 1e-6f);
    assert(std::fabs(dryCheck[3] + 0.5f) < 1e-6f);

    // Null pointer safety
    comp.process(nullptr, 64);
    limiter.process(nullptr, 64);
}

void testLrcParser() {
    // 1) Standard LRC with metadata, offset, multiple timestamps, chronological sort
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
    assert(doc.lines[0].plainText == "First line");
    assert(doc.lines[0].words.empty());
    assert(doc.lines[1].timeMs == 10000 && doc.lines[1].text == "Chorus line");
    assert(doc.lines[2].timeMs == 19500 && doc.lines[2].text == "Chorus line");

    PulseLrcDocumentC cdoc = pulse_lrc_parse(lrc.c_str());
    assert(cdoc.has_synced_timestamps == 1);
    assert(cdoc.line_count == 3);
    pulse_lrc_free(cdoc);

    // 2) UTF-8 BOM, CRLF, empty lines, Cyrillic, timestamped empty break line
    const std::string bomLrc =
        "\xEF\xBB\xBF[00:01.00] Привет мир\r\n"
        "\r\n"
        "   \t  \r\n"
        "[00:15.00]\r\n"
        "[00:20.500] Вторая строка\r\n";
    const auto bomDoc = pulsedsp::LrcParser::parse(bomLrc);
    assert(bomDoc.hasSyncedTimestamps);
    assert(bomDoc.lines.size() == 3);
    assert(bomDoc.lines[0].timeMs == 1000 && bomDoc.lines[0].text == "Привет мир");
    assert(bomDoc.lines[1].timeMs == 15000 && bomDoc.lines[1].text.empty());
    assert(bomDoc.lines[2].timeMs == 20500 && bomDoc.lines[2].text == "Вторая строка");

    // 3) Enhanced LRC with word-by-word <mm:ss.xx>, <mm:ss.xxx>, <mm:ss> tags + offset
    const std::string enhanced =
        "[offset:100]\n"
        "[00:02.00]<00:02.10>Hello <00:02.500>world <00:03>today\n";
    const auto enhDoc = pulsedsp::LrcParser::parse(enhanced);
    assert(enhDoc.hasSyncedTimestamps);
    assert(enhDoc.lines.size() == 1);
    assert(enhDoc.lines[0].timeMs == 1900);
    // Raw text preserves inline word tags for C API / legacy Swift & Kotlin callers
    assert(enhDoc.lines[0].text == "<00:02.10>Hello <00:02.500>world <00:03>today");
    assert(enhDoc.lines[0].plainText == "Hello world today");
    assert(enhDoc.lines[0].words.size() == 3);
    assert(enhDoc.lines[0].words[0].timeMs == 2000 && enhDoc.lines[0].words[0].text == "Hello ");
    assert(enhDoc.lines[0].words[1].timeMs == 2400 && enhDoc.lines[0].words[1].text == "world ");
    assert(enhDoc.lines[0].words[2].timeMs == 2900 && enhDoc.lines[0].words[2].text == "today");

    // 4) Broken / malformed timestamps and extreme offsets (must not crash or trigger UB)
    const std::string broken =
        "[offset:-999999999999999999]\n"
        "[99:xx.00] Bad seconds\n"
        "[12:] Missing seconds\n"
        "[:34] Missing minutes\n"
        "[00:10.] Trailing dot\n"
        "[9999999999999999:00.00] Huge minutes\n"
        "[00:9999999999999999.00] Huge seconds\n"
        "[00:10.00 unclosed bracket\n"
        "[not:a:timestamp] Literal text\n";
    const auto brokenDoc = pulsedsp::LrcParser::parse(broken);
    assert(!brokenDoc.hasSyncedTimestamps);
    assert(!brokenDoc.lines.empty());
    assert(brokenDoc.offsetMs >= -3600000 && brokenDoc.offsetMs <= 3600000);

    // 5) Serialize roundtrip
    const std::string serialized = pulsedsp::LrcParser::serialize(bomDoc.lines);
    assert(serialized.find("[00:01.00]Привет мир") != std::string::npos);
    assert(serialized.find("[00:20.50]Вторая строка") != std::string::npos);

    // 6) C API null & empty safety
    PulseLrcDocumentC nullDoc = pulse_lrc_parse(nullptr);
    assert(nullDoc.line_count == 0 && nullDoc.lines == nullptr);
    pulse_lrc_free(nullDoc);
    PulseLrcDocumentC emptyDoc = pulse_lrc_parse("");
    assert(emptyDoc.line_count == 0 && emptyDoc.lines == nullptr);
    pulse_lrc_free(emptyDoc);
}

void testDSPPipelineControls() {
    auto pipePtr = std::make_unique<pulsedsp::DSPPipeline>();
    auto& pipe = *pipePtr;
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

    // 3) Extreme EQ + compressor makeup + output gains with limiter enabled stay strictly <= -0.5 dB
    pipe.setEQBypass(false);
    for (size_t b = 0; b < pulsedsp::BiquadEQ::kNumBands; ++b) {
        pipe.setEQBandGain(b, 12.0f);
    }
    pipe.setCompressorMakeupDb(24.0f);
    pipe.setCompressorOutputGainDb(12.0f);
    pipe.setPostEqOutputGainDb(12.0f);
    pipe.setLimiterEnabled(true);
    pipe.ringBuffer().clear();
    pipe.resetDSPState();
    pipe.ringBuffer().write(src.data(), kFrames);
    pipe.processFull(compOut.data(), kFrames, consumed);
    for (float v : compOut) {
        assert(std::isfinite(v));
        assert(std::fabs(v) <= pulsedsp::PeakLimiter::kCeilingLinear + 1e-5f);
    }

    // Reset post-EQ / EQ gains for subsequent checks
    pipe.setPostEqOutputGainDb(0.0f);
    for (size_t b = 0; b < pulsedsp::BiquadEQ::kNumBands; ++b) {
        pipe.setEQBandGain(b, 0.0f);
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
    pipe.setCompressorMakeupDb(0.0f);
    pipe.setCompressorOutputGainDb(0.0f);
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

void testStereoWidth() {
    auto pipePtr = std::make_unique<pulsedsp::DSPPipeline>();
    auto& pipe = *pipePtr;
    pipe.setSampleRate(48000.0);
    pipe.setCompressorBypass(true);
    pipe.setEQBypass(true);
    pipe.setLimiterEnabled(false);

    constexpr size_t kFrames = 512;
    std::vector<float> src(kFrames * 2);
    for (size_t i = 0; i < kFrames; ++i) {
        src[i * 2] = 0.6f;      // L
        src[i * 2 + 1] = 0.2f;  // R -> Mid = 0.4, Side = 0.2
    }

    double consumed = 0.0;
    std::vector<float> out(kFrames * 2, 0.0f);

    // 1) Width = 1.0 -> identity (unchanged after fade-in)
    pipe.setStereoWidth(1.0f);
    pipe.ringBuffer().write(src.data(), kFrames);
    pipe.processFull(out.data(), kFrames, consumed);
    for (size_t i = 128; i < kFrames; ++i) {
        assert(std::fabs(out[i * 2] - 0.6f) < 1e-5f);
        assert(std::fabs(out[i * 2 + 1] - 0.2f) < 1e-5f);
    }

    // 2) Width = 0.0 -> mono (L == R == Mid = 0.4)
    pipe.setStereoWidth(0.0f);
    pipe.ringBuffer().clear();
    pipe.resetDSPState();
    pipe.ringBuffer().write(src.data(), kFrames);
    pipe.processFull(out.data(), kFrames, consumed);
    for (size_t i = 128; i < kFrames; ++i) {
        assert(std::fabs(out[i * 2] - 0.4f) < 1e-4f);
        assert(std::fabs(out[i * 2 + 1] - 0.4f) < 1e-4f);
    }

    // 3) Width = 1.5 -> wider (Side = 0.2 * 1.5 = 0.3 -> L = 0.7, R = 0.1)
    pipe.setStereoWidth(1.5f);
    pipe.ringBuffer().clear();
    pipe.resetDSPState();
    pipe.ringBuffer().write(src.data(), kFrames);
    pipe.processFull(out.data(), kFrames, consumed);
    for (size_t i = 128; i < kFrames; ++i) {
        assert(std::fabs(out[i * 2] - 0.7f) < 1e-4f);
        assert(std::fabs(out[i * 2 + 1] - 0.1f) < 1e-4f);
    }

    // 4) C API clamp & null-safety check
    PulseDSPHandle h = pulse_dsp_create(48000.0);
    pulse_dsp_set_stereo_width(h, 5.0f);
    pulse_dsp_set_stereo_width(h, -1.0f);
    double c = 0.0;
    assert(pulse_dsp_process_full(h, nullptr, 128, &c) == 0);
    assert(c == 0.0);
    pulse_dsp_destroy(h);
}

void testLoudnessMeter() {
    constexpr double kSr = 48000.0;
    constexpr size_t kTwoSec = static_cast<size_t>(kSr * 2.0);
    std::vector<float> buf(kTwoSec * 2, 0.0f);

    // 1) Silence -> <= -70 LUFS (kMinValidLufs) and zero peak
    pulsedsp::LoudnessMeter meter(kSr);
    meter.process(buf.data(), kTwoSec);
    assert(meter.integratedLufs() <= -70.0f);
    assert(meter.samplePeak() == 0.0f);

    // 2) Short buffer (< 400 ms) -> kMinValidLufs
    meter.reset();
    std::vector<float> shortBuf(static_cast<size_t>(kSr * 0.2) * 2, 0.5f);
    meter.process(shortBuf.data(), static_cast<size_t>(kSr * 0.2));
    assert(meter.integratedLufs() <= -99.0f);

    // 3) Reference dual-mono 1 kHz sine at -23 LUFS and -14 LUFS (48 kHz)
    auto fillSine = [&](std::vector<float>& target, double sr, double amp, size_t frames) {
        for (size_t i = 0; i < frames; ++i) {
            const float v = static_cast<float>(amp * std::sin(2.0 * kPi * 1000.0 * static_cast<double>(i) / sr));
            target[i * 2] = v;
            target[i * 2 + 1] = v;
        }
    };

    const double amp23 = std::pow(10.0, -23.0 / 20.0);
    fillSine(buf, kSr, amp23, kTwoSec);
    meter.reset();
    meter.process(buf.data(), kTwoSec);
    const float lufs23 = meter.integratedLufs();
    std::printf("  1 kHz -23 LUFS @ 48k measured: %.3f LUFS (peak %.4f)\n", lufs23, meter.samplePeak());
    assert(std::fabs(lufs23 - (-23.0f)) <= 0.1f);
    assert(std::fabs(meter.samplePeak() - static_cast<float>(amp23)) <= 0.002f);

    const double amp14 = std::pow(10.0, -14.0 / 20.0);
    fillSine(buf, kSr, amp14, kTwoSec);
    meter.reset();
    meter.process(buf.data(), kTwoSec);
    const float lufs14 = meter.integratedLufs();
    std::printf("  1 kHz -14 LUFS @ 48k measured: %.3f LUFS (peak %.4f)\n", lufs14, meter.samplePeak());
    assert(std::fabs(lufs14 - (-14.0f)) <= 0.1f);
    assert(std::fabs(meter.samplePeak() - static_cast<float>(amp14)) <= 0.002f);

    // 4) Reference dual-mono 1 kHz sine at -23 LUFS and -14 LUFS (44.1 kHz)
    constexpr double kSr44 = 44100.0;
    constexpr size_t kTwoSec44 = static_cast<size_t>(kSr44 * 2.0);
    std::vector<float> buf44(kTwoSec44 * 2, 0.0f);
    pulsedsp::LoudnessMeter meter44(kSr44);
    fillSine(buf44, kSr44, amp23, kTwoSec44);
    meter44.process(buf44.data(), kTwoSec44);
    assert(std::fabs(meter44.integratedLufs() - (-23.0f)) <= 0.1f);
    fillSine(buf44, kSr44, amp14, kTwoSec44);
    meter44.reset();
    meter44.process(buf44.data(), kTwoSec44);
    assert(std::fabs(meter44.integratedLufs() - (-14.0f)) <= 0.1f);

    // 5) Dual-mono 1 kHz sine at -33 LUFS
    const double amp33 = std::pow(10.0, -33.0 / 20.0);
    fillSine(buf, kSr, amp33, kTwoSec);
    meter.reset();
    meter.process(buf.data(), kTwoSec);
    const float lufs33 = meter.integratedLufs();
    std::printf("  1 kHz -33 LUFS @ 48k measured: %.3f LUFS\n", lufs33);
    assert(std::fabs(lufs33 - (-33.0f)) <= 0.1f);

    // 6) Impulse test: single 0.95 pulse inside 1 s buffer
    std::vector<float> impulse(static_cast<size_t>(kSr) * 2, 0.0f);
    impulse[static_cast<size_t>(kSr * 0.5) * 2] = 0.95f;
    impulse[static_cast<size_t>(kSr * 0.5) * 2 + 1] = -0.95f;
    meter.reset();
    meter.process(impulse.data(), static_cast<size_t>(kSr));
    assert(std::fabs(meter.samplePeak() - 0.95f) < 1e-4f);
    assert(std::isfinite(meter.integratedLufs()));

    // 7) NaN / Inf resilience
    std::vector<float> bad = {
        std::numeric_limits<float>::quiet_NaN(), std::numeric_limits<float>::infinity(),
        -std::numeric_limits<float>::infinity(), 0.25f
    };
    meter.reset();
    meter.process(bad.data(), 2);
    assert(std::isfinite(meter.samplePeak()));
    assert(std::fabs(meter.samplePeak() - 0.25f) < 1e-5f);
    assert(std::isfinite(meter.integratedLufs()));

    // 8) Gating: 2s at -23 LUFS + 4s at -50 LUFS -> relative gate (-10 LU) excludes the -50 LUFS tail
    std::vector<float> gated(static_cast<size_t>(kSr * 6.0) * 2, 0.0f);
    const double amp50 = std::pow(10.0, -50.0 / 20.0);
    for (size_t i = 0; i < kTwoSec; ++i) {
        const float v = static_cast<float>(amp23 * std::sin(2.0 * kPi * 1000.0 * static_cast<double>(i) / kSr));
        gated[i * 2] = v;
        gated[i * 2 + 1] = v;
    }
    for (size_t i = kTwoSec; i < static_cast<size_t>(kSr * 6.0); ++i) {
        const float v = static_cast<float>(amp50 * std::sin(2.0 * kPi * 1000.0 * static_cast<double>(i) / kSr));
        gated[i * 2] = v;
        gated[i * 2 + 1] = v;
    }
    meter.reset();
    meter.process(gated.data(), static_cast<size_t>(kSr * 6.0));
    const float lufsGated = meter.integratedLufs();
    std::printf("  Gated (-23 + -50 LUFS tail) measured: %.3f LUFS\n", lufsGated);
    assert(lufsGated > -24.5f && lufsGated < -22.5f);

    // 9) Peak-safe ReplayGain calculation & edge cases
    const float clampedGain = pulsedsp::LoudnessMeter::computeGainDb(-23.0f, 0.9f, -18.0f, 0.0f);
    assert(clampedGain > 0.8f && clampedGain < 1.0f);
    assert(pulsedsp::LoudnessMeter::computeGainDb(-100.0f, 0.0f, -18.0f, 0.0f) == 0.0f);
    assert(pulsedsp::LoudnessMeter::computeGainDb(std::numeric_limits<float>::quiet_NaN(), 0.5f, -18.0f, 0.0f) == 0.0f);

    // 10) Pre-compressor ReplayGain in DSPPipeline
    auto pipePtr = std::make_unique<pulsedsp::DSPPipeline>();
    auto& pipe = *pipePtr;
    pipe.setSampleRate(kSr);
    pipe.setCompressorBypass(true);
    pipe.setEQBypass(true);
    pipe.setLimiterEnabled(false);
    pipe.setReplayGainDb(-6.0f);
    pipe.resetDSPState();

    constexpr size_t kFrames = 512;
    std::vector<float> testIn(kFrames * 2, 0.5f);
    std::vector<float> testOut(kFrames * 2, 0.0f);
    double consumed = 0.0;
    pipe.ringBuffer().write(testIn.data(), kFrames);
    pipe.processFull(testOut.data(), kFrames, consumed);
    const float expected = 0.5f * std::pow(10.0f, -6.0f * 0.05f);
    assert(std::fabs(testOut[256 * 2] - expected) < 1e-3f);

    // 11) C API smoke test
    PulseLoudnessMeterHandle ch = pulse_loudness_create(kSr);
    pulse_loudness_process(ch, buf.data(), kTwoSec);
    assert(std::fabs(pulse_loudness_get_integrated_lufs(ch) - (-33.0f)) <= 0.1f);
    pulse_loudness_destroy(ch);
}

void testBassMonoBalanceCrossfeedAndGainMatch() {
    std::printf("[TEST] BassMono, Balance, Crossfeed, AutoGainMatch...\n");
    constexpr double kSr = 48000.0;
    constexpr size_t kFrames = 4096;

    // 1) Bass Mono: low-frequency side signal (60 Hz out-of-phase) attenuated when cutoff = 120 Hz
    {
        auto pipePtr = std::make_unique<pulsedsp::DSPPipeline>();
        auto& pipe = *pipePtr;
        pipe.setSampleRate(kSr);
        pipe.setCompressorBypass(true);
        pipe.setEQBypass(true);
        pipe.setLimiterEnabled(false);

        std::vector<float> lowSide(kFrames * 2, 0.0f);
        for (size_t i = 0; i < kFrames; ++i) {
            const float s = static_cast<float>(0.5 * std::sin(2.0 * kPi * 60.0 * static_cast<double>(i) / kSr));
            lowSide[i * 2] = s;
            lowSide[i * 2 + 1] = -s;
        }
        std::vector<float> outOff(kFrames * 2, 0.0f);
        std::vector<float> outOn(kFrames * 2, 0.0f);
        double consumed = 0.0;

        pipe.setBassMonoHz(0.0f);
        pipe.resetDSPState();
        pipe.ringBuffer().write(lowSide.data(), kFrames);
        pipe.processFull(outOff.data(), kFrames, consumed);

        pipe.setBassMonoHz(120.0f);
        pipe.resetDSPState();
        pipe.ringBuffer().write(lowSide.data(), kFrames);
        pipe.processFull(outOn.data(), kFrames, consumed);

        double rmsOff = 0.0;
        double rmsOn = 0.0;
        for (size_t i = kFrames / 2; i < kFrames; ++i) {
            const double sideOff = 0.5 * (outOff[i * 2] - outOff[i * 2 + 1]);
            const double sideOn = 0.5 * (outOn[i * 2] - outOn[i * 2 + 1]);
            rmsOff += sideOff * sideOff;
            rmsOn += sideOn * sideOn;
        }
        assert(rmsOn < rmsOff * 0.15);

        // High-frequency side signal (2 kHz) passes mostly intact
        std::vector<float> highSide(kFrames * 2, 0.0f);
        for (size_t i = 0; i < kFrames; ++i) {
            const float s = static_cast<float>(0.5 * std::sin(2.0 * kPi * 2000.0 * static_cast<double>(i) / kSr));
            highSide[i * 2] = s;
            highSide[i * 2 + 1] = -s;
        }
        pipe.resetDSPState();
        pipe.ringBuffer().write(highSide.data(), kFrames);
        pipe.processFull(outOn.data(), kFrames, consumed);
        double rmsHigh = 0.0;
        for (size_t i = kFrames / 2; i < kFrames; ++i) {
            const double sideOn = 0.5 * (outOn[i * 2] - outOn[i * 2 + 1]);
            rmsHigh += sideOn * sideOn;
        }
        assert(rmsHigh > rmsOff * 0.90);
    }

    // 2) L/R Balance: attenuation-only
    {
        auto pipePtr = std::make_unique<pulsedsp::DSPPipeline>();
        auto& pipe = *pipePtr;
        pipe.setSampleRate(kSr);
        pipe.setCompressorBypass(true);
        pipe.setEQBypass(true);
        pipe.setLimiterEnabled(false);

        std::vector<float> dc(kFrames * 2, 0.5f);
        std::vector<float> out(kFrames * 2, 0.0f);
        double consumed = 0.0;
        const float minus6 = std::pow(10.0f, -6.0f * 0.05f);

        pipe.setBalanceDb(6.0f); // attenuates Left
        pipe.resetDSPState();
        pipe.ringBuffer().write(dc.data(), kFrames);
        pipe.processFull(out.data(), kFrames, consumed);
        assert(std::fabs(out[(kFrames - 1) * 2] - 0.5f * minus6) < 1e-3f);
        assert(std::fabs(out[(kFrames - 1) * 2 + 1] - 0.5f) < 1e-3f);

        pipe.setBalanceDb(-6.0f); // attenuates Right
        pipe.resetDSPState();
        pipe.ringBuffer().write(dc.data(), kFrames);
        pipe.processFull(out.data(), kFrames, consumed);
        assert(std::fabs(out[(kFrames - 1) * 2] - 0.5f) < 1e-3f);
        assert(std::fabs(out[(kFrames - 1) * 2 + 1] - 0.5f * minus6) < 1e-3f);
    }

    // 3) Crossfeed: Left-only signal bleeds gently into Right when enabled
    {
        auto pipePtr = std::make_unique<pulsedsp::DSPPipeline>();
        auto& pipe = *pipePtr;
        pipe.setSampleRate(kSr);
        pipe.setCompressorBypass(true);
        pipe.setEQBypass(true);
        pipe.setLimiterEnabled(false);

        std::vector<float> leftOnly(kFrames * 2, 0.0f);
        for (size_t i = 0; i < kFrames; ++i) {
            leftOnly[i * 2] = static_cast<float>(0.5 * std::sin(2.0 * kPi * 300.0 * static_cast<double>(i) / kSr));
        }
        std::vector<float> out(kFrames * 2, 0.0f);
        double consumed = 0.0;

        pipe.setCrossfeedLevel(0.0f);
        pipe.resetDSPState();
        pipe.ringBuffer().write(leftOnly.data(), kFrames);
        pipe.processFull(out.data(), kFrames, consumed);
        float maxROff = 0.0f;
        for (size_t i = 128; i < kFrames; ++i) {
            maxROff = std::max(maxROff, std::fabs(out[i * 2 + 1]));
        }
        assert(maxROff == 0.0f);

        pipe.setCrossfeedLevel(1.0f);
        pipe.resetDSPState();
        pipe.ringBuffer().write(leftOnly.data(), kFrames);
        pipe.processFull(out.data(), kFrames, consumed);
        float maxROn = 0.0f;
        for (size_t i = 256; i < kFrames; ++i) {
            maxROn = std::max(maxROn, std::fabs(out[i * 2 + 1]));
        }
        assert(maxROn > 0.02f && maxROn < 0.25f);
    }

    // 4) Auto Gain Match: bypassed dry signal scales upward toward boosted wet RMS
    {
        auto pipePtr = std::make_unique<pulsedsp::DSPPipeline>();
        auto& pipe = *pipePtr;
        pipe.setSampleRate(kSr);
        pipe.setCompressorBypass(true);
        pipe.setEQBypass(true);
        pipe.setLimiterEnabled(false);
        pipe.setPostEqOutputGainDb(6.0f);
        pipe.setAutoGainMatch(true);
        pipe.setGlobalBypass(false);
        pipe.resetDSPState();

        std::vector<float> tone(2048 * 2, 0.0f);
        for (size_t i = 0; i < 2048; ++i) {
            const float s = static_cast<float>(0.2 * std::sin(2.0 * kPi * 1000.0 * static_cast<double>(i) / kSr));
            tone[i * 2] = s;
            tone[i * 2 + 1] = s;
        }
        std::vector<float> out(2048 * 2, 0.0f);
        double consumed = 0.0;

        for (int block = 0; block < 20; ++block) {
            pipe.ringBuffer().write(tone.data(), 2048);
            pipe.processFull(out.data(), 2048, consumed);
        }

        pipe.setGlobalBypass(true);
        pipe.ringBuffer().write(tone.data(), 2048);
        pipe.processFull(out.data(), 2048, consumed);
        double rmsMatched = 0.0;
        for (size_t i = 1024; i < 2048; ++i) {
            rmsMatched += out[i * 2] * out[i * 2];
        }
        rmsMatched = std::sqrt(rmsMatched / 1024.0);

        pipe.setAutoGainMatch(false);
        pipe.ringBuffer().write(tone.data(), 2048);
        pipe.processFull(out.data(), 2048, consumed);
        double rmsDry = 0.0;
        for (size_t i = 1024; i < 2048; ++i) {
            rmsDry += out[i * 2] * out[i * 2];
        }
        rmsDry = std::sqrt(rmsDry / 1024.0);
        assert(rmsMatched > rmsDry * 1.4);
    }
}

void testDenormalProtectionAndZeroAllocation() {
    auto pipePtr = std::make_unique<pulsedsp::DSPPipeline>();
    auto& pipe = *pipePtr;
    constexpr double kSr = 48000.0;
    constexpr size_t kBlock = 512;

    pipe.setSampleRate(kSr);
    pipe.setSpeed(1.15f);
    pipe.setReplayGainDb(-2.0f);
    pipe.setCompressorBypass(false);
    pipe.setCompressorPreset(pulsedsp::CompressorPreset::RoughRiderPunch);
    pipe.setCompressorOutputGainDb(1.5f);
    pipe.setEQBypass(false);
    for (size_t b = 0; b < pulsedsp::BiquadEQ::kNumBands; ++b) {
        pipe.setEQBandGain(b, (b % 2 == 0) ? 3.5f : -2.5f);
    }
    pipe.setStereoWidth(1.25f);
    pipe.setLimiterEnabled(true);
    pipe.setBassMonoHz(120.0f);
    pipe.setCrossfeedLevel(0.45f);
    pipe.setBalanceDb(-1.0f);
    pipe.setPeakMeterEnabled(true);
    pipe.setGlobalBypass(false);
    pipe.resetDSPState();

    // Feed subnormal/denormal inputs mixed with silence tail.
    std::vector<float> subnormalBlock(kBlock * 2, 1e-38f);
    std::vector<float> out(kBlock * 2, 0.0f);
    double consumed = 0.0;

    // Warm up dirty flags once before measuring strict RT zero-allocation.
    pipe.ringBuffer().write(subnormalBlock.data(), kBlock);
    pipe.processFull(out.data(), kBlock, consumed);

    gAllocCount.store(0, std::memory_order_relaxed);
    gCountAllocs.store(true, std::memory_order_seq_cst);
    for (int i = 0; i < 64; ++i) {
        pipe.ringBuffer().write(subnormalBlock.data(), kBlock);
        pipe.processFull(out.data(), kBlock, consumed);
        for (float v : out) {
            assert(std::isfinite(v));
        }
    }
    gCountAllocs.store(false, std::memory_order_seq_cst);
    assert(gAllocCount.load(std::memory_order_relaxed) == 0);
}

void testClickFreeBypassAndRateSmoothing() {
    auto pipePtr = std::make_unique<pulsedsp::DSPPipeline>();
    auto& pipe = *pipePtr;
    constexpr double kSr = 48000.0;
    constexpr size_t kBlock = 512;

    pipe.setSampleRate(kSr);
    pipe.setCompressorBypass(false);
    pipe.setCompressorPreset(pulsedsp::CompressorPreset::HeavySmash);
    pipe.setEQBypass(false);
    pipe.setEQBandGain(0, 9.0f);
    pipe.setEQBandGain(5, -6.0f);
    pipe.setLimiterEnabled(true);
    pipe.setCrossfeedLevel(0.8f);
    pipe.setSpeed(1.0f);
    pipe.resetDSPState();

    std::vector<float> tone(kBlock * 2, 0.0f);
    std::vector<float> out(kBlock * 2, 0.0f);
    double phase = 0.0;
    const double phaseInc = 2.0 * kPi * 440.0 / kSr;
    auto refillTone = [&]() {
        for (size_t i = 0; i < kBlock * 2; ++i) {
            const float s = static_cast<float>(0.6 * std::sin(phase));
            tone[i * 2] = s;
            tone[i * 2 + 1] = -s;
            phase += phaseInc;
        }
    };
    tone.resize(kBlock * 4);
    double consumed = 0.0;
    float prevL = 0.0f;
    float prevR = 0.0f;
    bool hasPrev = false;

    for (int block = 0; block < 40; ++block) {
        if (block == 10) {
            pipe.setEQBypass(true);
            pipe.setCompressorBypass(true);
            pipe.setLimiterEnabled(false);
            pipe.setCrossfeedLevel(0.0f);
            pipe.setSpeed(1.35f);
        } else if (block == 25) {
            pipe.setEQBypass(false);
            pipe.setCompressorBypass(false);
            pipe.setLimiterEnabled(true);
            pipe.setCrossfeedLevel(0.6f);
            pipe.setSpeed(0.85f);
        }
        refillTone();
        pipe.ringBuffer().write(tone.data(), kBlock * 2);
        const size_t n = pipe.processFull(out.data(), kBlock, consumed);
        assert(n == kBlock);
        assert(allFinite(out));
        if (hasPrev) {
            // Ensure no sharp click at block transition boundaries during bypass/rate toggles.
            assert(std::fabs(out[0] - prevL) < 0.35f);
            assert(std::fabs(out[1] - prevR) < 0.35f);
        }
        prevL = out[(n - 1) * 2];
        prevR = out[(n - 1) * 2 + 1];
        hasPrev = true;
    }
}

void benchmarkPipeline10Min48kHz() {
    constexpr double kSr = 48000.0;
    constexpr size_t kDurationSec = 600; // 10 minutes
    constexpr size_t kTotalFrames = static_cast<size_t>(kSr) * kDurationSec; // 28,800,000 frames
    constexpr size_t kBlock = 512;
    constexpr size_t kBlocks = kTotalFrames / kBlock;

    std::vector<float> src(kBlock * 4, 0.0f); // 1024 stereo frames per refill (>= 512 * 1.15)
    for (size_t i = 0; i < kBlock * 2; ++i) {
        const float s = static_cast<float>(0.45 * std::sin(2.0 * kPi * 440.0 * static_cast<double>(i) / kSr) +
                                           0.20 * std::sin(2.0 * kPi * 120.0 * static_cast<double>(i) / kSr));
        src[i * 2] = s;
        src[i * 2 + 1] = s * 0.9f;
    }
    std::vector<float> out(kBlock * 2, 0.0f);

    auto pipePtr = std::make_unique<pulsedsp::DSPPipeline>();
    auto& pipe = *pipePtr;
    pipe.setSampleRate(kSr);
    pipe.setSpeed(1.15f);
    pipe.setReplayGainDb(-1.5f);
    pipe.setCompressorBypass(false);
    pipe.setCompressorPreset(pulsedsp::CompressorPreset::RoughRiderPunch);
    pipe.setCompressorOutputGainDb(1.0f);
    pipe.setEQBypass(false);
    for (size_t b = 0; b < pulsedsp::BiquadEQ::kNumBands; ++b) {
        pipe.setEQBandGain(b, (b % 2 == 0) ? 2.5f : -2.0f);
    }
    pipe.setStereoWidth(1.2f);
    pipe.setLimiterEnabled(true);
    pipe.setBassMonoHz(120.0f);
    pipe.setCrossfeedLevel(0.35f);
    pipe.setBalanceDb(0.5f);
    pipe.setGlobalBypass(false);
    pipe.resetDSPState();

    // Warm up ring & dirty flags
    double consumed = 0.0;
    pipe.ringBuffer().write(src.data(), kBlock * 2);
    pipe.processFull(out.data(), kBlock, consumed);

    gAllocCount.store(0, std::memory_order_relaxed);
    gCountAllocs.store(true, std::memory_order_seq_cst);
    const auto t0 = std::chrono::steady_clock::now();
    for (size_t b = 0; b < kBlocks; ++b) {
        if (pipe.ringBuffer().availableRead() < kBlock * 2) {
            pipe.ringBuffer().write(src.data(), kBlock * 2);
        }
        const size_t n = pipe.processFull(out.data(), kBlock, consumed);
        (void)n;
    }
    const auto t1 = std::chrono::steady_clock::now();
    gCountAllocs.store(false, std::memory_order_seq_cst);
    const size_t rtAllocs = gAllocCount.load(std::memory_order_relaxed);
    assert(rtAllocs == 0);

    const double pipeMs = std::chrono::duration<double, std::milli>(t1 - t0).count();
    const double pipeXrt = (static_cast<double>(kDurationSec) * 1000.0) / pipeMs;
    std::printf("[Bench] DSPPipeline full active (10 min 48 kHz stereo, 1.15x + Comp + 10-band EQ + Limiter + Stage): %.2f ms (%.1fx RT), allocs=%zu\n",
                pipeMs, pipeXrt, rtAllocs);

    pulsedsp::LoudnessMeter meter(kSr);
    const auto l0 = std::chrono::steady_clock::now();
    for (size_t b = 0; b < kBlocks; ++b) {
        meter.process(src.data(), kBlock);
    }
    const auto l1 = std::chrono::steady_clock::now();
    const double meterMs = std::chrono::duration<double, std::milli>(l1 - l0).count();
    const double meterXrt = (static_cast<double>(kDurationSec) * 1000.0) / meterMs;
    std::printf("[Bench] LoudnessMeter BS.1770-4 (10 min 48 kHz stereo): %.2f ms (%.1fx RT), lufs=%.2f\n",
                meterMs, meterXrt, static_cast<double>(meter.integratedLufs()));
}

void testIntegrationSampleRateAndOddBlockSizes() {
    std::printf("[TEST] Integration: sample rates & odd block sizes...\n");
    const double sampleRates[] = {8000.0, 22050.0, 44100.0, 48000.0, 88200.0, 96000.0, 192000.0};
    const size_t blockSizes[] = {1, 3, 7, 15, 63, 127, 255, 257, 513, 1024, 4096};
    const float speeds[] = {0.50f, 1.00f, 2.00f};

    std::vector<float> src(16384 * 2, 0.0f);
    for (size_t i = 0; i < 16384; ++i) {
        const float s = static_cast<float>(0.85 * std::sin(2.0 * kPi * 440.0 * static_cast<double>(i) / 48000.0) +
                                           0.40 * std::sin(2.0 * kPi * 120.0 * static_cast<double>(i) / 48000.0));
        src[i * 2] = s;
        src[i * 2 + 1] = -s * 0.9f;
    }
    std::vector<float> out(4096 * 2, 0.0f);

    auto pipePtr = std::make_unique<pulsedsp::DSPPipeline>();
    auto& pipe = *pipePtr;

    for (double sr : sampleRates) {
        for (float spd : speeds) {
            pipe.ringBuffer().clear();
            pipe.setSampleRate(sr);
            pipe.setSpeed(spd);
            pipe.setReplayGainDb(2.0f);
            pipe.setCompressorBypass(false);
            pipe.setCompressorPreset(pulsedsp::CompressorPreset::RoughRiderPunch);
            pipe.setCompressorOutputGainDb(3.0f);
            pipe.setEQBypass(false);
            for (size_t b = 0; b < pulsedsp::BiquadEQ::kNumBands; ++b) {
                pipe.setEQBandGain(b, (b % 2 == 0) ? 4.0f : -3.0f);
            }
            pipe.setStereoWidth(1.3f);
            pipe.setLimiterEnabled(true);
            pipe.setBassMonoHz(120.0f);
            pipe.setCrossfeedLevel(0.4f);
            pipe.setBalanceDb(-1.5f);
            pipe.setGlobalBypass(false);
            pipe.resetDSPState();

            // Prime ring buffer and warm up dirty flags before RT alloc check.
            pipe.ringBuffer().write(src.data(), 16384);
            double consumed = 0.0;
            pipe.processFull(out.data(), 64, consumed);

            gAllocCount.store(0, std::memory_order_relaxed);
            gCountAllocs.store(true, std::memory_order_seq_cst);

            for (size_t bs : blockSizes) {
                if (pipe.ringBuffer().availableRead() < bs * 2 + 32) {
                    pipe.ringBuffer().write(src.data(), 16384);
                }
                const size_t produced = pipe.processFull(out.data(), bs, consumed);
                assert(produced == bs);
                for (size_t i = 0; i < bs * 2; ++i) {
                    assert(std::isfinite(out[i]));
                }
                // After bass mono/crossfeed/balance, verify peak stays bounded and sane.
                for (size_t i = 0; i < bs * 2; ++i) {
                    assert(std::fabs(out[i]) <= pulsedsp::PeakLimiter::kCeilingLinear + 0.05f);
                }
            }

            // Strictly verify limiter ceiling when post-limiter stages are bypassed.
            gCountAllocs.store(false, std::memory_order_seq_cst);
            assert(gAllocCount.load(std::memory_order_relaxed) == 0);
        }

        // Strict limiter ceiling check with bass mono / crossfeed / balance off.
        pipe.ringBuffer().clear();
        pipe.setBassMonoHz(0.0f);
        pipe.setCrossfeedLevel(0.0f);
        pipe.setBalanceDb(0.0f);
        pipe.setSpeed(1.0f);
        pipe.setLimiterEnabled(true);
        pipe.resetDSPState();
        pipe.ringBuffer().write(src.data(), 4096);
        double consumed = 0.0;
        const size_t n = pipe.processFull(out.data(), 4096, consumed);
        assert(n == 4096);
        for (size_t i = 0; i < n * 2; ++i) {
            assert(std::isfinite(out[i]));
            assert(std::fabs(out[i]) <= pulsedsp::PeakLimiter::kCeilingLinear + 1e-4f);
        }
    }
}

void testIntegrationNaNInfAndUnderrunRecovery() {
    std::printf("[TEST] Integration: NaN/Inf/extreme/subnormal & underrun recovery...\n");
    constexpr double kSr = 48000.0;
    constexpr size_t kBlock = 512;

    auto pipePtr = std::make_unique<pulsedsp::DSPPipeline>();
    auto& pipe = *pipePtr;
    pipe.setSampleRate(kSr);
    pipe.setSpeed(1.0f);
    pipe.setCompressorBypass(false);
    pipe.setEQBypass(false);
    pipe.setEQBandGain(0, 6.0f);
    pipe.setEQBandGain(5, 6.0f);
    pipe.setLimiterEnabled(true);
    pipe.setBassMonoHz(120.0f);
    pipe.setCrossfeedLevel(0.5f);
    pipe.setAutoGainMatch(true);
    pipe.setGlobalBypass(false);
    pipe.resetDSPState();

    // 1) Poison input block with NaN, +/-Inf, +/-1e12, and subnormals.
    std::vector<float> toxic(kBlock * 2, 0.0f);
    const float qnan = std::numeric_limits<float>::quiet_NaN();
    const float pinf = std::numeric_limits<float>::infinity();
    const float ninf = -std::numeric_limits<float>::infinity();
    for (size_t i = 0; i < kBlock; ++i) {
        float v = 0.0f;
        switch (i % 7) {
            case 0: v = qnan; break;
            case 1: v = pinf; break;
            case 2: v = ninf; break;
            case 3: v = 1e12f; break;
            case 4: v = -1e12f; break;
            case 5: v = 1e-38f; break;
            default: v = -1e-40f; break;
        }
        toxic[i * 2] = v;
        toxic[i * 2 + 1] = -v;
    }

    std::vector<float> out(kBlock * 2, 123.0f);
    double consumed = 0.0;
    pipe.ringBuffer().write(toxic.data(), kBlock);
    const size_t nToxic = pipe.processFull(out.data(), kBlock, consumed);
    assert(nToxic == kBlock);
    assert(allFinite(out));

    // 2) Partial underrun: write only 37 frames, ask for 512.
    std::vector<float> tiny(37 * 2, 0.25f);
    pipe.ringBuffer().write(tiny.data(), 37);
    std::fill(out.begin(), out.end(), 99.0f);
    const size_t nPartial = pipe.processFull(out.data(), kBlock, consumed);
    assert(nPartial == 37);
    assert(allFinite(out));

    // 3) Full underrun must zero-fill output buffer completely.
    std::fill(out.begin(), out.end(), 77.0f);
    const size_t nEmpty = pipe.processFull(out.data(), kBlock, consumed);
    assert(nEmpty == 0);
    for (float v : out) {
        assert(v == 0.0f);
    }

    // 4) Feed clean 1 kHz sine and confirm pipeline recovers cleanly with finite, non-zero RMS.
    std::vector<float> clean(kBlock * 2, 0.0f);
    for (size_t i = 0; i < kBlock; ++i) {
        const float s = static_cast<float>(0.3 * std::sin(2.0 * kPi * 1000.0 * static_cast<double>(i) / kSr));
        clean[i * 2] = s;
        clean[i * 2 + 1] = s;
    }
    double sumSq = 0.0;
    for (int blk = 0; blk < 6; ++blk) {
        pipe.ringBuffer().write(clean.data(), kBlock);
        const size_t n = pipe.processFull(out.data(), kBlock, consumed);
        assert(n == kBlock);
        assert(allFinite(out));
        if (blk == 5) {
            for (size_t i = 0; i < n * 2; ++i) {
                sumSq += static_cast<double>(out[i]) * static_cast<double>(out[i]);
            }
        }
    }
    const double rms = std::sqrt(sumSq / static_cast<double>(kBlock * 2));
    assert(std::isfinite(rms) && rms > 0.05);
}

void testIntegrationStagedRenderAndCAPI() {
    std::printf("[TEST] Integration: staged render parity & C API...\n");
    constexpr double kSr = 48000.0;
    constexpr size_t kBlock = 512;

    auto pFullPtr = std::make_unique<pulsedsp::DSPPipeline>();
    auto pStagedPtr = std::make_unique<pulsedsp::DSPPipeline>();
    auto configure = [](pulsedsp::DSPPipeline& p) {
        p.setSampleRate(kSr);
        p.setSpeed(1.12f);
        p.setReplayGainDb(-1.5f);
        p.setCompressorBypass(false);
        p.setCompressorPreset(pulsedsp::CompressorPreset::WarmGlue);
        p.setCompressorOutputGainDb(1.2f);
        p.setEQBypass(false);
        p.setEQBandGain(1, 3.0f);
        p.setEQBandGain(7, -2.0f);
        p.setStereoWidth(1.25f);
        p.setLimiterEnabled(true);
        p.setBassMonoHz(110.0f);
        p.setCrossfeedLevel(0.35f);
        p.setBalanceDb(0.75f);
        p.setAutoGainMatch(true);
        p.setPeakMeterEnabled(true);
        p.setGlobalBypass(false);
        p.resetDSPState();
    };
    configure(*pFullPtr);
    configure(*pStagedPtr);

    std::vector<float> src(kBlock * 4, 0.0f);
    for (size_t i = 0; i < kBlock * 2; ++i) {
        const float s = static_cast<float>(0.4 * std::sin(2.0 * kPi * 330.0 * static_cast<double>(i) / kSr));
        src[i * 2] = s;
        src[i * 2 + 1] = -s * 0.8f;
    }

    std::vector<float> outFull(kBlock * 2, 0.0f);
    std::vector<float> outStaged(kBlock * 2, 0.0f);
    for (int blk = 0; blk < 12; ++blk) {
        if (blk == 8) {
            pFullPtr->setGlobalBypass(true);
            pStagedPtr->setGlobalBypass(true);
        } else if (blk == 10) {
            pFullPtr->setGlobalBypass(false);
            pStagedPtr->setGlobalBypass(false);
        }
        pFullPtr->ringBuffer().write(src.data(), kBlock * 2);
        pStagedPtr->ringBuffer().write(src.data(), kBlock * 2);

        double cFull = 0.0;
        const size_t nFull = pFullPtr->processFull(outFull.data(), kBlock, cFull);

        double cStaged = 0.0;
        const size_t nStaged = pStagedPtr->renderPreCompressor(outStaged.data(), kBlock, cStaged);
        if (nStaged > 0) {
            float drySumSq = 0.0f;
            if (!pStagedPtr->beginAutoGainMatchBlock(outStaged.data(), kBlock, drySumSq)) {
                pStagedPtr->processBuiltInCompressor(outStaged.data(), kBlock);
                pStagedPtr->processPostCompressor(outStaged.data(), kBlock);
                pStagedPtr->endAutoGainMatchBlock(outStaged.data(), kBlock, drySumSq);
            }
        }

        assert(nFull == nStaged);
        assert(std::fabs(cFull - cStaged) < 1e-6);
        for (size_t i = 0; i < kBlock * 2; ++i) {
            assert(std::fabs(outFull[i] - outStaged[i]) < 1e-5f);
        }
    }

    // C API null-handle safety
    assert(pulse_dsp_ring_available_read(nullptr) == 0);
    assert(pulse_dsp_ring_available_write(nullptr) == 0);
    assert(pulse_dsp_ring_write(nullptr, src.data(), 16) == 0);
    assert(pulse_dsp_process_full(nullptr, outFull.data(), 16, nullptr) == 0);
    assert(pulse_dsp_get_compressor_gr_db(nullptr) == 0.0f);
    assert(pulse_dsp_get_output_peak_db(nullptr) <= -90.0f);
    pulse_dsp_set_speed(nullptr, 1.0f);
    pulse_dsp_set_replay_gain_db(nullptr, 0.0f);
    pulse_dsp_set_compressor_bypass(nullptr, 0);
    pulse_dsp_set_compressor_preset(nullptr, 0);
    pulse_dsp_set_compressor_params(nullptr, -18.0f, 3.0f, 10.0f, 80.0f, 0.5f);
    pulse_dsp_set_compressor_output_db(nullptr, 0.0f);
    pulse_dsp_set_compressor_makeup_db(nullptr, 0.0f);
    pulse_dsp_set_compressor_sidechain_hpf_hz(nullptr, 120.0f);
    pulse_dsp_set_post_eq_output_db(nullptr, 0.0f);
    pulse_dsp_set_eq_bypass(nullptr, 0);
    pulse_dsp_set_eq_band(nullptr, 0, 0.0f);
    pulse_dsp_set_global_bypass(nullptr, 0);
    pulse_dsp_set_limiter_enabled(nullptr, 1);
    pulse_dsp_set_stereo_width(nullptr, 1.0f);
    pulse_dsp_set_bass_mono_hz(nullptr, 0.0f);
    pulse_dsp_set_balance_db(nullptr, 0.0f);
    pulse_dsp_set_crossfeed_level(nullptr, 0.0f);
    pulse_dsp_set_auto_gain_match(nullptr, 0);
    pulse_dsp_set_peak_meter_enabled(nullptr, 0);
    pulse_dsp_ring_clear(nullptr);
    pulse_dsp_reset(nullptr);
    pulse_dsp_set_sample_rate(nullptr, 48000.0);
    pulse_dsp_destroy(nullptr);

    // C API end-to-end DSP pipeline smoke test
    PulseDSPHandle h = pulse_dsp_create(48000.0);
    assert(h != nullptr);
    pulse_dsp_set_speed(h, 1.0f);
    pulse_dsp_set_replay_gain_db(h, -1.0f);
    pulse_dsp_set_compressor_bypass(h, 0);
    pulse_dsp_set_compressor_preset(h, 0);
    pulse_dsp_set_compressor_output_db(h, 0.5f);
    pulse_dsp_set_eq_bypass(h, 0);
    pulse_dsp_set_eq_band(h, 2, 2.0f);
    pulse_dsp_set_limiter_enabled(h, 1);
    pulse_dsp_set_peak_meter_enabled(h, 1);
    assert(pulse_dsp_ring_write(h, src.data(), kBlock) == kBlock);
    double cApiConsumed = 0.0;
    assert(pulse_dsp_process_full(h, outFull.data(), kBlock, &cApiConsumed) == kBlock);
    assert(std::fabs(cApiConsumed - static_cast<double>(kBlock)) < 1e-6);
    assert(allFinite(outFull));
    assert(std::isfinite(pulse_dsp_get_output_peak_db(h)));
    pulse_dsp_destroy(h);

    // C API loudness meter & null safety
    assert(pulse_loudness_get_integrated_lufs(nullptr) <= -99.0f);
    assert(pulse_loudness_get_sample_peak(nullptr) == 0.0f);
    pulse_loudness_reset(nullptr);
    pulse_loudness_process(nullptr, src.data(), kBlock);
    pulse_loudness_destroy(nullptr);
    PulseLoudnessMeterHandle lm = pulse_loudness_create(48000.0);
    assert(lm != nullptr);
    for (int i = 0; i < 60; ++i) {
        pulse_loudness_process(lm, src.data(), kBlock * 2);
    }
    const float lufs = pulse_loudness_get_integrated_lufs(lm);
    const float peak = pulse_loudness_get_sample_peak(lm);
    assert(std::isfinite(lufs) && lufs > -40.0f && lufs < 0.0f);
    assert(peak > 0.3f && peak < 0.5f);
    const float gainDb = pulse_loudness_compute_gain_db(lufs, peak, -14.0f, 0.0f);
    assert(std::isfinite(gainDb));
    pulse_loudness_destroy(lm);

    // C API LRC parser
    PulseLrcDocumentC doc = pulse_lrc_parse("[00:01.50]Hello\n[00:03.00]World\n");
    assert(doc.has_synced_timestamps == 1);
    assert(doc.line_count == 2);
    assert(doc.lines[0].time_ms == 1500);
    pulse_lrc_free(doc);
    PulseLrcDocumentC nullDoc = pulse_lrc_parse(nullptr);
    assert(nullDoc.line_count == 0);
    pulse_lrc_free(nullDoc);
}

void testIntegrationConcurrentSPSCProducerConsumer() {
    std::printf("[TEST] Integration: concurrent SPSC producer/consumer...\n");
    constexpr double kSr = 48000.0;
    constexpr size_t kTotalFrames = 120000;
    constexpr size_t kConsumeBlock = 256;

    std::vector<float> source(kTotalFrames * 2, 0.0f);
    for (size_t i = 0; i < kTotalFrames; ++i) {
        const float s = static_cast<float>(0.35 * std::sin(2.0 * kPi * 523.25 * static_cast<double>(i) / kSr));
        source[i * 2] = s;
        source[i * 2 + 1] = s;
    }
    std::vector<float> out(kConsumeBlock * 2, 0.0f);

    auto pipePtr = std::make_unique<pulsedsp::DSPPipeline>();
    auto& pipe = *pipePtr;
    pipe.setSampleRate(kSr);
    pipe.setSpeed(1.0f);
    pipe.setCompressorBypass(false);
    pipe.setEQBypass(false);
    pipe.setEQBandGain(3, 2.0f);
    pipe.setLimiterEnabled(true);
    pipe.resetDSPState();

    // Warm up dirty flags before starting concurrent zero-alloc run.
    double warmConsumed = 0.0;
    pipe.ringBuffer().write(source.data(), kConsumeBlock);
    pipe.processFull(out.data(), kConsumeBlock, warmConsumed);
    pipe.ringBuffer().clear();
    pipe.resetDSPState();

    std::atomic<bool> startFlag{false};
    std::atomic<bool> producerDone{false};
    std::atomic<size_t> totalWritten{0};
    std::atomic<size_t> totalProduced{0};
    std::atomic<bool> foundNonFinite{false};

    std::thread producer([&]() {
        while (!startFlag.load(std::memory_order_acquire)) {
            std::this_thread::yield();
        }
        const size_t chunkSizes[] = {17, 113, 512, 1024};
        size_t written = 0;
        size_t idx = 0;
        while (written < kTotalFrames) {
            const size_t want = std::min(chunkSizes[idx & 3], kTotalFrames - written);
            const size_t w = pipe.ringBuffer().write(source.data() + written * 2, want);
            if (w == 0) {
                std::this_thread::yield();
                continue;
            }
            written += w;
            ++idx;
        }
        totalWritten.store(written, std::memory_order_release);
        producerDone.store(true, std::memory_order_release);
    });

    std::thread consumer([&]() {
        while (!startFlag.load(std::memory_order_acquire)) {
            std::this_thread::yield();
        }
        size_t producedSum = 0;
        double consumed = 0.0;
        while (!producerDone.load(std::memory_order_acquire) ||
               pipe.ringBuffer().availableRead() > 0) {
            const size_t n = pipe.processFull(out.data(), kConsumeBlock, consumed);
            if (n == 0) {
                std::this_thread::yield();
                continue;
            }
            for (size_t i = 0; i < n * 2; ++i) {
                if (!std::isfinite(out[i])) {
                    foundNonFinite.store(true, std::memory_order_relaxed);
                }
            }
            producedSum += n;
        }
        totalProduced.store(producedSum, std::memory_order_release);
    });

    // Both threads are created and using pre-allocated buffers: check zero heap allocations across the run.
    gAllocCount.store(0, std::memory_order_relaxed);
    gCountAllocs.store(true, std::memory_order_seq_cst);
    startFlag.store(true, std::memory_order_release);

    producer.join();
    consumer.join();
    gCountAllocs.store(false, std::memory_order_seq_cst);

    assert(gAllocCount.load(std::memory_order_relaxed) == 0);
    assert(!foundNonFinite.load(std::memory_order_relaxed));
    assert(totalWritten.load(std::memory_order_relaxed) == kTotalFrames);
    assert(totalProduced.load(std::memory_order_relaxed) == kTotalFrames);
}

void testLoudnessMeterEdgeCases() {
    std::printf("[TEST] Integration: LoudnessMeter edge cases...\n");
    constexpr double kSr = 48000.0;

    // 1) Pure digital silence
    {
        pulsedsp::LoudnessMeter m(kSr);
        std::vector<float> silence(static_cast<size_t>(kSr) * 2, 0.0f);
        m.process(silence.data(), static_cast<size_t>(kSr));
        assert(m.integratedLufs() <= pulsedsp::LoudnessMeter::kMinValidLufs + 0.1f);
        assert(m.samplePeak() == 0.0f);
    }

    // 2) Short audio (< 400 ms gating block)
    {
        pulsedsp::LoudnessMeter m(kSr);
        constexpr size_t kShort = 12000; // 250 ms @ 48 kHz
        std::vector<float> shortTone(kShort * 2, 0.2f);
        m.process(shortTone.data(), kShort);
        assert(m.integratedLufs() <= pulsedsp::LoudnessMeter::kMinValidLufs + 0.1f);
    }

    // 3) Chunk-size invariance across prime chunk sizes
    {
        constexpr size_t kLen = 96000; // 2.0 s @ 48 kHz
        std::vector<float> tone(kLen * 2, 0.0f);
        for (size_t i = 0; i < kLen; ++i) {
            const float s = static_cast<float>(0.25 * std::sin(2.0 * kPi * 997.0 * static_cast<double>(i) / kSr));
            tone[i * 2] = s;
            tone[i * 2 + 1] = s * 0.8f;
        }
        pulsedsp::LoudnessMeter ref(kSr);
        ref.process(tone.data(), kLen);

        pulsedsp::LoudnessMeter chunked(kSr);
        const size_t primes[] = {1, 7, 13, 257, 1009, 4800};
        size_t off = 0;
        size_t idx = 0;
        while (off < kLen) {
            const size_t n = std::min(primes[idx % 6], kLen - off);
            chunked.process(tone.data() + off * 2, n);
            off += n;
            ++idx;
        }
        assert(std::fabs(ref.integratedLufs() - chunked.integratedLufs()) < 1e-4f);
        assert(std::fabs(ref.samplePeak() - chunked.samplePeak()) < 1e-6f);
    }

    // 4) NaN / Inf resilience
    {
        pulsedsp::LoudnessMeter m(kSr);
        std::vector<float> buf(48000 * 2, 0.2f);
        buf[100] = std::numeric_limits<float>::quiet_NaN();
        buf[101] = std::numeric_limits<float>::infinity();
        buf[200] = -std::numeric_limits<float>::infinity();
        m.process(buf.data(), 48000);
        assert(std::isfinite(m.integratedLufs()));
        assert(std::isfinite(m.samplePeak()));
    }

    // 5) Mid-stream sample rate changes
    {
        pulsedsp::LoudnessMeter m(44100.0);
        const double rates[] = {44100.0, 48000.0, 96000.0};
        for (double r : rates) {
            m.setSampleRate(r);
            m.reset();
            const size_t frames = static_cast<size_t>(r);
            std::vector<float> tone(frames * 2, 0.0f);
            for (size_t i = 0; i < frames; ++i) {
                const float s = static_cast<float>(0.2 * std::sin(2.0 * kPi * 1000.0 * static_cast<double>(i) / r));
                tone[i * 2] = s;
                tone[i * 2 + 1] = s;
            }
            m.process(tone.data(), frames);
            const float lufs = m.integratedLufs();
            assert(std::isfinite(lufs) && std::fabs(lufs - (-14.0f)) < 0.25f);
        }
    }
}

} // namespace

int main() {
    testRingBuffer();
    testVarispeedResampler();
    testBiquadEQ();
    testPeakLimiterAndCompressor();
    testLrcParser();
    testDSPPipelineControls();
    testStereoWidth();
    testLoudnessMeter();
    testBassMonoBalanceCrossfeedAndGainMatch();
    testDenormalProtectionAndZeroAllocation();
    testClickFreeBypassAndRateSmoothing();
    testIntegrationSampleRateAndOddBlockSizes();
    testIntegrationNaNInfAndUnderrunRecovery();
    testIntegrationStagedRenderAndCAPI();
    testIntegrationConcurrentSPSCProducerConsumer();
    testLoudnessMeterEdgeCases();
    benchmarkPipeline10Min48kHz();
    std::printf("All CoreDSP unit tests passed.\n");
    return 0;
}
