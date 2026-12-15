package dev.shelt33r.pulsedsp.ui.theme

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class PulseFontOption(
    val id: String,
    val title: String,
    val subtitle: String
) {
    RUBIK(
        id = "rubik",
        title = "Rubik",
        subtitle = "Геометричный со скруглёнными углами и родной кириллицей"
    ),
    ONEST(
        id = "onest",
        title = "Onest",
        subtitle = "Сбалансированный современный UI-гротеск под русский и латиницу"
    ),
    GOLOS_TEXT(
        id = "golos_text",
        title = "Golos Text",
        subtitle = "Чёткий интерфейс-гротеск для русского языка (Paratype)"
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
    SYSTEM(
        id = "system",
        title = "Системный",
        subtitle = "Шрифт устройства по умолчанию"
    );

    companion object {
        fun fromId(id: String?): PulseFontOption =
            entries.firstOrNull { it.id == id } ?: NUNITO
    }
}

/**
 * Stores UI appearance preferences such as the active app font family.
 */
class UiPreferencesManager(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _fontOption = MutableStateFlow(
        PulseFontOption.fromId(prefs.getString(KEY_FONT_OPTION, null))
    )
    val fontOption: StateFlow<PulseFontOption> = _fontOption.asStateFlow()

    fun setFontOption(option: PulseFontOption) {
        if (_fontOption.value == option) return
        _fontOption.value = option
        prefs.edit().putString(KEY_FONT_OPTION, option.id).apply()
    }

    private companion object {
        const val PREFS_NAME = "pulsedsp_ui_prefs"
        const val KEY_FONT_OPTION = "app_font_option"
    }
}
