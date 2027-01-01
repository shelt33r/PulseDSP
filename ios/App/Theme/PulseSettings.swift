import SwiftUI

enum AppLanguage: String, CaseIterable, Identifiable, Sendable {
    case ru = "ru"
    case en = "en"

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .ru: return "Русский"
        case .en: return "English"
        }
    }

    static var systemDefault: AppLanguage {
        let preferred = Locale.preferredLanguages.first?.lowercased() ?? ""
        return preferred.hasPrefix("ru") ? .ru : .en
    }

    static func from(code: String) -> AppLanguage {
        AppLanguage(rawValue: code) ?? systemDefault
    }
}

enum LyricsFontFamilyOption: String, CaseIterable, Identifiable, Sendable {
    case `default` = "default"
    case rounded = "rounded"
    case serif = "serif"
    case monospaced = "monospaced"

    var id: String { rawValue }

    var fontDesign: Font.Design {
        switch self {
        case .default:    return .default
        case .rounded:    return .rounded
        case .serif:      return .serif
        case .monospaced: return .monospaced
        }
    }

    func title(lang: AppLanguage) -> String {
        switch self {
        case .default:    return lang == .en ? "Default (SF Pro)" : "Стандартный (SF Pro)"
        case .rounded:    return lang == .en ? "Rounded" : "Округлый"
        case .serif:      return lang == .en ? "Serif" : "С засечками"
        case .monospaced: return lang == .en ? "Monospaced" : "Моноширинный"
        }
    }

    func shortTitle(lang: AppLanguage) -> String {
        switch self {
        case .default:    return lang == .en ? "Default" : "Стандартный"
        case .rounded:    return lang == .en ? "Rounded" : "Округлый"
        case .serif:      return lang == .en ? "Serif" : "С засечками"
        case .monospaced: return lang == .en ? "Monospaced" : "Моноширинный"
        }
    }
}

enum LyricsAlignmentOption: String, CaseIterable, Identifiable, Sendable {
    case leading = "leading"
    case center = "center"

    var id: String { rawValue }

    var textAlignment: TextAlignment {
        self == .center ? .center : .leading
    }

    var horizontalAlignment: HorizontalAlignment {
        self == .center ? .center : .leading
    }

    var frameAlignment: Alignment {
        self == .center ? .center : .leading
    }

    var scaleAnchor: UnitPoint {
        self == .center ? .center : .leading
    }

    func title(lang: AppLanguage) -> String {
        switch self {
        case .leading: return lang == .en ? "Leading" : "По левому краю"
        case .center:  return lang == .en ? "Center" : "По центру"
        }
    }
}

enum ArtworkCornerOption: Double, CaseIterable, Identifiable, Sendable {
    case rounded = 16.0
    case square = 0.0

    var id: Double { rawValue }

    func title(lang: AppLanguage) -> String {
        switch self {
        case .rounded: return lang == .en ? "Rounded" : "Скруглённые"
        case .square:  return lang == .en ? "Square" : "Прямые"
        }
    }
}

enum ScreenBlurStyle: String, CaseIterable, Identifiable, Sendable {
    case artwork
    case accent

    var id: String { rawValue }

    func title(lang: AppLanguage) -> String {
        switch self {
        case .artwork: return lang == .en ? "Track Artwork" : "Из обложки"
        case .accent:  return lang == .en ? "Accent Glow" : "Акцентное свечение"
        }
    }
}

enum PulseLayoutMode: String, CaseIterable, Identifiable {
    case auto
    case phone
    case tablet

    var id: String { rawValue }

    func title(lang: AppLanguage) -> String {
        switch self {
        case .auto: return lang == .en ? "Auto" : "Авто"
        case .phone: return lang == .en ? "Phone" : "Телефон"
        case .tablet: return lang == .en ? "Tablet" : "Планшет"
        }
    }
}

