<p align="center">
  <b>English</b> | <a href="README.ru.md">Русский</a>
</p>

# PulseDSP
![PulseDSP](assets/header.png)

A cross-platform, power-efficient native local audio player for **iOS 15.0+** (`dev.shelt33r.PulseDSP`, SwiftUI + Core Audio) and **Android 9.0+ / API 28+** (`dev.shelt33r.pulsedsp`, Jetpack Compose + Oboe), powered by a shared pure **C++17 DSP core (`CoreDSP`)**.

Strictly offline-first by default (no cloud dependencies, analytics, or third-party SDKs; optional online lyrics lookup is disabled by default in Settings) — fully compatible with iOS sideloading (AltStore / SideStore / GBox) and direct Android APK installation (`arm64-v8a` + `armeabi-v7a`).

---
## Screenshots

<p align="center">
  <img src="assets/1.jpg" width="23%" alt="PulseDSP — screen 1" />
  <img src="assets/2.jpg" width="23%" alt="PulseDSP — screen 2" />
  <img src="assets/3.jpg" width="23%" alt="PulseDSP — screen 3" />
  <img src="assets/4.jpg" width="23%" alt="PulseDSP — screen 4" />
</p>
<p align="center">
  <img src="assets/5.jpg" width="23%" alt="PulseDSP — screen 5" />
  <img src="assets/6.jpg" width="23%" alt="PulseDSP — screen 6" />
  <img src="assets/7.jpg" width="23%" alt="PulseDSP — screen 7" />
</p>


## Key Features

### Audio Pipeline & DSP (`CoreDSP`, `Float32` PCM)
```text
RingBuffer -> Varispeed Resampler -> ReplayGain (pre-compressor) -> Bass Mono -> Crossfeed -> Compressor -> 10-Band Biquad EQ -> Stereo Width (Mid/Side) -> Balance -> Auto Gain Match -> Peak Limiter (-0.5 dB) -> Output
```

- **Varispeed (speed + pitch):** Hermite cubic interpolation in the `0.50x – 2.00x` range (`0.01x` step) with **Zero-CPU Bypass** at `1.00x`.
- **ReplayGain 2.0 (Settings-only):** built-in pure C++17 `LoudnessMeter` (ITU-R BS.1770-4 / EBU R128), reads existing `REPLAYGAIN_*` / `R128_*` tags without decoding, fast parallel Android scanning via `dr_mp3` / `dr_flac` / `dr_wav` (no Binder IPC) and `AVAssetReader` on iOS, **Off / Track / Album** modes, `-12..+12 dB` preamp, normalized **before the compressor** for consistent threshold drive. Never modifies audio files.
- **Compressor:** Built-in C++17 compressor (RoughRider3-style punch, sidechain HPF, presets, manual `Threshold`, `Ratio`, `Attack`, `Release`, `Mix`, zero-idle-cost **GR Meter**, **Bypass**, global **A/B Bypass**, and **Output Level** `-18.0 dB` .. `+12.0 dB`).
  - **iOS:** Uses **Audio Damage RoughRider3 (AUv3)** by default (`LoadOutOfProcess`, full state persistence, landscape plugin window); the built-in C++ compressor is available as a **Fallback** mode.
  - **Android:** `AudioSessionId` binding + `ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION`, `AAudio` / `OpenSL ES` backend switch, default `INDEPENDENT` PulseFX compatibility mode with auto-bypass for root DSP modules (JamesDSP, ViPER4Android, Dolby Atmos), and transient notification ducking (`0.30` instead of pausing).
- **10-Band Biquad EQ (`32 Hz – 16 kHz`):** Includes **Bypass** and **Zero-CPU Bypass** when flat.
- **Bass Mono, Crossfeed & Balance:** Optional low-end mono summing, headphone crossfeed, and stereo balance with zero-cost bypass when neutral.
- **Stereo Width (Mid/Side):** `0.00x – 2.00x` width factor (mono → Zero-CPU Bypass at `1.00x` → wider soundstage) placed before the limiter.
- **Auto Gain Match:** Automatic loudness matching across the DSP chain when enabled (skipped cleanly on global bypass when disabled).
- **Peak Limiter (`-0.5 dB`):** Toggleable anti-clipping limiter.
- **Power Efficiency:** Adaptive audio buffer (`~23 ms` with screen active / `~150 ms` `PowerSaving` in background), UI timers stopped in background, `CoreDSP` fast paths & denormal flushing, Android `RGB_565` thumbnails & Baseline Profile (`profileinstaller`), and static blurred artwork generated once per track change.

