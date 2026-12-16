@file:OptIn(ExperimentalTextApi::class)

package dev.shelt33r.pulsedsp.ui.theme

import android.content.Context
import android.graphics.Typeface as AndroidTypeface
import android.graphics.fonts.Font as NativeFont
import android.graphics.fonts.FontFamily as NativeFontFamily
import android.graphics.fonts.FontStyle as NativeFontStyle
import android.os.Build
import androidx.annotation.FontRes
import androidx.annotation.RequiresApi
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.AndroidFont
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.shelt33r.pulsedsp.R
import java.util.concurrent.ConcurrentHashMap

private fun variableFontFamily(@FontRes resId: Int): FontFamily = FontFamily(
    Font(
        resId = resId,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(400))
    ),
    Font(
        resId = resId,
        weight = FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500))
    ),
    Font(
        resId = resId,
        weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600))
    ),
    Font(
        resId = resId,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700))
    ),
    Font(
        resId = resId,
        weight = FontWeight.ExtraBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(800))
    )
)

/** Open-source variable UI font families (SIL OFL) with explicit wght axis settings. */
val OnestFontFamily: FontFamily = variableFontFamily(R.font.onest_variable)
val NunitoFontFamily: FontFamily = variableFontFamily(R.font.nunito_variable)
val GoogleSansFlexFontFamily: FontFamily = FontFamily(
    Font(resId = R.font.google_sans_flex_regular, weight = FontWeight.Normal),
    Font(resId = R.font.google_sans_flex_medium, weight = FontWeight.Medium),
    Font(resId = R.font.google_sans_flex_semibold, weight = FontWeight.SemiBold),
    Font(resId = R.font.google_sans_flex_bold, weight = FontWeight.Bold),
    Font(resId = R.font.google_sans_flex_extrabold, weight = FontWeight.ExtraBold)
)
val InterFontFamily: FontFamily = FontFamily(
    Font(resId = R.font.inter_regular, weight = FontWeight.Normal),
    Font(resId = R.font.inter_medium, weight = FontWeight.Medium),
    Font(resId = R.font.inter_semibold, weight = FontWeight.SemiBold),
    Font(resId = R.font.inter_bold, weight = FontWeight.Bold),
    Font(resId = R.font.inter_extrabold, weight = FontWeight.ExtraBold)
)

/**
 * Composite font family: Quicksand (from Lune) for Latin & digits,
 * falling back to Nunito for Cyrillic and missing glyphs on API 29+.
 */
val NunitoQuicksandFontFamily: FontFamily = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
    FontFamily(
        CompositeQuicksandNunitoFont(
            quicksandResId = R.font.quicksand_regular,
            weight = FontWeight.Normal,
            nunitoWeight = 400
        ),
        CompositeQuicksandNunitoFont(
            quicksandResId = R.font.quicksand_regular,
            weight = FontWeight.Medium,
            nunitoWeight = 400
        ),
        CompositeQuicksandNunitoFont(
            quicksandResId = R.font.quicksand_bold,
            weight = FontWeight.SemiBold,
            nunitoWeight = 700
        ),
        CompositeQuicksandNunitoFont(
            quicksandResId = R.font.quicksand_bold,
            weight = FontWeight.Bold,
            nunitoWeight = 700
        ),
        CompositeQuicksandNunitoFont(
            quicksandResId = R.font.quicksand_bold,
            weight = FontWeight.ExtraBold,
            nunitoWeight = 700
        )
    )
} else {
    FontFamily(
        Font(R.font.quicksand_regular, FontWeight.Normal),
        Font(R.font.quicksand_regular, FontWeight.Medium),
        Font(R.font.quicksand_bold, FontWeight.SemiBold),
        Font(R.font.quicksand_bold, FontWeight.Bold)
    )
}

@RequiresApi(Build.VERSION_CODES.Q)
private class CompositeQuicksandNunitoFont(
    @FontRes val quicksandResId: Int,
    override val weight: FontWeight,
    val nunitoWeight: Int
) : AndroidFont(
    loadingStrategy = FontLoadingStrategy.Blocking,
    typefaceLoader = CompositeTypefaceLoader,
    variationSettings = FontVariation.Settings()
) {
    override val style: FontStyle = FontStyle.Normal

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CompositeQuicksandNunitoFont) return false
        return quicksandResId == other.quicksandResId &&
            weight == other.weight &&
            nunitoWeight == other.nunitoWeight
    }

    override fun hashCode(): Int {
        var result = quicksandResId
        result = 31 * result + weight.hashCode()
        result = 31 * result + nunitoWeight
        return result
    }
}

@RequiresApi(Build.VERSION_CODES.Q)
private object CompositeTypefaceLoader : AndroidFont.TypefaceLoader {

    private val cache = ConcurrentHashMap<String, AndroidTypeface>()

    override fun loadBlocking(context: Context, font: AndroidFont): AndroidTypeface? {
        val f = font as? CompositeQuicksandNunitoFont ?: return null
        val key = "${f.quicksandResId}_${f.weight.weight}_${f.nunitoWeight}"
        cache[key]?.let { return it }

        return try {
            val res = context.resources
            val primaryFont = NativeFont.Builder(res, f.quicksandResId)
                .setWeight(f.weight.weight)
                .setSlant(NativeFontStyle.FONT_SLANT_UPRIGHT)
                .build()
            val primaryFamily = NativeFontFamily.Builder(primaryFont).build()

            val fallbackFont = NativeFont.Builder(res, R.font.nunito_variable)
                .setFontVariationSettings("'wght' ${f.nunitoWeight}")
                .setWeight(f.weight.weight)
                .setSlant(NativeFontStyle.FONT_SLANT_UPRIGHT)
                .build()
            val fallbackFamily = NativeFontFamily.Builder(fallbackFont).build()

            val typeface = AndroidTypeface.CustomFallbackBuilder(primaryFamily)
                .addCustomFallback(fallbackFamily)
                .setStyle(NativeFontStyle(f.weight.weight, NativeFontStyle.FONT_SLANT_UPRIGHT))
                .build()
            cache.putIfAbsent(key, typeface) ?: typeface
        } catch (_: Throwable) {
            null
        }
    }

