<p align="center">
  <b>Русский</b> | <a href="README.en.md">English</a>
</p>

# PulseDSP
![PulseDSP](assets/header.png)

Кроссплатформенный энергоэффективный нативный локальный аудиоплеер для **iOS 16.0+** (`dev.shelt33r.PulseDSP`, SwiftUI + Core Audio) и **Android 9.0+ / API 28+** (`dev.shelt33r.pulsedsp`, Jetpack Compose + Oboe) на базе единого чистого **C++17 DSP-ядра (`CoreDSP`)**.

Полностью автономный по умолчанию (без облачных зависимостей, аналитики и сторонних SDK; опциональный онлайн-поиск текстов отключён по умолчанию в Настройках) — с полной поддержкой sideloading на iOS (AltStore / SideStore / GBox) и прямой установкой APK на Android (`arm64-v8a` + `armeabi-v7a`).

---
## Скриншоты

<p align="center">
  <img src="assets/1.jpg" width="31%" alt="PulseDSP — экран 1" />
  <img src="assets/2.jpg" width="31%" alt="PulseDSP — экран 2" />
  <img src="assets/3.jpg" width="31%" alt="PulseDSP — экран 3" />
</p>
<p align="center">
  <img src="assets/4.jpg" width="31%" alt="PulseDSP — экран 4" />
  <img src="assets/5.jpg" width="31%" alt="PulseDSP — экран 5" />
</p>


## Ключевые возможности

### Аудиотракт и DSP (`CoreDSP`, `Float32` PCM)
```text
RingBuffer -> Varispeed Resampler -> Compressor -> 10-Band Biquad EQ -> Peak Limiter (-0.5 dB) -> Output
```

- **Varispeed (скорость + питч):** кубическая интерполяция Эрмита (Hermite) в диапазоне `0.50x – 2.00x` с шагом `0.01x` и режимом **Zero-CPU Bypass** на `1.00x`.
- **Компрессор:** встроенный C++17 компрессор (плотный панч в стиле RoughRider3, sidechain HPF `~110 Hz`, пресеты, ручные параметры `Threshold`, `Ratio`, `Attack`, `Release`, `Mix`, кнопка **Bypass** и **Output Level** `-18.0 dB` .. `+12.0 dB`).
  - **iOS:** по умолчанию используется **Audio Damage RoughRider3 (AUv3)** в режиме `LoadOutOfProcess` (с окном плагина в Landscape-режиме); встроенный C++ компрессор доступен как резервный режим (**Fallback**).
  - **Android:** привязка `AudioSessionId` + `ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION` и переключатель бэкенда `AAudio` / `OpenSL ES` для совместимости с root DSP-модулями (JamesDSP, ViPER4Android, Dolby Atmos).
- **10-полосный биквадратный эквалайзер (`32 Hz – 16 kHz`):** с кнопкой **Bypass** и **Zero-CPU Bypass** при плоской АЧХ.
- **Peak Limiter (`-0.5 dB`):** отключаемый защитный антиклип-лимитер.
- **Энергоэффективность:** адаптивный размер аудиобуфера (`~23 мс` при активном экране / `~150 мс` `PowerSaving` в фоне), полная остановка UI-таймеров в фоне, генерация статичной размытой обложки 1 раз при смене трека.

### Медиатека и сортировка
- Локальное сканирование папок (`Documents` + подключённые папки через `securityScopedBookmark` с рекурсивным чтением на iOS; папки SAF и `Music/PulseDSP` на Android) с инкрементальным кэшированием метаданных и обложек до `600x600 px`.
- Встроенный поиск по названию, артисту и альбому.
- Сортировка **«По номеру трека»** (`discNumber -> trackNumber -> натуральная сортировка по имени файла`), а также по дате добавления, названию, исполнителю и размеру файла.

### Тексты песен (120 FPS) и редактор `.lrc`
- Приоритет источников: локальный `[ИмяТрека].lrc` / `.txt` и встроенные теги -> опциональный онлайн-поиск (выключен по умолчанию в **Настройках**): **LRCLIB** (`lrclib.net`) -> **NetEase** (`music.163.com`).
- Синхронизированный вывод текста на 120 FPS: бинарный поиск активной строки (`O(log N)`), пружинная анимация, перемотка по тапу на любую строку и закрытие свайпом вниз без конфликта со скроллом.
- Встроенный редактор `.lrc` с импортом и кнопкой быстрой вставки таймкода (`[mm:ss.xx]`).