### Library, Albums & Playlists
- Local folder scanning (`Documents` + direct UIKit folder picker / `securityScopedBookmark` on iOS; SAF folders and `Music/PulseDSP` on Android) with incremental metadata caching and cover art up to `800×800 px` (`256 px` thumbnails, `48 MB` LRU caches).
- **Albums:** automatic grouping of tagged albums with 2+ tracks (excludes singles and Android `MediaStore` folder fallbacks like `Telegram`/`Download`), 1–2 primary artists, virtualized list with fixed top bar.
- **Persistent Playlists & M3U / M3U8:** dedicated *Playlists* section (Room `MIGRATION_4_5` on Android / JSON on iOS), create/rename/delete, add tracks from Full Player, track row menu, or searchable multi-select, edit order/remove mode (`↑ / ↓ / ×`), `.m3u/.m3u8` import/export (UTF-8 / BOM, `#EXTM3U`, `#EXTINF`).
- **Full-Player Navigation:** tap the track title to open its album (if 2+ tracks), tap the artist to view all tracks by that artist.
- Built-in search across title, artist, and album; sorting **by track number** (`discNumber -> trackNumber -> natural filename sort`), date added, title, artist, and file size.

### 120 FPS Synced Lyrics & `.lrc` Editor
- Source priority: local `[TrackName].lrc` / `.txt` and streaming embedded tag readers (FLAC `VORBIS_COMMENT`, MP3 ID3v2 `USLT`/`TXXX` — unaffected by large cover art) -> optional online search (disabled by default in **Settings**): **LRCLIB** (`lrclib.net`) -> **NetEase** (`music.163.com`).
- **Enhanced LRC** word-by-word sync (`<mm:ss.xx>word`): preserved and shifted together with the line when baking timing offset into `.lrc` or stamping timecodes (cleared on manual line text edits so edited text saves properly).
- Exact `.lrc` saving via Android SAF (`application/octet-stream`, preventing `.lrc.txt` and `(1)/(2)` duplicates) and atomic/serialized `lyrics_offsets.json` persistence on both platforms.
- 120 FPS synced lyrics: `O(log N)` binary search, **audio output latency compensation**, spring animation, tap-to-seek, *Jump to current line* button, *Save to `.lrc`*, and live active-line preview (with aligned latency compensation) in the `.lrc` editor.

### Unified Native UI
- Bottom capsule tab bar with 3 tabs: **Home**, **Library**, **Settings** (automatic system language detection RU/EN on first launch, configurable backdrop blur intensity, and JSON settings backup/restore).
- **Adaptive Landscape / Tablet Layout:** two-pane full player on iOS and Android (adaptive `compactVertical` controls for short screens, tuned title/artist/progress-bar spacing, title-centered heart alignment, swipe-down dismiss on both panes) and `NavigationRail` on Android.
- **Smooth Navigation & Gestures:** iOS `NavigationStack`-style push/pop transitions on Android (`AnimatedContent`, single alpha layer, zero black flashes), smooth `FullPlayer` open/dismiss animations on both platforms, and rapid non-blocking artwork swipes on iOS.
- **Sleep Timer:** `5–60 min`, *End of track*, *Custom*, smooth `6 s` fade-out (`fadeMultiplier` outside `CoreDSP/`), auto-cancel on manual pause/queue change, and minimalist `🌙 Nm` header badge.
- Reliable persistence of playback queue, active track, playback position (plus per-track positions for long tracks `> 10 min`), Shuffle, and Repeat across full app restarts.

---

## Monorepo Architecture

