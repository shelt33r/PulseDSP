<p align="center">
  <a href="README.md">Русский</a> | <b>English</b>
</p>

# PulseDSP
![PulseDSP](assets/header.png)

A cross-platform, power-efficient native local audio player for **iOS 16.0+** (`dev.shelt33r.PulseDSP`, SwiftUI + Core Audio) and **Android 9.0+ / API 28+** (`dev.shelt33r.pulsedsp`, Jetpack Compose + Oboe), powered by a shared pure **C++17 DSP core (`CoreDSP`)**.

Strictly offline-first by default (no cloud dependencies, analytics, or third-party SDKs; optional online lyrics lookup is disabled by default in Settings) — fully compatible with iOS sideloading (AltStore / SideStore / GBox) and direct Android APK installation (`arm64-v8a` + `armeabi-v7a`).

---
## Screenshots

<p align="center">
  <img src="assets/1.jpg" width="31%" alt="PulseDSP — screen 1" />
  <img src="assets/2.jpg" width="31%" alt="PulseDSP — screen 2" />
  <img src="assets/3.jpg" width="31%" alt="PulseDSP — screen 3" />
</p>
<p align="center">
  <img src="assets/4.jpg" width="31%" alt="PulseDSP — screen 4" />
  <img src="assets/5.jpg" width="31%" alt="PulseDSP — screen 5" />
</p>


## Key Features

### Audio Pipeline & DSP (`CoreDSP`, `Float32` PCM)
```text
RingBuffer -> Varispeed Resampler -> Compressor -> 10-Band Biquad EQ -> Peak Limiter (-0.5 dB) -> Output
```

- **Varispeed (speed + pitch):** Hermite cubic interpolation in the `0.50x – 2.00x` range (`0.01x` step) with **Zero-CPU Bypass** at `1.00x`.
- **Compressor:** Built-in C++17 compressor (RoughRider3-style punch, `~110 Hz` sidechain HPF, presets, manual `Threshold`, `Ratio`, `Attack`, `Release`, `Mix` controls, **Bypass**, and **Output Level** `-18.0 dB` .. `+12.0 dB`).
  - **iOS:** Uses **Audio Damage RoughRider3 (AUv3)** by default (`LoadOutOfProcess` with a landscape plugin window); the built-in C++ compressor is available as a **Fallback** mode.
  - **Android:** `AudioSessionId` binding + `ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION` and an `AAudio` / `OpenSL ES` backend switch for compatibility with root DSP modules (JamesDSP, ViPER4Android, Dolby Atmos).
- **10-Band Biquad EQ (`32 Hz – 16 kHz`):** Includes **Bypass** and **Zero-CPU Bypass** when flat.
- **Peak Limiter (`-0.5 dB`):** Toggleable anti-clipping limiter.
- **Power Efficiency:** Adaptive audio buffer (`~23 ms` with screen active / `~150 ms` `PowerSaving` in background), UI timers stopped in background, and static blurred artwork generated once per track change.

### Library & Sorting
- Local folder scanning (`Documents` + `securityScopedBookmark` recursive folders on iOS; SAF folders and `Music/PulseDSP` on Android) with incremental metadata caching and cover art up to `600x600 px`.
- Built-in search across track title, artist, and album.
- Sorting **by track number** (`discNumber -> trackNumber -> natural filename sort`), as well as by date added, title, artist, and file size.

### 120 FPS Synced Lyrics & `.lrc` Editor
- Source priority: local `[TrackName].lrc` / `.txt` and embedded tags -> optional online search (disabled by default in **Settings**): **LRCLIB** (`lrclib.net`) -> **NetEase** (`music.163.com`).
- 120 FPS synced lyrics: `O(log N)` binary search for the active line, spring animation, tap-to-seek on any line, and swipe-down dismiss without conflicting with scrolling.
- Built-in `.lrc` editor with file import and one-tap timecode insertion (`[mm:ss.xx]`).

### Unified Native UI
- Bottom capsule tab bar with 3 tabs: **Home**, **Library**, **Settings**.
- Home screen with **Start Listening**, **For You**, and **Recently Added** sections plus a floating mini-player capsule.
- Full-screen player with quick access to **Lyrics / Editor**, **Audio Output**, **DSP**, and **Queue** sheets.
- Automatic persistence of the playback queue, active track, playback position, Shuffle, and Repeat modes across full app restarts.

---

## Monorepo Architecture

```text
PulseDSP/
├── CoreDSP/                                      # Pure C++17 (no Apple or Android platform headers)
│   ├── include/PulseDSP/                         # RingBuffer, VarispeedResampler, Compressor, BiquadEQ, PeakLimiter, LrcParser, DSPPipeline, C API
│   ├── src/                                      # DSP pipeline and LRC parser implementation
│   └── tests/                                    # Standalone C++17 unit tests
├── ios/
│   ├── PlatformAudio/                            # ExtAudioFile, AudioUnit RemoteIO, AUv3HostViewController (RoughRider3)
│   ├── App/                                      # SwiftUI interface, media library, lyrics (local + opt-in LRCLIB/NetEase) + .lrc editor
│   └── project.yml                               # XcodeGen configuration
├── android/
│   ├── app/src/main/cpp/                         # OboeAudioEngine (AAudio/OpenSL ES), MediaCodecDecoder (NDK), JNI bridge, CMakeLists.txt
│   ├── app/src/main/java/dev/shelt33r/pulsedsp/  # Jetpack Compose UI, Media3, Room, SAF library, lyrics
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

For the full product and technical specification (written in Russian), see [SPEC.md](SPEC.md).
