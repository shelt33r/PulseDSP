<p align="center">
  <a href="README.md">English</a> | <b>Русский</b>
</p>

# PulseDSP
![PulseDSP](assets/header.png)

Кроссплатформенный энергоэффективный нативный локальный аудиоплеер для **iOS 16.0+** (`dev.shelt33r.PulseDSP`, SwiftUI + Core Audio) и **Android 9.0+ / API 28+** (`dev.shelt33r.pulsedsp`, Jetpack Compose + Oboe) на базе единого чистого **C++17 DSP-ядра (`CoreDSP`)**.

Полностью автономный по умолчанию (без облачных зависимостей, аналитики и сторонних SDK; опциональный онлайн-поиск текстов отключён по умолчанию в Настройках) — с полной поддержкой sideloading на iOS (AltStore / SideStore / GBox) и прямой установкой APK на Android (`arm64-v8a` + `armeabi-v7a`).

---
## Скриншоты

<p align="center">
  <img src="assets/1.jpg" width="23%" alt="PulseDSP — экран 1" />
  <img src="assets/2.jpg" width="23%" alt="PulseDSP — экран 2" />
  <img src="assets/3.jpg" width="23%" alt="PulseDSP — экран 3" />
  <img src="assets/4.jpg" width="23%" alt="PulseDSP — экран 4" />
</p>
<p align="center">
  <img src="assets/5.jpg" width="23%" alt="PulseDSP — экран 5" />
  <img src="assets/6.jpg" width="23%" alt="PulseDSP — экран 6" />
  <img src="assets/7.jpg" width="23%" alt="PulseDSP — экран 7" />
</p>


## Ключевые возможности

### Аудиотракт и DSP (`CoreDSP`, `Float32` PCM)
```text
RingBuffer -> Varispeed Resampler -> ReplayGain (pre-compressor) -> Bass Mono -> Crossfeed -> Compressor -> 10-Band Biquad EQ -> Stereo Width (Mid/Side) -> Balance -> Auto Gain Match -> Peak Limiter (-0.5 dB) -> Output
```

- **Varispeed (скорость + питч):** кубическая интерполяция Эрмита (Hermite) в диапазоне `0.50x – 2.00x` с шагом `0.01x` и режимом **Zero-CPU Bypass** на `1.00x`.
- **ReplayGain 2.0 (в Настройках):** встроенный C++17 `LoudnessMeter` (ITU-R BS.1770-4 / EBU R128), чтение готовых тегов `REPLAYGAIN_*` / `R128_*` без декодирования, быстрый многопоточный скан на Android через `dr_mp3` / `dr_flac` / `dr_wav` (без Binder IPC) и `AVAssetReader` на iOS, режимы **Выкл / Трек / Альбом**, предусиление `-12..+12 dB`, нормализация **до компрессора** для одинакового срабатывания на `Threshold`. Аудиофайлы не изменяются.
- **Компрессор:** встроенный C++17 компрессор (плотный панч в стиле RoughRider3, sidechain HPF, пресеты, ручные параметры `Threshold`, `Ratio`, `Attack`, `Release`, `Mix`, индикатор подавления **GR Meter**, кнопка **Bypass**, глобальный **A/B Bypass** и **Output Level** `-18.0 dB` .. `+12.0 dB`).
  - **iOS:** по умолчанию используется **Audio Damage RoughRider3 (AUv3)** в режиме `LoadOutOfProcess` (с сохранением полного состояния и окном плагина в Landscape-режиме); встроенный C++ компрессор доступен как резервный режим (**Fallback**).
  - **Android:** привязка `AudioSessionId` + `ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION`, переключатель бэкенда `AAudio` / `OpenSL ES`, режим совместимости PulseFX по умолчанию `INDEPENDENT` с авто-байпасом для root DSP-модулей (JamesDSP, ViPER4Android, Dolby Atmos) и приглушение звука до `0.30` вместо паузы на коротких уведомлениях.
