#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace pulsedsp {

struct LrcLine {
    int64_t timeMs{-1}; // -1 indicates unsynced/plain line
    std::string text;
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
