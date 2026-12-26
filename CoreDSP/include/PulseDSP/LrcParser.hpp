#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace pulsedsp {

struct LrcWord {
    int64_t timeMs{0};
    std::string text;
};

struct LrcLine {
    int64_t timeMs{-1}; // -1 indicates unsynced/plain line
    std::string text;   // Raw trimmed text (preserves <mm:ss.xx> for C API/legacy callers)
    std::string plainText; // Text with <mm:ss.xx> stripped (equals text for standard LRC)
    std::vector<LrcWord> words; // Populated for Enhanced LRC (<mm:ss.xx> word sync)
};

struct LrcDocument {
    int64_t offsetMs{0};
    bool hasSyncedTimestamps{false};
    std::vector<LrcLine> lines;
};

/// Pure C++17 LRC parser & serializer.
/// Supports [mm:ss.xx], [mm:ss.xxx], [mm:ss], multiple timestamps per line,
/// [offset:ms], metadata tags ([ar:], [ti:], etc.), and chronological sorting.
class LrcParser {
public:
    static LrcDocument parse(const std::string& content);
    static std::string serialize(const std::vector<LrcLine>& lines);
    static std::string formatTimestampMs(int64_t timeMs);
};

} // namespace pulsedsp
