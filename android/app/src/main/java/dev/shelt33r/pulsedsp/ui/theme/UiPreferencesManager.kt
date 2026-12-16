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
        fun fromCode(code: String?): AppLanguage =
            entries.firstOrNull { it.code == code } ?: RU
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

/**
 * Stores UI appearance & behavior preferences such as font, language,
 * custom Home header title, and Keep-Screen-On flags.
 */
class UiPreferencesManager(context: Context) {

    private val prefs = context.applicationContext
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

    private val _powerSavingMode = MutableStateFlow(
        prefs.getBoolean(KEY_POWER_SAVING_MODE, false)
    )
    val powerSavingMode: StateFlow<Boolean> = _powerSavingMode.asStateFlow()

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

    private val _lyricsOnlineKugou = MutableStateFlow(
        prefs.getBoolean(KEY_LYRICS_ONLINE_KUGOU, false)
    )
    val lyricsOnlineKugou: StateFlow<Boolean> = _lyricsOnlineKugou.asStateFlow()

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

    fun setPowerSavingMode(enabled: Boolean) {
        if (_powerSavingMode.value == enabled) return
        _powerSavingMode.value = enabled
        prefs.edit().putBoolean(KEY_POWER_SAVING_MODE, enabled).apply()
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

    fun setLyricsOnlineKugou(enabled: Boolean) {
        if (_lyricsOnlineKugou.value == enabled) return
        _lyricsOnlineKugou.value = enabled
        prefs.edit().putBoolean(KEY_LYRICS_ONLINE_KUGOU, enabled).apply()
    }

    private companion object {
        const val PREFS_NAME = "pulsedsp_ui_prefs"
        const val KEY_FONT_OPTION = "app_font_option"
        const val KEY_LANGUAGE = "app_language"
        const val KEY_KEEP_SCREEN_ON_PLAYER = "keep_screen_on_player"
        const val KEY_KEEP_SCREEN_ON_LYRICS = "keep_screen_on_lyrics"
        const val KEY_POWER_SAVING_MODE = "power_saving_mode_enabled"
        const val KEY_CUSTOM_HOME_TITLE = "custom_home_title"
        const val KEY_LYRICS_ONLINE_LRCLIB = "lyrics_online_lrclib_enabled"
        const val KEY_LYRICS_ONLINE_NETEASE = "lyrics_online_netease_enabled"
        const val KEY_LYRICS_ONLINE_KUGOU = "lyrics_online_kugou_enabled"
    }
}
