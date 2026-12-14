package dev.shelt33r.pulsedsp.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import dev.shelt33r.pulsedsp.R

/** Inter (SIL OFL) — closest open analogue of iOS SF Pro. */
val PulseFontFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold)
)

@Suppress("DEPRECATION")
val PulsePlatformStyle = PlatformTextStyle(includeFontPadding = false)

val PulseBaseTextStyle: TextStyle = TextStyle(
    fontFamily = PulseFontFamily,
    platformStyle = PulsePlatformStyle
)

private fun base(): TextStyle = PulseBaseTextStyle

private val Default = Typography()

val PulseTypography = Typography(
    displayLarge = Default.displayLarge.merge(base()),
    displayMedium = Default.displayMedium.merge(base()),
    displaySmall = Default.displaySmall.merge(base()),
    headlineLarge = Default.headlineLarge.merge(base()),
    headlineMedium = Default.headlineMedium.merge(base()),
    headlineSmall = Default.headlineSmall.merge(base()),
    titleLarge = Default.titleLarge.merge(base()),
    titleMedium = Default.titleMedium.merge(base()),
    titleSmall = Default.titleSmall.merge(base()),
    bodyLarge = Default.bodyLarge.merge(base()),
    bodyMedium = Default.bodyMedium.merge(base()),
    bodySmall = Default.bodySmall.merge(base()),
    labelLarge = Default.labelLarge.merge(base()),
    labelMedium = Default.labelMedium.merge(base()),
    labelSmall = Default.labelSmall.merge(base())
)