enum PulseSettingsKeys {
    static let oledModeEnabled = "oledModeEnabled"
    static let playlistOledModeEnabled = "playlistOledModeEnabled"
    static let playerBlurEnabled = "playerBlurEnabled"
    static let playerBackdropDarkness = "playerBackdropDarkness"
    static let playerBackdropBlurIntensity = "playerBackdropBlurIntensity"
    static let layoutMode = "layoutMode"
    static let detectedIsTablet = "detectedIsTablet_v1"
    static let screenBlurEnabled = "screenBlurEnabled"
    static let screenBlurStyle = "screenBlurStyle"
    static let powerSavingModeEnabled = "powerSavingModeEnabled"
    static let lyricsFontFamily = "lyricsFontFamily"
    static let lyricsFontSize = "lyricsFontSize"
    static let lyricsAlignment = "lyricsAlignment"
    static let artworkCornerRadius = "artworkCornerRadius"
    static let language = "app_language"
    static let customHomeTitle = "custom_home_title"
    static let keepScreenOnPlayer = "keep_screen_on_player"
    static let keepScreenOnLyrics = "keep_screen_on_lyrics"
    static let lyricsOnlineLrclibEnabled = "lyrics_online_lrclib_enabled"
    static let lyricsOnlineNeteaseEnabled = "lyrics_online_netease_enabled"
    static let importExternalLrcEnabled = "importExternalLrcEnabled"
}

struct PulseStrings: Sendable {
    let lang: AppLanguage
    var isEnglish: Bool { lang == .en }

    init(_ code: String) {
        self.lang = AppLanguage.from(code: code)
    }

    init(_ lang: AppLanguage) {
        self.lang = lang
    }

    // Tabs & Common
    var tabHome: String { isEnglish ? "Home" : "Главная" }
    var tabLibrary: String { isEnglish ? "Library" : "Медиатека" }
    var tabSettings: String { isEnglish ? "Settings" : "Настройки" }
    var play: String { isEnglish ? "Play" : "Воспроизвести" }
    var pause: String { isEnglish ? "Pause" : "Пауза" }
    var next: String { isEnglish ? "Next" : "Вперёд" }
    var previous: String { isEnglish ? "Previous" : "Назад" }
    var shuffle: String { isEnglish ? "Shuffle" : "Перемешать" }
    var repeatLabel: String { isEnglish ? "Repeat" : "Повтор" }
    var back: String { isEnglish ? "Back" : "Назад" }
    var done: String { isEnglish ? "Done" : "Готово" }
    var cancel: String { isEnglish ? "Cancel" : "Отмена" }
    var reset: String { isEnglish ? "Reset" : "Сброс" }
    var refresh: String { isEnglish ? "Refresh" : "Обновить" }
    var add: String { isEnglish ? "Add" : "Добавить" }
    var delete: String { isEnglish ? "Delete" : "Удалить" }
    var clear: String { isEnglish ? "Clear" : "Очистить" }
    var menu: String { isEnglish ? "Menu" : "Меню" }

    // Home
    var pickFolder: String { isEnglish ? "Open PulseDSP in Files" : "Открыть PulseDSP в «Файлах»" }
    var importFile: String { isEnglish ? "Import audio files" : "Импортировать файлы" }
    var openInFiles: String { isEnglish ? "Open in Files" : "Открыть в «Файлах»" }
    var emptyLibraryTitle: String { isEnglish ? "Library is empty" : "Медиатека пуста" }
    var emptyLibraryDesc: String {
        isEnglish
            ? "Import audio files directly, or copy album folders into PulseDSP via the Files app."
            : "Импортируйте аудиофайлы или скопируйте папки с альбомами в PulseDSP через приложение «Файлы»."
    }
    var quickStart: String { isEnglish ? "Quick Picks" : "Начать слушать" }
    var forYou: String { isEnglish ? "For You" : "Для вас" }
    var yourDays: String { isEnglish ? "Heavy Rotation" : "Ваши дни" }
    func yourDaysSub(_ plays: Int) -> String {
        isEnglish ? "Most played · \(plays) plays" : "Чаще слушаете · \(plays) прослушиваний"
    }
    var mixPrefix: String { isEnglish ? "Mix:" : "Микс:" }
    func mixArtistSub(_ artist: String, _ plays: Int) -> String {
        isEnglish ? "Deep dive" : "Погружение в дискографию"
    }
    var discoveryMix: String { isEnglish ? "Discovery\nMix" : "Случайный\nмикс" }
    private func pluralTracksRu(_ count: Int) -> String {
        let absCount = abs(count)
        let mod100 = absCount % 100
        let mod10 = absCount % 10
        let word: String
        if mod100 >= 11 && mod100 <= 14 {
            word = "треков"
        } else if mod10 == 1 {
            word = "трек"
        } else if mod10 >= 2 && mod10 <= 4 {
            word = "трека"
        } else {
            word = "треков"
        }
        return "\(count) \(word)"
    }