- **10-полосный биквадратный эквалайзер (`32 Hz – 16 kHz`):** с кнопкой **Bypass** и **Zero-CPU Bypass** при плоской АЧХ.
- **Bass Mono, Crossfeed и Balance:** опциональное сведение баса в моно, кроссфид для наушников и баланс каналов с обходом при нейтральных значениях.
- **Стерео ширина (Mid/Side):** коэффициент `0.00x – 2.00x` (моно → Zero-CPU Bypass на `1.00x` → расширение сцены) перед защитным лимитером.
- **Auto Gain Match:** автоматическое выравнивание громкости DSP-цепочки (корректно обходится при глобальном байпасе, когда выключен).
- **Peak Limiter (`-0.5 dB`):** отключаемый защитный антиклип-лимитер.
- **Энергоэффективность:** адаптивный размер аудиобуфера (`~23 мс` при активном экране / `~150 мс` `PowerSaving` в фоне), полная остановка UI-таймеров в фоне, fast-path и denormal flush в `CoreDSP`, миниатюры `RGB_565` и Baseline Profile (`profileinstaller`) на Android, генерация статичной размытой обложки 1 раз при смене трека.

### Медиатека, альбомы и плейлисты
- Локальное сканирование папок (`Documents` + UIKit-выбор папок / `securityScopedBookmark` на iOS; папки SAF и `Music/PulseDSP` на Android) с инкрементальным кэшированием метаданных и обложек до `800×800 px` (миниатюры `256 px`, LRU-кэши по `48 МБ`).
- **Альбомы:** автоматическая группировка только подписанных альбомов (от 2 треков, без синглов и без фейковых имён папок `MediaStore` вроде `Telegram`/`Download`), отображение 1–2 основных исполнителей и виртуализованный список с фиксированной шапкой.
- **Постоянные плейлисты и M3U / M3U8:** раздел «Плейлисты» (Room `MIGRATION_4_5` на Android / JSON на iOS), создание, переименование, удаление, добавление треков из полного плеера, меню трека и через массовый выбор с поиском, режим редактирования порядка/удаления (`↑ / ↓ / ×`), импорт/экспорт `.m3u/.m3u8` (UTF-8 / BOM, `#EXTM3U`, `#EXTINF`).
- **Навигация из полного плеера:** тап по названию трека открывает его альбом (если ≥ 2 треков), тап по исполнителю — все его треки.
- Встроенный поиск по названию, артисту и альбому, сортировка **«По номеру трека»** (`discNumber -> trackNumber -> натуральная сортировка`), по дате добавления, названию, исполнителю и размеру файла.

### Тексты песен (120 FPS) и редактор `.lrc`
- Приоритет источников: локальный `[ИмяТрека].lrc` / `.txt` и потоковое чтение встроенных тегов (FLAC `VORBIS_COMMENT`, MP3 ID3v2 `USLT`/`TXXX` — без обрезания большими обложками) -> опциональный онлайн-поиск (выключен по умолчанию в **Настройках**): **LRCLIB** (`lrclib.net`) -> **NetEase** (`music.163.com`).
- Пословная синхронизация **Enhanced LRC** (`<mm:ss.xx>слово`): сохраняется и сдвигается вместе со строкой при записи смещения тайминга в `.lrc` и вставке таймкода (при ручной правке текста строки word-sync сбрасывается для записи нового текста).
- Точное сохранение `.lrc` рядом с треком на Android через SAF (`application/octet-stream`, без `.txt` и дублей `(1)/(2)`) и надёжное атомарное/последовательное сохранение сдвигов (`lyrics_offsets.json`).
- Синхронизированный вывод на 120 FPS: бинарный поиск активной строки (`O(log N)`), **компенсация задержки аудиовывода**, пружинная анимация, перемотка по тапу, кнопка **«К текущей строке»**, **«Сохранить в .lrc»** и живой предпросмотр (с согласованной компенсацией задержки) в редакторе `.lrc`.

