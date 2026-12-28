package dev.shelt33r.pulsedsp.ui.theme

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppLanguage(
    val code: String,
    val displayName: String
) {
    RU("ru", "Русский"),
    EN("en", "English");

    companion object {
        fun systemDefault(): AppLanguage {
            val sys = java.util.Locale.getDefault().language.lowercase(java.util.Locale.ROOT)
            return if (sys.startsWith("ru")) RU else EN
        }

        fun fromCode(code: String?): AppLanguage =
            entries.firstOrNull { it.code == code } ?: systemDefault()
    }
}

enum class PulseFontOption(
    val id: String,
    val title: String,
    val subtitle: String
) {
    ONEST(
        id = "onest",
        title = "Onest",
        subtitle = "Сбалансированный современный UI-гротеск под русский и латиницу"
    ),
    NUNITO(
        id = "nunito",
        title = "Nunito",
        subtitle = "Округлый гротеск с полной кириллицей"
    ),
    NUNITO_QUICKSAND(
        id = "nunito_quicksand",
        title = "Nunito + Quicksand",
        subtitle = "Латиница и цифры из Lune, кириллица Nunito"
    ),
    GOOGLE_SANS_FLEX(
        id = "google_sans_flex",
        title = "Google Sans Flex Plus",
        subtitle = "Современный геометрический шрифт Google"
    ),
    INTER(
        id = "inter",
        title = "Inter",
        subtitle = "Чёткий UI-гротеск в духе Apple SF Pro"
    ),
    SYSTEM(
        id = "system",
        title = "Системный",
        subtitle = "Шрифт устройства по умолчанию"
    );

    companion object {
        fun fromId(id: String?): PulseFontOption =
            entries.firstOrNull { it.id == id } ?: NUNITO_QUICKSAND
    }
}

enum class LyricsFontOption(val id: String) {
    DEFAULT("default"),
    ROUNDED("rounded"),
    SERIF("serif"),
    MONOSPACED("monospaced");