### Единый нативный интерфейс
- Нижний капсульный таб-бар с 3 вкладками: **Главная**, **Медиатека**, **Настройки**.
- На главном экране: секции **«Начать слушать»**, **«Для вас»**, **«Недавно добавленные»** и парящая капсула мини-плеера.
- Полноэкранный плеер с быстрым доступом к **Тексту / Редактору**, **Выводу звука**, **DSP** и **Очереди**.
- Автоматическое сохранение очереди, активного трека, позиции воспроизведения, Shuffle и Repeat между полными перезапусками приложения.

---

## Архитектура монорепозитория

```text
PulseDSP/
├── CoreDSP/                                      # Чистый C++17 (без платформенных заголовков Apple/Android)
│   ├── include/PulseDSP/                         # RingBuffer, VarispeedResampler, Compressor, BiquadEQ, PeakLimiter, LrcParser, DSPPipeline, C API
│   ├── src/                                      # Реализация DSP-пайплайна и LRC-парсера
│   └── tests/                                    # Standalone C++17 unit-тесты
├── ios/
│   ├── PlatformAudio/                            # ExtAudioFile, AudioUnit RemoteIO, AUv3HostViewController (RoughRider3)
│   ├── App/                                      # SwiftUI интерфейс, медиатека, тексты (локальные + опц. LRCLIB/NetEase) + редактор .lrc
│   └── project.yml                               # Конфигурация XcodeGen
├── android/
│   ├── app/src/main/cpp/                         # OboeAudioEngine (AAudio/OpenSL ES), MediaCodecDecoder (NDK), JNI-мост, CMakeLists.txt
│   ├── app/src/main/java/dev/shelt33r/pulsedsp/  # Jetpack Compose UI, Media3, Room, SAF-медиатека, тексты песен
│   ├── build.gradle.kts / app/build.gradle.kts   # Конфигурация Gradle (API 35, minSdk 28)
├── .github/workflows/
│   ├── build-ios.yml                             # Сборка PulseDSP.ipa на macOS (ручной запуск)
│   └── build-android.yml                         # Сборка PulseDSP.apk на Ubuntu
└── SPEC.md                                       # Единая продуктовая и техническая спецификация
```

---

## Облачная сборка в GitHub Actions

### iOS (`.ipa`, без Mac)
1. Откройте вкладку **Actions** -> выберите **Build iOS IPA** и нажмите **Run workflow** (запускается вручную).
2. Workflow прогонит C++17 тесты `CoreDSP`, сгенерирует `.xcodeproj` через `xcodegen` и соберёт `PulseDSP.ipa` (артефакт **`PulseDSP-ipa`**).
3. Подпишите и установите `.ipa` через **AltStore** / **SideStore** / **GBox**.

### Android (`.apk`)
1. Запустите сборку вручную на GitHub: **Actions -> Build Android APK -> Run workflow**.
2. Workflow прогонит C++17 тесты `CoreDSP` и соберёт release APK для `arm64-v8a` и `armeabi-v7a` (артефакт **`PulseDSP-apk`**, файл `PulseDSP.apk`).
3. Установите `PulseDSP.apk` напрямую на устройство с Android 9.0+.

---

## Локальная разработка и тесты

### C++17 unit-тесты `CoreDSP` (macOS / Linux)
```bash
clang++ -std=c++17 -Wall -Wextra -Werror -ICoreDSP/include CoreDSP/src/*.cpp CoreDSP/tests/test_coredsp.cpp -o test_coredsp
./test_coredsp
```

### Сборка Android APK локально
Требуются JDK 17, Android SDK (API 35), NDK `27.1.12297006`, CMake `3.22.1`:
```bash
gradle -p android assembleRelease
```

### Генерация Xcode-проекта для iOS (macOS)
Требуется [XcodeGen](https://github.com/yonaskolb/XcodeGen):
```bash
cd ios && xcodegen generate
```

---

Подробная продуктовая и техническая спецификация доступна в [SPEC.md](SPEC.md).
