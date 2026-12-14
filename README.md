# PulseDSP

![PulseDSP](assets/header.png)

Нативный энергоэффективный iOS-аудиоплеер (iOS 16.0+, Bundle ID: `dev.shelt33r.PulseDSP`) на базе **C++17 Core Audio** + **SwiftUI**, без сторонних зависимостей и с полной совместимостью со sideloading (GBox / AltStore / SideStore).

## Архитектура монорепозитория

```text
PulseDSP/
├── CoreDSP/                  # Кроссплатформенное C++17 ядро (без заголовков Apple)
│   ├── include/PulseDSP/     # RingBuffer, VarispeedResampler, Compressor, BiquadEQ, PeakLimiter, LrcParser, C API
│   ├── src/                  # Реализация DSP и LRC-парсера
│   └── tests/                # Standalone C++17 unit-тесты
├── ios/
│   ├── PlatformAudio/        # ExtAudioFile, AudioUnit RemoteIO, AUv3 RoughRider3 (LoadInProcess)
│   ├── App/                  # SwiftUI интерфейс, медиатека, LRCLIB/Genius + редактор .lrc
│   └── project.yml           # Конфигурация XcodeGen
└── .github/workflows/
    └── build-ios.yml         # Облачная сборка PulseDSP.ipa на macOS
```

## Облачная сборка `.ipa` (без Mac)

1. Откройте вкладку **Actions** в репозитории GitHub -> выберите **Build iOS IPA** и нажмите **Run workflow** (сборка запускается только вручную).
2. Workflow прогонит C++17 тесты `CoreDSP`, сгенерирует `.xcodeproj` через `xcodegen` и соберёт `PulseDSP.ipa` (артефакт `PulseDSP-ipa`).
3. Подпишите и установите `.ipa` через AltStore / SideStore / GBox.

## Локальный запуск C++ тестов (macOS / Linux)

```bash
clang++ -std=c++17 -Wall -Wextra -Werror -ICoreDSP/include CoreDSP/src/*.cpp CoreDSP/tests/test_coredsp.cpp -o test_coredsp
./test_coredsp
```