### Единый нативный интерфейс
- Нижний капсульный таб-бар с 3 вкладками: **Главная**, **Медиатека**, **Настройки** (плюс автоопределение системного языка RU/EN при первом запуске, настройка силы размытия фона и JSON-бэкап настроек).
- **Адаптивный альбомный / планшетный режим:** двухпанельный полноэкранный плеер на iOS и Android (`compactVertical` для невысоких экранов, выверенные отступы заголовка/исполнителя/прогресс-бара, выравнивание сердечка по названию, закрытие свайпом вниз с обеих сторон) и `NavigationRail` на Android.
- **Плавные переходы и жесты:** push/pop анимации навигации на Android в стиле iOS `NavigationStack` (GPU-дружелюбный `AnimatedContent` без чёрных вспышек), плавное открытие и закрытие `FullPlayer` на обеих платформах и быстрые последовательные свайпы обложки на iOS без блокировки во время анимации.
- **Таймер сна:** `5–60 мин`, «До конца трека», «Свой», плавное затухание громкости `6 с` (`fadeMultiplier` вне `CoreDSP/`), авто-отмена на ручной паузе и смене очереди, минималистичный бейдж `🌙 Nм` в шапке плеера.
- Надёжное запоминание очереди, активного трека, позиции воспроизведения (включая отдельные позиции для треков `> 10 мин`), Shuffle и Repeat между перезапусками приложения.

---

## Архитектура монорепозитория

```text
PulseDSP/
├── CoreDSP/                                      # Чистый C++17 (без платформенных заголовков Apple/Android)
│   ├── include/PulseDSP/                         # RingBuffer, VarispeedResampler, Compressor, BiquadEQ, PeakLimiter, LoudnessMeter, LrcParser, DSPPipeline, C API
│   ├── src/                                      # Реализация DSP-пайплайна, EBU R128 / BS.1770-4 метра и LRC-парсера
│   └── tests/                                    # Standalone C++17 unit-тесты
├── ios/
│   ├── PlatformAudio/                            # ExtAudioFile, AudioUnit RemoteIO, AUv3HostViewController (RoughRider3)
│   ├── App/                                      # SwiftUI UI, медиатека, альбомы, плейлисты, ReplayGain, M3uCodec, тексты и редактор .lrc
│   └── project.yml                               # Конфигурация XcodeGen
├── android/
│   ├── app/src/main/cpp/                         # OboeAudioEngine, FastLoudnessScanner (dr_libs), MediaCodecDecoder, JNI, CMakeLists.txt
│   ├── app/src/main/java/dev/shelt33r/pulsedsp/  # Jetpack Compose UI, Media3, Room (v5), SAF, ReplayGain, плейлисты, M3uCodec, тексты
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

## Благодарности и сторонние лицензии

- **[Cosmos Music Player](https://github.com/clquwu/Cosmos-Music-Player)** — спасибо автору проекта за вдохновение в подходе к чистому, минималистичному и удобному интерфейсу локального аудиоплеера.
- **[Lune Music Player](https://github.com/MrDemonc/Lune)** — спасибо автору проекта за вдохновение в типографике, визуальном стиле и оформлении интерфейса плеера.
- **[`dr_libs`](https://github.com/mackron/dr_libs) (`dr_mp3.h`, `dr_flac.h`, `dr_wav.h`)** — однофайловые аудиодекодеры David Reid (`mackron`), используемые для быстрого внутрипроцессного сканирования ReplayGain на Android. Лицензия: **Public Domain / MIT-0**.
- **[Google Oboe](https://github.com/google/oboe)** — нативный низколатентный аудиовывод на Android (`AAudio` / `OpenSL ES`). Лицензия: **Apache License 2.0**.
- **Audio Damage RoughRider3** — опциональный внешний AUv3-плагин на iOS, устанавливаемый пользователем отдельно (в репозиторий и сборку приложения не входит). Название и товарный знак принадлежат **Audio Damage, Inc.**
- **LRCLIB (`lrclib.net`)** и **NetEase (`music.163.com`)** — опциональные сторонние источники текстов песен, **отключённые по умолчанию**; все права на тексты песен принадлежат их правообладателям.
- **Отказ от ответственности:** PulseDSP является независимым локальным аудиоплеером, не распространяет и не содержит защищённый авторским правом аудиоконтент. Все упомянутые торговые марки принадлежат их соответствующим владельцам.

---

Подробная продуктовая и техническая спецификация доступна в [SPEC.md](SPEC.md).