    private func pluralTracksEn(_ count: Int) -> String {
        count == 1 ? "1 track" : "\(count) tracks"
    }

    func discoveryMixSub(_ count: Int) -> String {
        isEnglish ? "\(count) random tracks" : "Подборка на \(pluralTracksRu(count))"
    }
    var freshMix: String { isEnglish ? "Shuffle\nStream" : "Свежий\nпоток" }
    func freshMixSub(_ count: Int) -> String {
        isEnglish ? "\(count) fresh picks" : "Случайные: \(pluralTracksRu(count))"
    }
    var topArtists: String { isEnglish ? "Top Artists" : "Любимые исполнители" }
    func tracksCountShort(_ count: Int) -> String {
        isEnglish ? pluralTracksEn(count) : pluralTracksRu(count)
    }
    var recentlyAdded: String { isEnglish ? "Recently Added" : "Недавно добавленные" }
    var showAll: String { isEnglish ? "See All" : "Показать все" }

    // Library & Folders
    var searchTitle: String { isEnglish ? "Search" : "Поиск" }
    var searchPlaceholder: String {
        isEnglish ? "Search tracks, artists, albums" : "Поиск по трекам, артистам, альбомам"
    }
    var onThisDevice: String { isEnglish ? "On This Device" : "На этом устройстве" }
    var favorites: String { isEnglish ? "Favorites" : "Избранное" }
    var albums: String { isEnglish ? "Albums" : "Альбомы" }
    var noAlbumsTitle: String { isEnglish ? "No albums yet" : "Альбомы не найдены" }
    var noAlbumsDesc: String {
        isEnglish
            ? "Albums appear automatically from tracks that share an album tag (2 or more tracks)."
            : "Альбомы формируются автоматически из треков с одинаковым названием альбома (от 2 треков)."
    }
    var variousArtists: String { isEnglish ? "Various Artists" : "Разные исполнители" }
    var folders: String { isEnglish ? "Folders" : "Папки" }
    var internalFolderName: String { isEnglish ? "Imported (PulseDSP)" : "Импортированные (PulseDSP)" }
    var noFoldersTitle: String { isEnglish ? "No folders added" : "Папки не добавлены" }
    var noFoldersDesc: String {
        isEnglish
            ? "Copy album folders into On My iPhone → PulseDSP in the Files app to browse them here."
            : "Скопируйте папки с альбомами в «На iPhone → PulseDSP» в приложении «Файлы», чтобы они появились здесь."
    }
    var addFolderAction: String { isEnglish ? "Open in Files" : "Открыть в «Файлах»" }
    var tracksSection: String { isEnglish ? "Tracks" : "Треки" }
    func foundCount(_ count: Int) -> String {
        isEnglish ? "Found: \(count)" : "Найдено: \(count)"
    }
    var sorting: String { isEnglish ? "Sort" : "Сортировка" }
    func collectionSummary(_ count: Int, _ hours: Int, _ mins: Int) -> String {
        if isEnglish {
            let label = pluralTracksEn(count)
            return hours > 0 ? "\(label) · \(hours)h \(mins)m" : "\(label) · \(mins)m"
        }
        let label = pluralTracksRu(count)
        return hours > 0 ? "\(label) · \(hours) ч \(mins) мин" : "\(label) · \(mins) мин"
    }

    // Track Menu
    var addToFavorites: String { isEnglish ? "Favorite" : "В избранное" }
    var removeFromFavorites: String { isEnglish ? "Unfavorite" : "Убрать из избранного" }
    var lrcEditor: String { isEnglish ? ".lrc Editor" : "Редактор .lrc" }
    var dspSettings: String { isEnglish ? "DSP Settings" : "Настройки DSP" }

    // Player & Lyrics & Queue
    var noTrack: String { isEnglish ? "No Track" : "Нет трека" }
    var lyricsLabel: String { isEnglish ? "Lyrics" : "Текст песни" }
    var queueLabel: String { isEnglish ? "Queue" : "Очередь" }
    var importLrc: String { isEnglish ? "Import .lrc" : "Импортировать .lrc" }
    var retryLyricsSearch: String { isEnglish ? "Search Lyrics Again" : "Найти текст заново" }
    var searchingLyrics: String { isEnglish ? "Searching lyrics..." : "Поиск текста песни..." }
    var noActiveTrack: String { isEnglish ? "No active track" : "Нет активного трека" }
    var lyricsNotFound: String { isEnglish ? "Lyrics not found" : "Текст песни не найден" }
    var dspAndEffects: String { isEnglish ? "DSP & RoughRider3" : "DSP и RoughRider3" }
    var importingProgress: String {
        isEnglish ? "Copying into PulseDSP..." : "Копирование в папку PulseDSP..."
    }
    var scanningProgress: String {
        isEnglish ? "Scanning library..." : "Сканирование медиатеки..."
    }