    companion object {
        fun fromId(id: String?): LyricsFontOption =
            entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

enum class LyricsAlignmentOption(val id: String) {
    LEADING("leading"),
    CENTER("center");

    companion object {
        fun fromId(id: String?): LyricsAlignmentOption =
            entries.firstOrNull { it.id == id } ?: CENTER
    }
}

enum class ScreenBlurStyle(val key: String) {
    ARTWORK("artwork"),
    ACCENT("accent");

    fun localizedTitle(language: AppLanguage): String = when (this) {
        ARTWORK -> if (language == AppLanguage.EN) "Track Artwork" else "Из обложки"
        ACCENT -> if (language == AppLanguage.EN) "Accent Glow" else "Акцентное свечение"
    }

    companion object {
        fun fromKey(key: String?): ScreenBlurStyle =
            entries.firstOrNull { it.key == key } ?: ARTWORK
    }
}

enum class ArtworkCornerOption(val radiusDp: Float) {
    ROUNDED(16f),
    SQUARE(0f);

    companion object {
        fun fromRadius(radius: Float): ArtworkCornerOption =
            if (radius <= 0.5f) SQUARE else ROUNDED
    }
}

enum class LayoutMode(val key: String) {
    AUTO("auto"),
    PHONE("phone"),
    TABLET("tablet");

    fun localizedTitle(language: AppLanguage): String = when (this) {
        AUTO -> if (language == AppLanguage.EN) "Auto" else "Авто"
        PHONE -> if (language == AppLanguage.EN) "Phone" else "Телефон"
        TABLET -> if (language == AppLanguage.EN) "Tablet" else "Планшет"
    }

    companion object {
        fun fromKey(key: String?): LayoutMode =
            entries.firstOrNull { it.key == key } ?: AUTO
    }
}

/**
 * Stores UI appearance & behavior preferences such as font, language,
 * custom Home header title, and Keep-Screen-On flags.
 */
class UiPreferencesManager(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _fontOption = MutableStateFlow(
        PulseFontOption.fromId(prefs.getString(KEY_FONT_OPTION, null))
    )
    val fontOption: StateFlow<PulseFontOption> = _fontOption.asStateFlow()

    private val _language = MutableStateFlow(
        AppLanguage.fromCode(prefs.getString(KEY_LANGUAGE, null))
    )
    val language: StateFlow<AppLanguage> = _language.asStateFlow()

    private val _keepScreenOnPlayer = MutableStateFlow(
        prefs.getBoolean(KEY_KEEP_SCREEN_ON_PLAYER, false)
    )
    val keepScreenOnPlayer: StateFlow<Boolean> = _keepScreenOnPlayer.asStateFlow()

    private val _keepScreenOnLyrics = MutableStateFlow(
        prefs.getBoolean(KEY_KEEP_SCREEN_ON_LYRICS, false)
    )
    val keepScreenOnLyrics: StateFlow<Boolean> = _keepScreenOnLyrics.asStateFlow()

    private val _stopOnTaskRemoved = MutableStateFlow(
        prefs.getBoolean(KEY_STOP_ON_TASK_REMOVED, true)
    )
    val stopOnTaskRemoved: StateFlow<Boolean> = _stopOnTaskRemoved.asStateFlow()

    private val _powerSavingMode = MutableStateFlow(
        prefs.getBoolean(KEY_POWER_SAVING_MODE, false)
    )
    val powerSavingMode: StateFlow<Boolean> = _powerSavingMode.asStateFlow()

    private val _deepBufferBackground = MutableStateFlow(
        prefs.getBoolean(KEY_DEEP_BUFFER_BACKGROUND, false)
    )
    val deepBufferBackground: StateFlow<Boolean> = _deepBufferBackground.asStateFlow()

    private val _customHomeTitle = MutableStateFlow(
        prefs.getString(KEY_CUSTOM_HOME_TITLE, "") ?: ""
    )
    val customHomeTitle: StateFlow<String> = _customHomeTitle.asStateFlow()

    private val _lyricsOnlineLrclib = MutableStateFlow(
        prefs.getBoolean(KEY_LYRICS_ONLINE_LRCLIB, false)
    )
    val lyricsOnlineLrclib: StateFlow<Boolean> = _lyricsOnlineLrclib.asStateFlow()

    private val _lyricsOnlineNetease = MutableStateFlow(
        prefs.getBoolean(KEY_LYRICS_ONLINE_NETEASE, false)
    )
    val lyricsOnlineNetease: StateFlow<Boolean> = _lyricsOnlineNetease.asStateFlow()

    private val _oledModeEnabled = MutableStateFlow(
        prefs.getBoolean(KEY_OLED_MODE, false)
    )
    val oledModeEnabled: StateFlow<Boolean> = _oledModeEnabled.asStateFlow()

    private val _playlistOledModeEnabled = MutableStateFlow(
        prefs.getBoolean(KEY_PLAYLIST_OLED_MODE, false)
    )
    val playlistOledModeEnabled: StateFlow<Boolean> = _playlistOledModeEnabled.asStateFlow()

    private val _playerBlurEnabled = MutableStateFlow(
        prefs.getBoolean(KEY_PLAYER_BLUR, true)
    )
    val playerBlurEnabled: StateFlow<Boolean> = _playerBlurEnabled.asStateFlow()

    private val _playerBackdropDarkness = MutableStateFlow(
        prefs.getFloat(KEY_PLAYER_BACKDROP_DARKNESS, 1.0f).coerceIn(0f, 2.5f)
    )
    val playerBackdropDarkness: StateFlow<Float> = _playerBackdropDarkness.asStateFlow()

    private val _playerBlurIntensity = MutableStateFlow(
        prefs.getFloat(KEY_PLAYER_BLUR_INTENSITY, 0.67f).coerceIn(0f, 1f)
    )
    val playerBlurIntensity: StateFlow<Float> = _playerBlurIntensity.asStateFlow()

    val detectedIsTablet: Boolean = detectAndPersistTabletOnce(appContext)

    private val _layoutMode = MutableStateFlow(
        if (!prefs.contains(KEY_LAYOUT_MODE)) {
            val initial = if (detectedIsTablet) LayoutMode.TABLET else LayoutMode.PHONE
            prefs.edit().putString(KEY_LAYOUT_MODE, initial.key).apply()
            initial
        } else {
            LayoutMode.fromKey(prefs.getString(KEY_LAYOUT_MODE, null))
        }
    )
    val layoutMode: StateFlow<LayoutMode> = _layoutMode.asStateFlow()

    private fun detectAndPersistTabletOnce(appContext: Context): Boolean {
        if (prefs.contains(KEY_DETECTED_IS_TABLET)) {
            return prefs.getBoolean(KEY_DETECTED_IS_TABLET, false)
        }
        val cfg = appContext.resources.configuration
        val dm = appContext.resources.displayMetrics
        val diagonalInches = if (dm.xdpi > 0f && dm.ydpi > 0f) {
            val wIn = dm.widthPixels / dm.xdpi
            val hIn = dm.heightPixels / dm.ydpi
            kotlin.math.sqrt((wIn * wIn + hIn * hIn).toDouble())
        } else {
            0.0
        }
        val isTablet = cfg.smallestScreenWidthDp >= 600 || diagonalInches >= 7.0
        prefs.edit().putBoolean(KEY_DETECTED_IS_TABLET, isTablet).apply()
        return isTablet
    }

    private val _screenBlurEnabled = MutableStateFlow(
        prefs.getBoolean(KEY_SCREEN_BLUR_ENABLED, false)
    )
    val screenBlurEnabled: StateFlow<Boolean> = _screenBlurEnabled.asStateFlow()

    private val _screenBlurStyle = MutableStateFlow(
        ScreenBlurStyle.fromKey(prefs.getString(KEY_SCREEN_BLUR_STYLE, null))
    )
    val screenBlurStyle: StateFlow<ScreenBlurStyle> = _screenBlurStyle.asStateFlow()

    private val _artworkCornerRadiusDp = MutableStateFlow(
        prefs.getFloat(KEY_ARTWORK_CORNER_RADIUS, 16f)
    )
    val artworkCornerRadiusDp: StateFlow<Float> = _artworkCornerRadiusDp.asStateFlow()

    private val _lyricsFontOption = MutableStateFlow(
        LyricsFontOption.fromId(prefs.getString(KEY_LYRICS_FONT, null))
    )
    val lyricsFontOption: StateFlow<LyricsFontOption> = _lyricsFontOption.asStateFlow()

    private val _lyricsFontSizeSp = MutableStateFlow(
        prefs.getFloat(KEY_LYRICS_FONT_SIZE, 27f).coerceIn(14f, 36f)
    )
    val lyricsFontSizeSp: StateFlow<Float> = _lyricsFontSizeSp.asStateFlow()

    private val _lyricsAlignment = MutableStateFlow(
        LyricsAlignmentOption.fromId(prefs.getString(KEY_LYRICS_ALIGNMENT, null))
    )
    val lyricsAlignment: StateFlow<LyricsAlignmentOption> = _lyricsAlignment.asStateFlow()

    fun setFontOption(option: PulseFontOption) {
        if (_fontOption.value == option) return
        _fontOption.value = option
        prefs.edit().putString(KEY_FONT_OPTION, option.id).apply()
    }

    fun setLanguage(lang: AppLanguage) {
        if (_language.value == lang) return
        _language.value = lang
        prefs.edit().putString(KEY_LANGUAGE, lang.code).apply()
    }

    fun setKeepScreenOnPlayer(enabled: Boolean) {
        if (_keepScreenOnPlayer.value == enabled) return
        _keepScreenOnPlayer.value = enabled
        prefs.edit().putBoolean(KEY_KEEP_SCREEN_ON_PLAYER, enabled).apply()
    }

    fun setKeepScreenOnLyrics(enabled: Boolean) {
        if (_keepScreenOnLyrics.value == enabled) return
        _keepScreenOnLyrics.value = enabled
        prefs.edit().putBoolean(KEY_KEEP_SCREEN_ON_LYRICS, enabled).apply()
    }

    fun setStopOnTaskRemoved(enabled: Boolean) {
        if (_stopOnTaskRemoved.value == enabled) return
        _stopOnTaskRemoved.value = enabled
        prefs.edit().putBoolean(KEY_STOP_ON_TASK_REMOVED, enabled).apply()
    }

    fun setPowerSavingMode(enabled: Boolean) {
        if (_powerSavingMode.value == enabled) return
        _powerSavingMode.value = enabled
        prefs.edit().putBoolean(KEY_POWER_SAVING_MODE, enabled).apply()
    }

    fun setDeepBufferBackground(enabled: Boolean) {
        if (_deepBufferBackground.value == enabled) return
        _deepBufferBackground.value = enabled
        prefs.edit().putBoolean(KEY_DEEP_BUFFER_BACKGROUND, enabled).apply()
    }

    fun setCustomHomeTitle(title: String) {
        val cleaned = title.take(32)
        if (_customHomeTitle.value == cleaned) return
        _customHomeTitle.value = cleaned
        prefs.edit().putString(KEY_CUSTOM_HOME_TITLE, cleaned).apply()
    }

    fun setLyricsOnlineLrclib(enabled: Boolean) {
        if (_lyricsOnlineLrclib.value == enabled) return
        _lyricsOnlineLrclib.value = enabled
        prefs.edit().putBoolean(KEY_LYRICS_ONLINE_LRCLIB, enabled).apply()
    }

    fun setLyricsOnlineNetease(enabled: Boolean) {
        if (_lyricsOnlineNetease.value == enabled) return
        _lyricsOnlineNetease.value = enabled
        prefs.edit().putBoolean(KEY_LYRICS_ONLINE_NETEASE, enabled).apply()
    }

    fun setOledModeEnabled(enabled: Boolean) {
        if (_oledModeEnabled.value == enabled) return
        _oledModeEnabled.value = enabled
        prefs.edit().putBoolean(KEY_OLED_MODE, enabled).apply()
    }

    fun setPlaylistOledModeEnabled(enabled: Boolean) {
        if (_playlistOledModeEnabled.value == enabled) return
        _playlistOledModeEnabled.value = enabled
        prefs.edit().putBoolean(KEY_PLAYLIST_OLED_MODE, enabled).apply()
    }

    fun setPlayerBlurEnabled(enabled: Boolean) {
        if (_playerBlurEnabled.value == enabled) return
        _playerBlurEnabled.value = enabled
        prefs.edit().putBoolean(KEY_PLAYER_BLUR, enabled).apply()
    }

    fun setPlayerBackdropDarkness(darkness: Float) {
        val clamped = darkness.coerceIn(0f, 2.5f)
        if (_playerBackdropDarkness.value == clamped) return
        _playerBackdropDarkness.value = clamped
        prefs.edit().putFloat(KEY_PLAYER_BACKDROP_DARKNESS, clamped).apply()
    }

    fun setPlayerBlurIntensity(intensity: Float) {
        val clamped = intensity.coerceIn(0f, 1f)
        if (_playerBlurIntensity.value == clamped) return
        _playerBlurIntensity.value = clamped
        prefs.edit().putFloat(KEY_PLAYER_BLUR_INTENSITY, clamped).apply()
    }

    fun setLayoutMode(mode: LayoutMode) {
        if (_layoutMode.value == mode) return
        _layoutMode.value = mode
        prefs.edit().putString(KEY_LAYOUT_MODE, mode.key).apply()
    }

    fun setScreenBlurEnabled(enabled: Boolean) {
        if (_screenBlurEnabled.value == enabled) return
        _screenBlurEnabled.value = enabled
        prefs.edit().putBoolean(KEY_SCREEN_BLUR_ENABLED, enabled).apply()
    }

    fun setScreenBlurStyle(style: ScreenBlurStyle) {
        if (_screenBlurStyle.value == style) return
        _screenBlurStyle.value = style
        prefs.edit().putString(KEY_SCREEN_BLUR_STYLE, style.key).apply()
    }

    fun setArtworkCornerRadiusDp(radiusDp: Float) {
        val clamped = if (radiusDp <= 0.5f) 0f else 16f
        if (_artworkCornerRadiusDp.value == clamped) return
        _artworkCornerRadiusDp.value = clamped
        prefs.edit().putFloat(KEY_ARTWORK_CORNER_RADIUS, clamped).apply()
    }

    fun setLyricsFontOption(option: LyricsFontOption) {
        if (_lyricsFontOption.value == option) return
        _lyricsFontOption.value = option
        prefs.edit().putString(KEY_LYRICS_FONT, option.id).apply()
    }

    fun setLyricsFontSizeSp(sizeSp: Float) {
        val clamped = sizeSp.coerceIn(14f, 36f)
        if (_lyricsFontSizeSp.value == clamped) return
        _lyricsFontSizeSp.value = clamped
        prefs.edit().putFloat(KEY_LYRICS_FONT_SIZE, clamped).apply()
    }

    fun setLyricsAlignment(alignment: LyricsAlignmentOption) {
        if (_lyricsAlignment.value == alignment) return
        _lyricsAlignment.value = alignment
        prefs.edit().putString(KEY_LYRICS_ALIGNMENT, alignment.id).apply()
    }

    private companion object {
        const val PREFS_NAME = "pulsedsp_ui_prefs"
        const val KEY_FONT_OPTION = "app_font_option"
        const val KEY_LANGUAGE = "app_language"
        const val KEY_KEEP_SCREEN_ON_PLAYER = "keep_screen_on_player"
        const val KEY_KEEP_SCREEN_ON_LYRICS = "keep_screen_on_lyrics"
        const val KEY_STOP_ON_TASK_REMOVED = "stop_on_task_removed_enabled"
        const val KEY_POWER_SAVING_MODE = "power_saving_mode_enabled"
        const val KEY_DEEP_BUFFER_BACKGROUND = "deep_buffer_background_enabled"
        const val KEY_CUSTOM_HOME_TITLE = "custom_home_title"
        const val KEY_LYRICS_ONLINE_LRCLIB = "lyrics_online_lrclib_enabled"
        const val KEY_LYRICS_ONLINE_NETEASE = "lyrics_online_netease_enabled"
        const val KEY_OLED_MODE = "oled_mode_enabled"
        const val KEY_PLAYLIST_OLED_MODE = "playlist_oled_mode_enabled"
        const val KEY_PLAYER_BLUR = "player_blur_enabled"
        const val KEY_PLAYER_BACKDROP_DARKNESS = "player_backdrop_darkness"
        const val KEY_PLAYER_BLUR_INTENSITY = "player_blur_intensity"
        const val KEY_LAYOUT_MODE = "layout_mode"
        const val KEY_DETECTED_IS_TABLET = "detected_is_tablet_v1"
        const val KEY_SCREEN_BLUR_ENABLED = "screen_blur_enabled"
        const val KEY_SCREEN_BLUR_STYLE = "screen_blur_style"
        const val KEY_ARTWORK_CORNER_RADIUS = "artwork_corner_radius_dp"
        const val KEY_LYRICS_FONT = "lyrics_font_family"
        const val KEY_LYRICS_FONT_SIZE = "lyrics_font_size_sp"
        const val KEY_LYRICS_ALIGNMENT = "lyrics_alignment"
    }
}
