#include "PulseDSP/LrcParser.hpp"
#include <algorithm>
#include <cctype>
#include <cstdio>
#include <sstream>

namespace pulsedsp {

namespace {

std::string trim(const std::string& s) {
    size_t start = 0;
    while (start < s.size() && (s[start] == ' ' || s[start] == '\t' || s[start] == '\r')) {
        ++start;
    }
    size_t end = s.size();
    while (end > start && (s[end - 1] == ' ' || s[end - 1] == '\t' || s[end - 1] == '\r')) {
        --end;
    }
    return s.substr(start, end - start);
}

bool parseTimestampTag(const std::string& tag, int64_t& outMs) {
    // Expected: mm:ss or mm:ss.xx or mm:ss.xxx or mm:ss:xx
    const size_t colonPos = tag.find(':');
    if (colonPos == std::string::npos || colonPos == 0) {
        return false;
    }
    for (size_t i = 0; i < colonPos; ++i) {
        if (!std::isdigit(static_cast<unsigned char>(tag[i]))) {
            return false;
        }
    }

    int64_t minutes = 0;
    try {
        minutes = std::stoll(tag.substr(0, colonPos));
    } catch (...) {
        return false;
    }

    if (minutes < 0 || minutes > 1000000) {
        return false;
    }

    const std::string rest = tag.substr(colonPos + 1);
    if (rest.empty()) {
        return false;
    }

    size_t sepPos = rest.find('.');
    if (sepPos == std::string::npos) {
        sepPos = rest.find(':');
    }

    const std::string secStr = (sepPos == std::string::npos) ? rest : rest.substr(0, sepPos);
    if (secStr.empty()) {
        return false;
    }
    for (char c : secStr) {
        if (!std::isdigit(static_cast<unsigned char>(c))) {
            return false;
        }
    }

    int64_t seconds = 0;
    try {
        seconds = std::stoll(secStr);
    } catch (...) {
        return false;
    }
    if (seconds < 0 || seconds > 1000000) {
        return false;
    }

    int64_t millis = 0;
    if (sepPos != std::string::npos) {
        const std::string fracStr = rest.substr(sepPos + 1);
        if (fracStr.empty()) {
            return false;
        }
        for (char c : fracStr) {
            if (!std::isdigit(static_cast<unsigned char>(c))) {
                return false;
            }
        }
        if (fracStr.size() == 1) {
            millis = std::stoll(fracStr) * 100;
        } else if (fracStr.size() == 2) {
            millis = std::stoll(fracStr) * 10;
        } else if (fracStr.size() >= 3) {
            millis = std::stoll(fracStr.substr(0, 3));
        }
    }

    outMs = minutes * 60000 + seconds * 1000 + millis;
    return true;
}

bool parseOffsetTag(const std::string& tag, int64_t& outOffsetMs) {
    if (tag.size() > 7 && tag.compare(0, 7, "offset:") == 0) {
        try {
            const int64_t parsed = std::stoll(trim(tag.substr(7)));
            outOffsetMs = std::clamp<int64_t>(parsed, -3600000, 3600000);
            return true;
        } catch (...) {
            return false;
        }
    }
    return false;
}

void parseEnhancedWords(const std::string& rawText,
                        int64_t offsetMs,
                        std::string& outPlainText,
                        std::vector<LrcWord>& outWords) {
    outPlainText.clear();
    outWords.clear();

    if (rawText.find('<') == std::string::npos) {
        outPlainText = rawText;
        return;
    }

    size_t pos = 0;
    bool foundAnyWordTag = false;
    int64_t currentWordTime = 0;
    std::string pendingSegment;

    auto flushPending = [&]() {
        if (foundAnyWordTag && !pendingSegment.empty()) {
            outWords.push_back(LrcWord{currentWordTime, pendingSegment});
            outPlainText += pendingSegment;
        } else if (!foundAnyWordTag && !pendingSegment.empty()) {
            outPlainText += pendingSegment;
        }
        pendingSegment.clear();
    };

    while (pos < rawText.size()) {
        const size_t openPos = rawText.find('<', pos);
        if (openPos == std::string::npos) {
            pendingSegment.append(rawText, pos, rawText.size() - pos);
            break;
        }
        pendingSegment.append(rawText, pos, openPos - pos);
        const size_t closePos = rawText.find('>', openPos + 1);
        if (closePos == std::string::npos) {
            pendingSegment.append(rawText, openPos, rawText.size() - openPos);
            break;
        }
        const std::string tag = rawText.substr(openPos + 1, closePos - openPos - 1);
        int64_t wordTs = 0;
        if (parseTimestampTag(tag, wordTs)) {
            flushPending();
            foundAnyWordTag = true;
            currentWordTime = std::max<int64_t>(0, wordTs - offsetMs);
        } else {
            pendingSegment.append(rawText, openPos, closePos - openPos + 1);
        }
        pos = closePos + 1;
    }
    flushPending();

    if (!foundAnyWordTag || outWords.empty()) {
        outPlainText = rawText;
        outWords.clear();
    } else {
        outPlainText = trim(outPlainText);
    }
}

bool isMetadataTag(const std::string& tag) {
    const size_t colon = tag.find(':');
    if (colon == std::string::npos || colon == 0) {
        return false;
    }
    for (size_t i = 0; i < colon; ++i) {
        if (!std::isalpha(static_cast<unsigned char>(tag[i]))) {
            return false;
        }
    }
    return true;
}

} // namespace

LrcDocument LrcParser::parse(const std::string& content) {
    LrcDocument doc;
    std::istringstream stream(content);
    std::string rawLine;

    while (std::getline(stream, rawLine)) {
        if (!rawLine.empty() && rawLine.back() == '\r') {
            rawLine.pop_back();
        }
        if (!rawLine.empty() && static_cast<unsigned char>(rawLine[0]) == 0xEF &&
            rawLine.size() >= 3 &&
            static_cast<unsigned char>(rawLine[1]) == 0xBB &&
            static_cast<unsigned char>(rawLine[2]) == 0xBF) {
            rawLine.erase(0, 3);
        }

        std::vector<int64_t> lineTimestamps;
        size_t pos = 0;
        while (pos < rawLine.size() && (rawLine[pos] == ' ' || rawLine[pos] == '\t')) {
            ++pos;
        }
        bool hadMetadataTagOnly = false;

        while (pos < rawLine.size() && rawLine[pos] == '[') {
            const size_t closePos = rawLine.find(']', pos + 1);
            if (closePos == std::string::npos) {
                break;
            }
            const std::string tag = rawLine.substr(pos + 1, closePos - pos - 1);
            int64_t tsMs = 0;
            int64_t offMs = 0;
            if (parseTimestampTag(tag, tsMs)) {
                lineTimestamps.push_back(tsMs);
            } else if (parseOffsetTag(tag, offMs)) {
                doc.offsetMs = offMs;
                hadMetadataTagOnly = true;
            } else if (isMetadataTag(tag)) {
                hadMetadataTagOnly = true;
            } else {
                break;
            }
            pos = closePos + 1;
        }

        const std::string text = trim(rawLine.substr(pos));

        if (!lineTimestamps.empty()) {
            doc.hasSyncedTimestamps = true;
            std::string plainText;
            std::vector<LrcWord> words;
            parseEnhancedWords(text, doc.offsetMs, plainText, words);
            for (int64_t ts : lineTimestamps) {
                const int64_t adjusted = std::max<int64_t>(0, ts - doc.offsetMs);
                doc.lines.push_back(LrcLine{adjusted, text, plainText, words});
            }
        } else if (!hadMetadataTagOnly && !text.empty()) {
            doc.lines.push_back(LrcLine{-1, text, text, {}});
        }
    }

    if (doc.hasSyncedTimestamps) {
        std::stable_sort(doc.lines.begin(), doc.lines.end(), [](const LrcLine& a, const LrcLine& b) {
            if (a.timeMs < 0 && b.timeMs >= 0) return false;
            if (a.timeMs >= 0 && b.timeMs < 0) return true;
            return a.timeMs < b.timeMs;
        });
    }

    return doc;
}

std::string LrcParser::formatTimestampMs(int64_t timeMs) {
    const int64_t clamped = std::max<int64_t>(0, timeMs);
    const int64_t totalSeconds = clamped / 1000;
    const int64_t minutes = totalSeconds / 60;
    const int64_t seconds = totalSeconds % 60;
    const int64_t centis = (clamped % 1000) / 10;

    char buf[32];
    std::snprintf(buf, sizeof(buf), "[%02lld:%02lld.%02lld]",
                  static_cast<long long>(minutes),
                  static_cast<long long>(seconds),
                  static_cast<long long>(centis));
    return std::string(buf);
}

std::string LrcParser::serialize(const std::vector<LrcLine>& lines) {
    std::ostringstream out;
    for (size_t i = 0; i < lines.size(); ++i) {
        if (lines[i].timeMs >= 0) {
            out << formatTimestampMs(lines[i].timeMs);
        }
        if (!lines[i].text.empty()) {
            out << lines[i].text;
        } else if (!lines[i].words.empty()) {
            for (const auto& w : lines[i].words) {
                const int64_t clamped = std::max<int64_t>(0, w.timeMs);
                const int64_t totalSeconds = clamped / 1000;
                const int64_t minutes = totalSeconds / 60;
                const int64_t seconds = totalSeconds % 60;
                const int64_t centis = (clamped % 1000) / 10;
                char buf[32];
                std::snprintf(buf, sizeof(buf), "<%02lld:%02lld.%02lld>",
                              static_cast<long long>(minutes),
                              static_cast<long long>(seconds),
                              static_cast<long long>(centis));
                out << buf << w.text;
            }
        }
        if (i + 1 < lines.size()) {
            out << '\n';
        }
    }
    return out.str();
}

} // namespace pulsedsp