    // Settings
    var settingsTitle: String { isEnglish ? "Settings" : "Настройки" }
    var settingsAppearance: String { isEnglish ? "Appearance" : "Оформление" }
    var settingsOledMode: String { isEnglish ? "OLED Mode (#000000)" : "OLED-режим (#000000)" }
    var settingsOledModeSub: String {
        isEnglish ? "Pure black backgrounds with thin card borders" : "Чисто чёрный фон и тонкая обводка карточек"
    }
    var settingsPlaylistOledMode: String { isEnglish ? "OLED mode in playlists" : "OLED-режим в плейлистах" }
    var settingsPlaylistOledModeSub: String {
        isEnglish ? "Disable blurred backdrop on playlist and folder screens" : "Отключать размытый фон на экранах плейлистов и папок"
    }
    var settingsPlayerBlur: String { isEnglish ? "Blurred player backdrop" : "Размытие фона в плеере" }
    var settingsPlayerBlurSub: String {
        isEnglish ? "Static cached texture generated per track" : "Статичная текстура из обложки (1 раз на трек)"
    }
    var settingsBackdropDarkness: String { isEnglish ? "Backdrop darkness" : "Затемнение фона" }
    var settingsBlurIntensity: String { isEnglish ? "Backdrop blur intensity" : "Сила размытия фона" }
    var settingsLayoutMode: String { isEnglish ? "Layout mode" : "Режим интерфейса" }
    var settingsScreenBlur: String { isEnglish ? "Static Blurred Backdrop" : "Статичный размытый фон экранов" }
    var settingsScreenBlurSub: String {
        isEnglish ? "Render low-res ambient blur behind screens" : "Мягкое статичное размытие за экранами"
    }
    var settingsScreenBlurStyle: String { isEnglish ? "Backdrop source" : "Источник размытого фона" }
    var settingsLyricsFont: String { isEnglish ? "Lyrics font" : "Шрифт текста песни" }
    var settingsLyricsFontSize: String { isEnglish ? "Lyrics size" : "Размер текста песни" }
    var settingsLyricsAlignment: String { isEnglish ? "Lyrics alignment" : "Выравнивание текста" }
    var settingsArtworkCorners: String { isEnglish ? "Artwork corners" : "Углы обложки" }
    var settingsLanguage: String { isEnglish ? "Language" : "Язык интерфейса" }
    var settingsHomeTitle: String { isEnglish ? "Custom Home Title" : "Название экрана «Главная»" }
    var settingsHomeTitleHint: String { isEnglish ? "Default: Home" : "По умолчанию: Главная" }

    var settingsDisplay: String { isEnglish ? "Display & Power" : "Экран и питание" }
    var settingsPowerSaving: String { isEnglish ? "Power Saving Mode" : "Режим энергосбережения" }
    var settingsPowerSavingSub: String {
        isEnglish
            ? "Uses 250 ms background audio buffer"
            : "Использует буфер 250 мс в фоне"
    }
    var keepScreenOnPlayer: String { isEnglish ? "Keep screen on in Player" : "Не выключать экран в плеере" }
    var keepScreenOnPlayerSub: String {
        isEnglish ? "While fullscreen player is open" : "Пока открыт полноэкранный плеер"
    }
    var keepScreenOnLyrics: String { isEnglish ? "Keep screen on in Lyrics" : "Не выключать экран в тексте песни" }
    var keepScreenOnLyricsSub: String {
        isEnglish ? "Only while Lyrics view is open" : "Только при открытой вкладке Lyrics"
    }

