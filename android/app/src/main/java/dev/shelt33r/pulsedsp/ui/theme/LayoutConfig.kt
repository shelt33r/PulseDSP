package dev.shelt33r.pulsedsp.ui.theme

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration

@Immutable
data class PulseLayoutConfig(
    val isTabletLayout: Boolean = false,
    val isLandscape: Boolean = false,
    val isTwoPane: Boolean = false
)

val LocalLayoutConfig = staticCompositionLocalOf { PulseLayoutConfig() }

@Composable
fun rememberPulseLayoutConfig(
    layoutMode: LayoutMode,
    detectedIsTablet: Boolean = false
): PulseLayoutConfig {
    val configuration = LocalConfiguration.current
    val screenWidthDp = configuration.screenWidthDp
    val screenHeightDp = configuration.screenHeightDp
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
        screenWidthDp > screenHeightDp
    val isTabletLayout = when (layoutMode) {
        LayoutMode.TABLET -> true
        LayoutMode.PHONE -> false
        LayoutMode.AUTO -> detectedIsTablet
    }
    val isTwoPane = isTabletLayout || isLandscape
    return remember(isTabletLayout, isLandscape, isTwoPane) {
        PulseLayoutConfig(
            isTabletLayout = isTabletLayout,
            isLandscape = isLandscape,
            isTwoPane = isTwoPane
        )
    }
}