```text
PulseDSP/
├── CoreDSP/                                      # Pure C++17 (no Apple or Android platform headers)
│   ├── include/PulseDSP/                         # RingBuffer, VarispeedResampler, Compressor, BiquadEQ, PeakLimiter, LoudnessMeter, LrcParser, DSPPipeline, C API
│   ├── src/                                      # DSP pipeline, EBU R128 / BS.1770-4 meter, and LRC parser implementation
│   └── tests/                                    # Standalone C++17 unit tests
├── ios/
│   ├── PlatformAudio/                            # ExtAudioFile, AudioUnit RemoteIO, AUv3HostViewController (RoughRider3)
│   ├── App/                                      # SwiftUI UI, library, albums, playlists, ReplayGain, M3uCodec, lyrics & .lrc editor
│   └── project.yml                               # XcodeGen configuration
├── android/
│   ├── app/src/main/cpp/                         # OboeAudioEngine, FastLoudnessScanner (dr_libs), MediaCodecDecoder, JNI, CMakeLists.txt
│   ├── app/src/main/java/dev/shelt33r/pulsedsp/  # Jetpack Compose UI, Media3, Room (v5), SAF, ReplayGain, playlists, M3uCodec, lyrics
│   ├── build.gradle.kts / app/build.gradle.kts   # Gradle configuration (API 35, minSdk 28)
├── .github/workflows/
│   ├── build-ios.yml                             # macOS cloud build for PulseDSP.ipa (manual trigger)
│   └── build-android.yml                         # Ubuntu cloud build for PulseDSP.apk
└── SPEC.md                                       # Single-source-of-truth specification (in Russian)
```

---

## Cloud Builds (GitHub Actions)

### iOS (`.ipa`, without a Mac)
1. Open the **Actions** tab -> select **Build iOS IPA** and click **Run workflow** (manual trigger).
2. The workflow runs `CoreDSP` C++17 unit tests, generates `.xcodeproj` via `xcodegen`, and packages `PulseDSP.ipa` (artifact **`PulseDSP-ipa`**).
3. Sign and install `.ipa` via **AltStore** / **SideStore** / **GBox**.

### Android (`.apk`)
1. Trigger manually on GitHub: **Actions -> Build Android APK -> Run workflow**.
2. The workflow runs `CoreDSP` C++17 unit tests and builds a release APK for `arm64-v8a` and `armeabi-v7a` (artifact **`PulseDSP-apk`**, file `PulseDSP.apk`).
3. Install `PulseDSP.apk` directly on any Android 9.0+ device.

---

## Local Development & Testing

### `CoreDSP` C++17 Unit Tests (macOS / Linux)
```bash
clang++ -std=c++17 -Wall -Wextra -Werror -ICoreDSP/include CoreDSP/src/*.cpp CoreDSP/tests/test_coredsp.cpp -o test_coredsp
./test_coredsp
```

### Local Android Release Build
Requires JDK 17, Android SDK (API 35), NDK `27.1.12297006`, and CMake `3.22.1`:
```bash
gradle -p android assembleRelease
```

### Generate iOS Xcode Project (macOS)
Requires [XcodeGen](https://github.com/yonaskolb/XcodeGen):
```bash
cd ios && xcodegen generate
```

---

## Credits, Third-Party Licenses & Trademarks

- **[Cosmos Music Player](https://github.com/clquwu/Cosmos-Music-Player)** — special thanks for the inspiration behind a clean, minimal, and thoughtfully crafted local music player UX.
- **[Lune Music Player](https://github.com/MrDemonc/Lune)** — special thanks for inspiration in typography, visual design, and player UI polish.
- **[`dr_libs`](https://github.com/mackron/dr_libs) (`dr_mp3.h`, `dr_flac.h`, `dr_wav.h`)** — single-header audio decoders by David Reid (`mackron`), used for fast in-process ReplayGain scanning on Android. License: **Public Domain / MIT-0**.
- **[Google Oboe](https://github.com/google/oboe)** — low-latency native audio output for Android (`AAudio` / `OpenSL ES`). License: **Apache License 2.0**.
- **Audio Damage RoughRider3** — optional external AUv3 plug-in installed separately by the user on iOS (not bundled in this repository or app). Name and trademark belong to **Audio Damage, Inc.**
- **LRCLIB (`lrclib.net`)** and **NetEase (`music.163.com`)** — optional third-party lyrics sources, **disabled by default**; all lyrics rights belong to their respective copyright holders.
- **Disclaimer:** PulseDSP is an independent local audio player and does not include or distribute copyrighted audio content. All mentioned trademarks are the property of their respective owners.

---

For the full product and technical specification (written in Russian), see [SPEC.md](SPEC.md).