    var settingsLibraryAndFolders: String { isEnglish ? "Library & Folders" : "Медиатека и папки" }
    var importFolderMenu: String { isEnglish ? "Import folder to PulseDSP" : "Импортировать папку в PulseDSP" }
    var importFilesMenu: String { isEnglish ? "Import files to PulseDSP" : "Импортировать файлы в PulseDSP" }
    var importExternalLrcTitle: String { isEnglish ? "Import external .lrc / .txt" : "Импорт внешних .lrc / .txt" }
    var importExternalLrcSub: String {
        isEnglish
            ? "Include .lrc/.txt files when picking music or folders"
            : "Разрешить выбор и копирование .lrc/.txt вместе с треками"
    }
    var openFolderInFiles: String { isEnglish ? "Open PulseDSP folder in Files" : "Открыть папку PulseDSP в «Файлах»" }
    var rescanLibrary: String { isEnglish ? "Rescan library" : "Пересканировать медиатеку" }
    var clearArtworkCache: String { isEnglish ? "Clear artwork cache" : "Очистить кэш обложек" }

    var settingsAudioEngine: String {
        isEnglish ? "Audio Engine (C++17 Core Audio)" : "Аудиодвижок (C++17 Core Audio)"
    }
    var engineLabel: String { isEnglish ? "Engine" : "Движок" }
    var outputRateLabel: String { isEnglish ? "Output rate" : "Частота вывода" }
    var ioBufferLabel: String { isEnglish ? "I/O buffer" : "Текущий буфер I/O" }
    var tracksInDbLabel: String { isEnglish ? "Tracks in library" : "Треков в базе" }
    var settingsOnlineLyrics: String { isEnglish ? "Online Lyrics Search" : "Онлайн-поиск текстов" }
    var settingsOnlineLyricsOffSummary: String { isEnglish ? "Off (strictly offline)" : "Выкл. (строгий оффлайн)" }
    var lyricsSourceLrclib: String { "LRCLIB (lrclib.net)" }
    var lyricsSourceLrclibSub: String {
        isEnglish
            ? "Synced (.lrc) and plain lyrics, saved locally"
            : "Синхронизированные (.lrc) и обычные тексты с кэшированием"
    }
    var lyricsSourceNetease: String { "NetEase (music.163.com)" }
    var lyricsSourceNeteaseSub: String {
        isEnglish
            ? "Synced (.lrc) lyrics including Russian and global tracks"
            : "Синхронизированные (.lrc) тексты, включая русскоязычные треки"
    }
    var onlineLyricsDisabledHint: String {
        isEnglish
            ? "Online search is disabled in Settings (offline mode)"
            : "Онлайн-поиск отключён в Настройках (автономный режим)"
    }
    var settingsAbout: String { isEnglish ? "About" : "О приложении" }
    var settingsBackupSection: String { isEnglish ? "Backup" : "Резервная копия" }
    var settingsExportJson: String { isEnglish ? "Export Settings (JSON)" : "Экспорт настроек (JSON)" }
    var settingsImportJson: String { isEnglish ? "Import Settings (JSON)" : "Импорт настроек (JSON)" }
    var settingsImportSuccess: String { isEnglish ? "Settings imported" : "Настройки импортированы" }
    var settingsImportFailed: String { isEnglish ? "Failed to read JSON" : "Не удалось прочитать JSON" }
    var playNext: String { isEnglish ? "Play Next" : "Играть следующим" }
    var addToQueue: String { isEnglish ? "Add to Queue" : "Добавить в очередь" }
    var forgottenMix: String { isEnglish ? "Forgotten\ntracks" : "Забытые\nтреки" }
    var forgottenMixSub: String { isEnglish ? "Rarely played" : "Давно не слушали" }
    var forYouNotEnoughData: String { isEnglish ? "Not enough listening data" : "Мало данных о прослушиваниях" }
    var saveOffsetToLrc: String { isEnglish ? "Save" : "В файл" }
    var offsetSavedToLrc: String { isEnglish ? "Timing saved to .lrc" : "Тайминг сохранён в .lrc" }
    var saveLyricsToLrc: String { isEnglish ? "Save to .lrc" : "Сохранить в .lrc" }
    var lyricsSavedToFile: String { isEnglish ? "Lyrics saved" : "Текст сохранён" }
    var deleteLyrics: String { isEnglish ? "Delete lyrics" : "Удалить текст" }
    var lyricsDeleted: String { isEnglish ? "Lyrics deleted" : "Текст удалён" }
    var versionLabel: String { isEnglish ? "Version" : "Версия" }

    // LRC Editor
    var save: String { isEnglish ? "Save" : "Сохранить" }
    var lineTextHint: String { isEnglish ? "Line text" : "Текст строки" }
    var insertTimecode: String { isEnglish ? "Insert timestamp" : "Вставить таймкод" }
}
