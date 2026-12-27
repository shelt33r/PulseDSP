package dev.shelt33r.pulsedsp.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

val LocalOledMode = staticCompositionLocalOf { false }
val LocalScreenBackdropActive = staticCompositionLocalOf { false }

object PulseTheme {
    val Accent = Color(0xFFE91E5A)
    val OledBorderColor = Color.White.copy(alpha = 0.08f)

    val Background: Color
        @Composable
        get() = if (LocalOledMode.current) Color.Black else Color(0xFF0D0D0F)

    val SheetBackground: Color
        @Composable
        get() = if (LocalOledMode.current) Color.Black else Color(0xFF121214)

    val PlayerBackground: Color
        @Composable
        get() = if (LocalOledMode.current) Color.Black else Color(0xFF101014)

    val CardSurface: Color
        @Composable
        get() = if (LocalOledMode.current) Color.Black else Color(0xFF1C1C20)

    val SettingsCardSurface: Color
        @Composable
        get() = if (LocalOledMode.current) Color.Black else Color(0xFF1E1E22)

    val ElevatedSurface: Color
        @Composable
        get() = if (LocalOledMode.current) Color(0xFF121214) else Color(0xFF242429)

    val PillBackground = Color.White.copy(alpha = 0.12f)
    val SecondaryText = Color.White.copy(alpha = 0.65f)
    val TertiaryText = Color.White.copy(alpha = 0.45f)
    val DividerColor = Color.White.copy(alpha = 0.08f)

    val ListTitleStyle: TextStyle
        @Composable
        get() = TextStyle(
            fontFamily = LocalPulseFontFamily.current,
            platformStyle = PulsePlatformStyle,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )

    val ListSubtitleStyle: TextStyle
        @Composable
        get() = TextStyle(
            fontFamily = LocalPulseFontFamily.current,
            platformStyle = PulsePlatformStyle,
            fontSize = 14.sp,
            fontWeight = FontWeight.Normal,
            color = SecondaryText
        )

    val PlayerTitleStyle: TextStyle
        @Composable
        get() = TextStyle(
            fontFamily = LocalPulseFontFamily.current,
            platformStyle = PulsePlatformStyle,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )

    val PlayerSubtitleStyle: TextStyle
        @Composable
        get() = TextStyle(
            fontFamily = LocalPulseFontFamily.current,
            platformStyle = PulsePlatformStyle,
            fontSize = 16.sp,
            fontWeight = FontWeight.Normal,
            color = SecondaryText
        )

    val TechMonoStyle: TextStyle
        @Composable
        get() = TextStyle(
            fontFamily = LocalPulseFontFamily.current,
            platformStyle = PulsePlatformStyle,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            fontFeatureSettings = "tnum"
        )
}

@Composable
fun Modifier.oledCardBorder(cornerRadius: Dp = 16.dp): Modifier =
    if (LocalOledMode.current) {
        this.border(0.75.dp, PulseTheme.OledBorderColor, RoundedCornerShape(cornerRadius))
    } else {
        this
    }

@Composable
fun PulseDSPTheme(
    fontOption: PulseFontOption = PulseFontOption.NUNITO_QUICKSAND,
    language: AppLanguage = AppLanguage.RU,
    oledMode: Boolean = false,
    content: @Composable () -> Unit
) {
    val fontFamily = remember(fontOption) { fontOption.toFontFamily() }
    val typography = remember(fontFamily) { createPulseTypography(fontFamily) }
    val strings = remember(language) { pulseStrings(language) }
    val baseStyle = remember(fontFamily, fontOption) {
        TextStyle(
            fontFamily = fontFamily,
            platformStyle = PulsePlatformStyle,
            letterSpacing = if (fontOption == PulseFontOption.INTER) (-0.25).sp else 0.sp
        )
    }

    val colors = darkColorScheme(
        primary = PulseTheme.Accent,
        background = if (oledMode) Color.Black else Color(0xFF0D0D0F),
        surface = if (oledMode) Color.Black else Color(0xFF1C1C20),
        onPrimary = Color.White,
        onBackground = Color.White,
        onSurface = Color.White
    )
    CompositionLocalProvider(
        LocalPulseFontFamily provides fontFamily,
        LocalAppLanguage provides language,
        LocalStrings provides strings,
        LocalOledMode provides oledMode
    ) {
        MaterialTheme(
            colorScheme = colors,
            typography = typography
        ) {
            CompositionLocalProvider(
                LocalTextStyle provides LocalTextStyle.current.merge(baseStyle)
            ) {
                content()
            }
        }
    }
}

/**
 * Custom DSP rotary knob icon matching the iOS bottom-bar icon.
 */
@Composable
fun DSPKnobIcon(
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    color: Color = Color.White
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val cx = w * 0.5f
        val cy = h * 0.56f
        val r = minOf(w, h) * 0.25f

        drawCircle(
            color = color,
            radius = r,
            center = Offset(cx, cy),
            style = Stroke(width = 1.7.dp.toPx())
        )

        drawLine(
            color = color,
            start = Offset(cx, cy),
            end = Offset(cx, cy - r * 0.78f),
            strokeWidth = 1.7.dp.toPx(),
            cap = StrokeCap.Round
        )

        val angles = doubleArrayOf(-145.0, -112.0, -90.0, -68.0, -35.0)
        val tickRadius = minOf(w, h) * 0.42f
        val dotRadius = 1.15.dp.toPx()
        for (deg in angles) {
            val rad = Math.toRadians(deg)
            val tx = cx + (cos(rad) * tickRadius).toFloat()
            val ty = cy + (sin(rad) * tickRadius).toFloat()
            drawOval(
                color = color,
                topLeft = Offset(tx - dotRadius, ty - dotRadius),
                size = Size(dotRadius * 2f, dotRadius * 2f)
            )
        }
    }
}