    override suspend fun awaitLoad(context: Context, font: AndroidFont): AndroidTypeface? =
        loadBlocking(context, font)
}

fun PulseFontOption.toFontFamily(): FontFamily = when (this) {
    PulseFontOption.ONEST -> OnestFontFamily
    PulseFontOption.NUNITO -> NunitoFontFamily
    PulseFontOption.NUNITO_QUICKSAND -> NunitoQuicksandFontFamily
    PulseFontOption.GOOGLE_SANS_FLEX -> GoogleSansFlexFontFamily
    PulseFontOption.INTER -> InterFontFamily
    PulseFontOption.SYSTEM -> FontFamily.Default
}

@Composable
fun LyricsFontOption.toFontFamily(): FontFamily = when (this) {
    LyricsFontOption.DEFAULT -> LocalPulseFontFamily.current
    LyricsFontOption.ROUNDED -> NunitoFontFamily
    LyricsFontOption.SERIF -> FontFamily.Serif
    LyricsFontOption.MONOSPACED -> FontFamily.Monospace
}

val LocalPulseFontFamily = staticCompositionLocalOf<FontFamily> { NunitoQuicksandFontFamily }

@Suppress("DEPRECATION")
val PulsePlatformStyle = PlatformTextStyle(includeFontPadding = false)

val PulseBaseTextStyle: TextStyle
    @Composable
    get() = TextStyle(
        fontFamily = LocalPulseFontFamily.current,
        platformStyle = PulsePlatformStyle
    )

/**
 * Material 3 typography scale adapted from Lune's Type.kt.
 */
fun createPulseTypography(fontFamily: FontFamily): Typography {
    return Typography(
        displayLarge = TextStyle(
            fontFamily = fontFamily,
            platformStyle = PulsePlatformStyle,
            fontWeight = FontWeight.Normal,
            fontSize = 57.sp,
            lineHeight = 64.sp,
            letterSpacing = (-0.25).sp
        ),
        displayMedium = TextStyle(
            fontFamily = fontFamily,
            platformStyle = PulsePlatformStyle,
            fontWeight = FontWeight.Normal,
            fontSize = 45.sp,
            lineHeight = 52.sp,
            letterSpacing = 0.sp
        ),
        displaySmall = TextStyle(
            fontFamily = fontFamily,
            platformStyle = PulsePlatformStyle,
            fontWeight = FontWeight.Normal,
            fontSize = 36.sp,
            lineHeight = 44.sp,
            letterSpacing = 0.sp
        ),
        headlineLarge = TextStyle(
            fontFamily = fontFamily,
            platformStyle = PulsePlatformStyle,
            fontWeight = FontWeight.Normal,
            fontSize = 32.sp,
            lineHeight = 40.sp,
            letterSpacing = 0.sp
        ),
        headlineMedium = TextStyle(
            fontFamily = fontFamily,
            platformStyle = PulsePlatformStyle,
            fontWeight = FontWeight.Normal,
            fontSize = 28.sp,
            lineHeight = 36.sp,
            letterSpacing = 0.sp
        ),
        headlineSmall = TextStyle(
            fontFamily = fontFamily,
            platformStyle = PulsePlatformStyle,
            fontWeight = FontWeight.Normal,
            fontSize = 24.sp,
            lineHeight = 32.sp,
            letterSpacing = 0.sp
        ),
        titleLarge = TextStyle(
            fontFamily = fontFamily,
            platformStyle = PulsePlatformStyle,
            fontWeight = FontWeight.Normal,
            fontSize = 22.sp,
            lineHeight = 28.sp,
            letterSpacing = 0.sp
        ),
        titleMedium = TextStyle(
            fontFamily = fontFamily,
            platformStyle = PulsePlatformStyle,
            fontWeight = FontWeight.Medium,
            fontSize = 16.sp,
            lineHeight = 24.sp,
            letterSpacing = 0.15.sp
        ),
        titleSmall = TextStyle(
            fontFamily = fontFamily,
            platformStyle = PulsePlatformStyle,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            letterSpacing = 0.1.sp
        ),
        bodyLarge = TextStyle(
            fontFamily = fontFamily,
            platformStyle = PulsePlatformStyle,
            fontWeight = FontWeight.Normal,
            fontSize = 16.sp,
            lineHeight = 24.sp,
            letterSpacing = 0.5.sp
        ),
        bodyMedium = TextStyle(
            fontFamily = fontFamily,
            platformStyle = PulsePlatformStyle,
            fontWeight = FontWeight.Normal,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            letterSpacing = 0.25.sp
        ),
        bodySmall = TextStyle(
            fontFamily = fontFamily,
            platformStyle = PulsePlatformStyle,
            fontWeight = FontWeight.Normal,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.4.sp
        ),
        labelLarge = TextStyle(
            fontFamily = fontFamily,
            platformStyle = PulsePlatformStyle,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            letterSpacing = 0.1.sp
        ),
        labelMedium = TextStyle(
            fontFamily = fontFamily,
            platformStyle = PulsePlatformStyle,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.5.sp
        ),
        labelSmall = TextStyle(
            fontFamily = fontFamily,
            platformStyle = PulsePlatformStyle,
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.5.sp
        )
    )
}
