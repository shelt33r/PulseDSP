package dev.shelt33r.pulsedsp.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.platform.LocalContext
import dev.shelt33r.pulsedsp.audio.AudioBackendOption
import dev.shelt33r.pulsedsp.audio.ReplayGainMode
import dev.shelt33r.pulsedsp.audio.BuiltInCompressorPreset
import dev.shelt33r.pulsedsp.audio.DSPSettings
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FontDownload
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ScreenLockPortrait
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shelt33r.pulsedsp.BuildConfig
import dev.shelt33r.pulsedsp.audio.PlaybackController
import dev.shelt33r.pulsedsp.library.LibraryManager
import dev.shelt33r.pulsedsp.lyrics.LyricsManager
import dev.shelt33r.pulsedsp.ui.theme.AppLanguage
import dev.shelt33r.pulsedsp.ui.theme.ArtworkCornerOption
import dev.shelt33r.pulsedsp.ui.theme.LocalAppLanguage
import dev.shelt33r.pulsedsp.ui.theme.LocalStrings
import dev.shelt33r.pulsedsp.ui.theme.LyricsAlignmentOption
import dev.shelt33r.pulsedsp.ui.theme.LyricsFontOption
import dev.shelt33r.pulsedsp.ui.theme.PulseFontOption
import dev.shelt33r.pulsedsp.ui.theme.PulseTheme
import dev.shelt33r.pulsedsp.ui.theme.ScreenBlurStyle
import dev.shelt33r.pulsedsp.ui.theme.UiPreferencesManager
import dev.shelt33r.pulsedsp.ui.theme.localizedSubtitle
import dev.shelt33r.pulsedsp.ui.theme.localizedTitle
import dev.shelt33r.pulsedsp.ui.theme.LayoutMode
import dev.shelt33r.pulsedsp.ui.theme.oledCardBorder
import dev.shelt33r.pulsedsp.ui.theme.toFontFamily
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    library: LibraryManager,
    playback: PlaybackController,
    lyricsManager: LyricsManager,
    uiPreferences: UiPreferencesManager,
    onOpenFolderPicker: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val folders by library.folders.collectAsStateWithLifecycle()
    val tracks by library.tracks.collectAsStateWithLifecycle()
    val diag by playback.diagnostics.collectAsStateWithLifecycle()
    val dsp by playback.dspSettings.collectAsStateWithLifecycle()
    val rgIsScanning by playback.replayGainManager.isScanning.collectAsStateWithLifecycle()
    val rgProgress by playback.replayGainManager.scanProgress.collectAsStateWithLifecycle()
    val rgScannedCount by playback.replayGainManager.scannedCount.collectAsStateWithLifecycle()
    val rgRecords by playback.replayGainManager.records.collectAsStateWithLifecycle()
    var showClearRgConfirm by remember { mutableStateOf(false) }

    val selectedFont by uiPreferences.fontOption.collectAsStateWithLifecycle()
    val language by uiPreferences.language.collectAsStateWithLifecycle()
    val keepScreenOnPlayer by uiPreferences.keepScreenOnPlayer.collectAsStateWithLifecycle()
    val keepScreenOnLyrics by uiPreferences.keepScreenOnLyrics.collectAsStateWithLifecycle()
    val stopOnTaskRemoved by uiPreferences.stopOnTaskRemoved.collectAsStateWithLifecycle()
    val powerSavingMode by uiPreferences.powerSavingMode.collectAsStateWithLifecycle()
    val deepBufferBackground by uiPreferences.deepBufferBackground.collectAsStateWithLifecycle()
    val customHomeTitle by uiPreferences.customHomeTitle.collectAsStateWithLifecycle()
    val lyricsOnlineLrclib by uiPreferences.lyricsOnlineLrclib.collectAsStateWithLifecycle()
    val lyricsOnlineNetease by uiPreferences.lyricsOnlineNetease.collectAsStateWithLifecycle()
    val oledMode by uiPreferences.oledModeEnabled.collectAsStateWithLifecycle()
    val playlistOledMode by uiPreferences.playlistOledModeEnabled.collectAsStateWithLifecycle()
    val playerBlur by uiPreferences.playerBlurEnabled.collectAsStateWithLifecycle()
    val backdropDarkness by uiPreferences.playerBackdropDarkness.collectAsStateWithLifecycle()
    val blurIntensity by uiPreferences.playerBlurIntensity.collectAsStateWithLifecycle()
    val layoutMode by uiPreferences.layoutMode.collectAsStateWithLifecycle()
    val screenBlurEnabled by uiPreferences.screenBlurEnabled.collectAsStateWithLifecycle()
    val screenBlurStyle by uiPreferences.screenBlurStyle.collectAsStateWithLifecycle()
    val artworkCornerRadius by uiPreferences.artworkCornerRadiusDp.collectAsStateWithLifecycle()
    val lyricsFont by uiPreferences.lyricsFontOption.collectAsStateWithLifecycle()
    val lyricsFontSize by uiPreferences.lyricsFontSizeSp.collectAsStateWithLifecycle()
    val lyricsAlignment by uiPreferences.lyricsAlignment.collectAsStateWithLifecycle()
    var lyricsFontMenuExpanded by remember { mutableStateOf(false) }
    val s = LocalStrings.current

    var appearanceExpanded by rememberSaveable { mutableStateOf(false) }
    var fontPickerExpanded by rememberSaveable { mutableStateOf(false) }
    var displayExpanded by rememberSaveable { mutableStateOf(false) }
    var libraryExpanded by rememberSaveable { mutableStateOf(false) }
    var onlineLyricsExpanded by rememberSaveable { mutableStateOf(false) }
    var engineExpanded by rememberSaveable { mutableStateOf(false) }
    var replayGainExpanded by rememberSaveable { mutableStateOf(false) }
    val rgHasMeasured = remember(rgRecords, replayGainExpanded) {
        replayGainExpanded && rgRecords.values.any { it.trackGainTagDb == null && it.albumGainTagDb == null }
    }
    var backupExpanded by rememberSaveable { mutableStateOf(false) }
    var aboutExpanded by rememberSaveable { mutableStateOf(false) }

    val context = LocalContext.current

    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val dsp = playback.dspSettings.value
            val root = JSONObject().apply {
                put("version", 1)
                put("exportedAt", Instant.now().toString())
                put("dspSettings", JSONObject().apply {
                    put("speed", dsp.speed.toDouble())
                    put("compressorPreset", dsp.compressorPreset.rawValue)
                    put("compressorBypass", dsp.compressorBypass)
                    put("compressorThresholdDb", dsp.compressorThresholdDb.toDouble())
                    put("compressorRatio", dsp.compressorRatio.toDouble())
                    put("compressorAttackMs", dsp.compressorAttackMs.toDouble())
                    put("compressorReleaseMs", dsp.compressorReleaseMs.toDouble())
                    put("compressorMakeupDb", dsp.compressorMakeupDb.toDouble())
                    put("compressorSidechainHpfHz", dsp.compressorSidechainHpfHz.toDouble())
                    put("compressorMix", dsp.compressorMix.toDouble())
                    put("compressorOutputDb", dsp.compressorOutputDb.toDouble())
                    put("postEqOutputDb", dsp.postEqOutputDb.toDouble())
                    put("eqBypass", dsp.eqBypass)
                    put("eqBands", JSONArray().apply { dsp.eqBands.forEach { put(it.toDouble()) } })
                    put("limiterEnabled", dsp.limiterEnabled)
                    put("globalBypass", dsp.globalBypass)
                    put("audioBackend", dsp.audioBackend.rawValue)
                })
                put("appSettings", JSONObject().apply {
                    put("oledModeEnabled", oledMode)
                    put("playlistOledModeEnabled", playlistOledMode)
                    put("playerBlurEnabled", playerBlur)
                    put("playerBackdropDarkness", backdropDarkness.toDouble())
                    put("playerBlurIntensity", blurIntensity.toDouble())
                    put("layoutMode", layoutMode.key)
                    put("screenBlurEnabled", screenBlurEnabled)
                    put("screenBlurStyle", screenBlurStyle.key)
                    put("powerSavingModeEnabled", powerSavingMode)
                    put("language", language.code)
                    put("keepScreenOnPlayer", keepScreenOnPlayer)
                    put("keepScreenOnLyrics", keepScreenOnLyrics)
                    put("stopOnTaskRemovedEnabled", stopOnTaskRemoved)
                    put("lyricsOnlineLrclibEnabled", lyricsOnlineLrclib)
                    put("lyricsOnlineNeteaseEnabled", lyricsOnlineNetease)
                })
                put("lyricsOffsets", JSONObject().apply {
                    lyricsManager.lyricsOffsets.value.forEach { (k, v) -> put(k, v) }
                })
            }
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(root.toString(2).toByteArray(Charsets.UTF_8))
            }
            Toast.makeText(context, s.settingsExportJson, Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
            Toast.makeText(context, s.settingsImportFailed, Toast.LENGTH_SHORT).show()
        }
    }

    val importJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val raw = context.contentResolver.openInputStream(uri)?.use {
                it.readBytes().toString(Charsets.UTF_8)
            } ?: throw IllegalStateException("Empty file")
            val root = JSONObject(raw)

            root.optJSONObject("dspSettings")?.let { d ->
                val preset = BuiltInCompressorPreset.fromRaw(d.optInt("compressorPreset", 0))
                val defaults = preset.defaultParams()
                val arr = d.optJSONArray("eqBands")
                val bands = if (arr != null && arr.length() == 10) {
                    List(10) { i -> arr.optDouble(i, 0.0).toFloat().coerceIn(-12f, 12f) }
                } else {
                    List(10) { 0f }
                }
                val importedDsp = DSPSettings(
                    speed = d.optDouble("speed", 1.0).toFloat().coerceIn(0.50f, 2.00f),
                    compressorPreset = preset,
                    compressorBypass = d.optBoolean("compressorBypass", false),
                    compressorThresholdDb = d.optDouble("compressorThresholdDb", defaults.thresholdDb.toDouble()).toFloat().coerceIn(-40f, 0f),
                    compressorRatio = d.optDouble("compressorRatio", defaults.ratio.toDouble()).toFloat().coerceIn(1f, 20f),
                    compressorAttackMs = d.optDouble("compressorAttackMs", defaults.attackMs.toDouble()).toFloat().coerceIn(1f, 100f),
                    compressorReleaseMs = d.optDouble("compressorReleaseMs", defaults.releaseMs.toDouble()).toFloat().coerceIn(10f, 500f),
                    compressorMakeupDb = d.optDouble("compressorMakeupDb", 4.0).toFloat().coerceIn(-12f, 24f),
                    compressorSidechainHpfHz = d.optDouble("compressorSidechainHpfHz", 160.0).toFloat().coerceIn(20f, 500f),
                    compressorMix = d.optDouble("compressorMix", defaults.mix.toDouble()).toFloat().coerceIn(0f, 1f),
                    compressorOutputDb = d.optDouble("compressorOutputDb", -2.5).toFloat().coerceIn(-18f, 12f),
                    postEqOutputDb = d.optDouble("postEqOutputDb", 0.0).toFloat().coerceIn(-18f, 12f),
                    eqBypass = d.optBoolean("eqBypass", false),
                    eqBands = bands,
                    limiterEnabled = d.optBoolean("limiterEnabled", false),
                    globalBypass = d.optBoolean("globalBypass", false),
                    audioBackend = AudioBackendOption.fromRaw(d.optInt("audioBackend", 0))
                )
                playback.updateDspSettings { importedDsp }
            }

            root.optJSONObject("appSettings")?.let { a ->
                if (a.has("oledModeEnabled")) uiPreferences.setOledModeEnabled(a.optBoolean("oledModeEnabled"))
                if (a.has("playlistOledModeEnabled")) uiPreferences.setPlaylistOledModeEnabled(a.optBoolean("playlistOledModeEnabled"))
                if (a.has("playerBlurEnabled")) uiPreferences.setPlayerBlurEnabled(a.optBoolean("playerBlurEnabled"))
                if (a.has("playerBackdropDarkness")) uiPreferences.setPlayerBackdropDarkness(a.optDouble("playerBackdropDarkness", 0.75).toFloat())
                if (a.has("playerBlurIntensity")) uiPreferences.setPlayerBlurIntensity(a.optDouble("playerBlurIntensity", 0.67).toFloat())
                if (a.has("layoutMode")) uiPreferences.setLayoutMode(LayoutMode.fromKey(a.optString("layoutMode")))
                if (a.has("screenBlurEnabled")) uiPreferences.setScreenBlurEnabled(a.optBoolean("screenBlurEnabled"))
                if (a.has("screenBlurStyle")) uiPreferences.setScreenBlurStyle(ScreenBlurStyle.fromKey(a.optString("screenBlurStyle")))
                if (a.has("powerSavingModeEnabled")) uiPreferences.setPowerSavingMode(a.optBoolean("powerSavingModeEnabled"))
                if (a.has("language")) uiPreferences.setLanguage(dev.shelt33r.pulsedsp.ui.theme.AppLanguage.fromCode(a.optString("language")))
                if (a.has("keepScreenOnPlayer")) uiPreferences.setKeepScreenOnPlayer(a.optBoolean("keepScreenOnPlayer"))
                if (a.has("keepScreenOnLyrics")) uiPreferences.setKeepScreenOnLyrics(a.optBoolean("keepScreenOnLyrics"))
                if (a.has("stopOnTaskRemovedEnabled")) uiPreferences.setStopOnTaskRemoved(a.optBoolean("stopOnTaskRemovedEnabled"))
                if (a.has("lyricsOnlineLrclibEnabled")) uiPreferences.setLyricsOnlineLrclib(a.optBoolean("lyricsOnlineLrclibEnabled"))
                if (a.has("lyricsOnlineNeteaseEnabled")) uiPreferences.setLyricsOnlineNetease(a.optBoolean("lyricsOnlineNeteaseEnabled"))
            }

            root.optJSONObject("lyricsOffsets")?.let { o ->
                val map = mutableMapOf<String, Int>()
                o.keys().forEach { key ->
                    val v = o.optInt(key, 0)
                    if (v != 0) map[key] = v
                }
                lyricsManager.replaceAllOffsets(map)
            }

            Toast.makeText(context, s.settingsImportSuccess, Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
            Toast.makeText(context, s.settingsImportFailed, Toast.LENGTH_SHORT).show()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PulseTheme.SheetBackground,
        modifier = Modifier.statusBarsPadding(),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp)
                    .width(40.dp)
                    .height(5.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.28f))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(s.settingsTitle, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = s.done,
                    color = PulseTheme.Accent,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clickable(onClick = onDismiss)
                        .padding(6.dp)
                )
            }

            // 1. Appearance
            ExpandableSettingsSection(
                icon = Icons.Rounded.Palette,
                title = s.settingsAppearance,
                summary = "${if (oledMode) "OLED" else "Dark"} · ${if (playerBlur) "Blur" else "Flat"} · ${lyricsFontSize.roundToInt()} pt",
                expanded = appearanceExpanded,
                onToggle = { appearanceExpanded = !appearanceExpanded }
            ) {
                // Global OLED Mode
                KeepScreenOnRow(
                    title = s.settingsOledMode,
                    subtitle = s.settingsOledModeSub,
                    checked = oledMode,
                    onCheckedChange = { uiPreferences.setOledModeEnabled(it) }
                )

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                // Optional OLED Mode for Playlists / Collections
                KeepScreenOnRow(
                    title = s.settingsPlaylistOledMode,
                    subtitle = s.settingsPlaylistOledModeSub,
                    checked = playlistOledMode,
                    onCheckedChange = { uiPreferences.setPlaylistOledModeEnabled(it) }
                )

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                // Independent Player Blur
                KeepScreenOnRow(
                    title = s.settingsPlayerBlur,
                    subtitle = s.settingsPlayerBlurSub,
                    checked = playerBlur,
                    onCheckedChange = { uiPreferences.setPlayerBlurEnabled(it) }
                )

                if (playerBlur) {
                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = s.settingsBackdropDarkness,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = "${(backdropDarkness * 100).toInt()}%",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White.copy(alpha = 0.65f)
                            )
                        }
                        Slider(
                            value = backdropDarkness,
                            onValueChange = { uiPreferences.setPlayerBackdropDarkness(it) },
                            valueRange = 0f..2.5f,
                            colors = SliderDefaults.colors(
                                thumbColor = PulseTheme.Accent,
                                activeTrackColor = PulseTheme.Accent,
                                inactiveTrackColor = Color.White.copy(alpha = 0.18f)
                            )
                        )
                    }

                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = s.settingsBlurIntensity,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = "${(blurIntensity * 100).roundToInt()}%",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White.copy(alpha = 0.65f)
                            )
                        }
                        Slider(
                            value = blurIntensity,
                            onValueChange = { uiPreferences.setPlayerBlurIntensity(it) },
                            valueRange = 0f..1f,
                            colors = SliderDefaults.colors(
                                thumbColor = PulseTheme.Accent,
                                activeTrackColor = PulseTheme.Accent,
                                inactiveTrackColor = Color.White.copy(alpha = 0.18f)
                            )
                        )
                    }
                }

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                // Layout mode selector: Auto / Phone / Tablet
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = s.settingsLayoutMode,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(12.dp))
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        LayoutMode.entries.forEach { mode ->
                            val selected = mode == layoutMode
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .background(
                                        if (selected) PulseTheme.Accent else Color.Transparent,
                                        RoundedCornerShape(9.dp)
                                    )
                                    .clickable { uiPreferences.setLayoutMode(mode) }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = mode.localizedTitle(language),
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) Color.White else Color.White.copy(alpha = 0.7f),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                // Static Blurred Backdrop behind screens
                KeepScreenOnRow(
                    title = s.settingsScreenBlur,
                    subtitle = s.settingsScreenBlurSub,
                    checked = screenBlurEnabled,
                    onCheckedChange = { uiPreferences.setScreenBlurEnabled(it) }
                )

                if (screenBlurEnabled) {
                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = s.settingsScreenBlurStyle,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.08f))
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            ScreenBlurStyle.entries.forEach { opt ->
                                val selected = opt == screenBlurStyle
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (selected) Color.White.copy(alpha = 0.22f) else Color.Transparent)
                                        .clickable { uiPreferences.setScreenBlurStyle(opt) }
                                        .padding(vertical = 7.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = opt.localizedTitle(language),
                                        fontSize = 13.5.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) Color.White else PulseTheme.SecondaryText,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                // Artwork Corners (16 vs 0)
                val currentCornerOption = ArtworkCornerOption.fromRadius(artworkCornerRadius)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = s.settingsArtworkCorners,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ArtworkCornerOption.entries.forEach { opt ->
                            val selected = opt == currentCornerOption
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) Color.White.copy(alpha = 0.22f) else Color.Transparent)
                                    .clickable { uiPreferences.setArtworkCornerRadiusDp(opt.radiusDp) }
                                    .padding(vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = opt.localizedTitle(language),
                                    fontSize = 13.5.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) Color.White else PulseTheme.SecondaryText,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                // Lyrics Font
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = s.settingsLyricsFont,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.weight(1f)
                    )
                    Box {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(PulseTheme.Accent.copy(alpha = 0.14f))
                                .clickable { lyricsFontMenuExpanded = true }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = lyricsFont.localizedTitle(language),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = PulseTheme.Accent
                            )
                            Icon(
                                imageVector = Icons.Rounded.UnfoldMore,
                                contentDescription = null,
                                tint = PulseTheme.Accent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = lyricsFontMenuExpanded,
                            onDismissRequest = { lyricsFontMenuExpanded = false },
                            containerColor = PulseTheme.ElevatedSurface
                        ) {
                            LyricsFontOption.entries.forEach { opt ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = opt.localizedTitle(language),
                                            color = Color.White,
                                            fontWeight = if (opt == lyricsFont) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    trailingIcon = {
                                        if (opt == lyricsFont) {
                                            Icon(Icons.Rounded.Check, null, tint = PulseTheme.Accent)
                                        }
                                    },
                                    onClick = {
                                        lyricsFontMenuExpanded = false
                                        uiPreferences.setLyricsFontOption(opt)
                                    }
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                // Lyrics Font Size (14 - 32 pt)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = s.settingsLyricsFontSize,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${lyricsFontSize.roundToInt()} pt",
                            style = PulseTheme.TechMonoStyle.copy(fontSize = 14.sp),
                            color = PulseTheme.SecondaryText
                        )
                    }
                    Slider(
                        value = lyricsFontSize,
                        onValueChange = { uiPreferences.setLyricsFontSizeSp(it.roundToInt().toFloat()) },
                        valueRange = 14f..36f,
                        steps = 21,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = PulseTheme.Accent,
                            inactiveTrackColor = Color.White.copy(alpha = 0.16f),
                            activeTickColor = Color.Transparent,
                            inactiveTickColor = Color.Transparent
                        )
                    )
                }

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                // Lyrics Alignment (Leading / Center)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = s.settingsLyricsAlignment,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        LyricsAlignmentOption.entries.forEach { opt ->
                            val selected = opt == lyricsAlignment
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) Color.White.copy(alpha = 0.22f) else Color.Transparent)
                                    .clickable { uiPreferences.setLyricsAlignment(opt) }
                                    .padding(vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = opt.localizedTitle(language),
                                    fontSize = 13.5.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) Color.White else PulseTheme.SecondaryText,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                // Language selector (RU / EN)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Language, null, tint = PulseTheme.Accent, modifier = Modifier.size(19.dp))
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = s.settingsLanguage,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.weight(1f)
                    )
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.08f))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        AppLanguage.entries.forEach { lang ->
                            val selected = lang == language
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (selected) PulseTheme.Accent else Color.Transparent)
                                    .clickable { uiPreferences.setLanguage(lang) }
                                    .padding(horizontal = 12.dp, vertical = 5.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = lang.code.uppercase(),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) Color.White else PulseTheme.SecondaryText
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                // Custom Home Header Title
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = s.settingsHomeTitle,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.weight(1f)
                        )
                        if (customHomeTitle.isNotEmpty()) {
                            Text(
                                text = s.reset,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = PulseTheme.Accent,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { uiPreferences.setCustomHomeTitle("") }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.07f))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BasicTextField(
                            value = customHomeTitle,
                            onValueChange = { uiPreferences.setCustomHomeTitle(it) },
                            singleLine = true,
                            textStyle = LocalTextStyle.current.copy(
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            cursorBrush = SolidColor(PulseTheme.Accent),
                            modifier = Modifier.weight(1f),
                            decorationBox = { inner ->
                                if (customHomeTitle.isEmpty()) {
                                    Text(
                                        text = s.settingsHomeTitleHint,
                                        color = PulseTheme.TertiaryText,
                                        fontSize = 14.5.sp
                                    )
                                }
                                inner()
                            }
                        )
                        if (customHomeTitle.isNotEmpty()) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = s.clear,
                                tint = PulseTheme.SecondaryText,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable { uiPreferences.setCustomHomeTitle("") }
                            )
                        }
                    }
                }

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                // Expandable Font Sub-item
                val fontChevronRot by animateFloatAsState(
                    targetValue = if (fontPickerExpanded) 180f else 0f,
                    label = "fontChevron"
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { fontPickerExpanded = !fontPickerExpanded }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.FontDownload, null, tint = PulseTheme.Accent, modifier = Modifier.size(19.dp))
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = s.settingsFont,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = selectedFont.localizedTitle(language),
                        fontSize = 13.5.sp,
                        color = PulseTheme.SecondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = PulseTheme.SecondaryText,
                        modifier = Modifier
                            .size(20.dp)
                            .rotate(fontChevronRot)
                    )
                }

                AnimatedVisibility(
                    visible = fontPickerExpanded,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.White.copy(alpha = 0.03f))
                    ) {
                        PulseFontOption.entries.forEach { option ->
                            HorizontalDivider(
                                color = PulseTheme.DividerColor,
                                modifier = Modifier.padding(start = 16.dp)
                            )
                            FontOptionRow(
                                option = option,
                                language = language,
                                isSelected = option == selectedFont,
                                onSelect = { uiPreferences.setFontOption(option) }
                            )
                        }
                    }
                }
            }

            // 2. Display & Power (Power Saving Mode + Keep Screen On)
            val displaySummary = buildList {
                if (powerSavingMode) add(if (s.isEnglish) "Power Save" else "Эконом.")
                when {
                    keepScreenOnPlayer && keepScreenOnLyrics -> add(if (s.isEnglish) "Player & Lyrics" else "Плеер и Текст")
                    keepScreenOnPlayer -> add(if (s.isEnglish) "Player" else "Плеер")
                    keepScreenOnLyrics -> add(if (s.isEnglish) "Lyrics" else "Текст песни")
                }
            }.joinToString(" · ").ifEmpty { if (s.isEnglish) "Off" else "Выкл." }

            ExpandableSettingsSection(
                icon = Icons.Rounded.ScreenLockPortrait,
                title = s.settingsDisplay,
                summary = displaySummary,
                expanded = displayExpanded,
                onToggle = { displayExpanded = !displayExpanded }
            ) {
                KeepScreenOnRow(
                    title = s.powerSavingMode,
                    subtitle = s.powerSavingModeSub,
                    checked = powerSavingMode,
                    onCheckedChange = {
                        uiPreferences.setPowerSavingMode(it)
                        playback.setPowerSavingMode(it)
                    }
                )
                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                KeepScreenOnRow(
                    title = if (s.isEnglish) "Deep Buffer in background (beta)" else "Deep Buffer в фоне (эксперимент)",
                    subtitle = if (s.isEnglish) {
                        "Uses Oboe PowerSaving mode with Power Saving on. Reopens stream on switch; off by default."
                    } else {
                        "Oboe PowerSaving вместе с режимом энергосбережения. Переоткрывает поток; выключено по умолчанию."
                    },
                    checked = deepBufferBackground,
                    onCheckedChange = {
                        uiPreferences.setDeepBufferBackground(it)
                        playback.setDeepBufferInBackground(it)
                    }
                )
                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                KeepScreenOnRow(
                    title = s.keepScreenOnPlayer,
                    subtitle = s.keepScreenOnPlayerSub,
                    checked = keepScreenOnPlayer,
                    onCheckedChange = { uiPreferences.setKeepScreenOnPlayer(it) }
                )
                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                KeepScreenOnRow(
                    title = s.keepScreenOnLyrics,
                    subtitle = s.keepScreenOnLyricsSub,
                    checked = keepScreenOnLyrics,
                    onCheckedChange = { uiPreferences.setKeepScreenOnLyrics(it) }
                )
                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                KeepScreenOnRow(
                    title = s.stopOnTaskRemoved,
                    subtitle = s.stopOnTaskRemovedSub,
                    checked = stopOnTaskRemoved,
                    onCheckedChange = { uiPreferences.setStopOnTaskRemoved(it) }
                )
            }

            // 3. Library & Folders
            ExpandableSettingsSection(
                icon = Icons.Rounded.Folder,
                title = s.settingsLibraryAndFolders,
                summary = "${folders.size} · ${tracks.size}",
                expanded = libraryExpanded,
                onToggle = { libraryExpanded = !libraryExpanded }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenFolderPicker)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.CreateNewFolder, null, tint = PulseTheme.Accent, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(s.addMusicFolderSaf, fontSize = 15.sp, color = PulseTheme.Accent, fontWeight = FontWeight.Bold)
                }

                folders.forEach { folder ->
                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 48.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Folder, null, tint = PulseTheme.SecondaryText, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(folder.displayName, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
                        IconButton(onClick = { library.removeMusicFolder(folder.treeUri) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = s.remove, tint = PulseTheme.TertiaryText, modifier = Modifier.size(18.dp))
                        }
                    }
                }

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 48.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { library.rescan() }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Refresh, null, tint = Color.White, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(s.rescanLibrary, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 48.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { library.clearArtworkCache() }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.DeleteOutline, null, tint = Color(0xFFF87171), modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(s.clearArtworkCache, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF87171))
                }
            }

            // 4. Online Lyrics Search (opt-in, off by default)
            val onlineLyricsSummary = buildList {
                if (lyricsOnlineLrclib) add("LRCLIB")
                if (lyricsOnlineNetease) add("NetEase")
            }.joinToString(" · ").ifEmpty { s.settingsOnlineLyricsOffSummary }

            ExpandableSettingsSection(
                icon = Icons.Rounded.FormatQuote,
                title = s.settingsOnlineLyrics,
                summary = onlineLyricsSummary,
                expanded = onlineLyricsExpanded,
                onToggle = { onlineLyricsExpanded = !onlineLyricsExpanded }
            ) {
                KeepScreenOnRow(
                    title = s.lyricsSourceLrclib,
                    subtitle = s.lyricsSourceLrclibSub,
                    checked = lyricsOnlineLrclib,
                    onCheckedChange = { enabled ->
                        uiPreferences.setLyricsOnlineLrclib(enabled)
                        if (enabled) {
                            lyricsManager.clearNotFoundCacheAndReload(playback.currentTrack.value)
                        }
                    }
                )
                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                KeepScreenOnRow(
                    title = s.lyricsSourceNetease,
                    subtitle = s.lyricsSourceNeteaseSub,
                    checked = lyricsOnlineNetease,
                    onCheckedChange = { enabled ->
                        uiPreferences.setLyricsOnlineNetease(enabled)
                        if (enabled) {
                            lyricsManager.clearNotFoundCacheAndReload(playback.currentTrack.value)
                        }
                    }
                )
            }

            // 4.5 ReplayGain 2.0 (Settings-only, pre-compressor loudness normalization)
            val rgModeLabel = when (dsp.replayGainMode) {
                ReplayGainMode.OFF -> if (s.isEnglish) "Off" else "Выкл"
                ReplayGainMode.TRACK -> if (s.isEnglish) "Track" else "Трек"
                ReplayGainMode.ALBUM -> if (s.isEnglish) "Album" else "Альбом"
            }
            ExpandableSettingsSection(
                icon = Icons.Rounded.Tune,
                title = "ReplayGain 2.0",
                summary = if (rgIsScanning && rgProgress != null) {
                    "${rgProgress!!.processedCount}/${rgProgress!!.totalCount}"
                } else {
                    rgModeLabel
                },
                expanded = replayGainExpanded,
                onToggle = { replayGainExpanded = !replayGainExpanded }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Mode selector: Off / Track / Album
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ReplayGainMode.entries.forEach { mode ->
                            val selected = dsp.replayGainMode == mode
                            val label = when (mode) {
                                ReplayGainMode.OFF -> if (s.isEnglish) "Off" else "Выкл"
                                ReplayGainMode.TRACK -> if (s.isEnglish) "Track" else "Трек"
                                ReplayGainMode.ALBUM -> if (s.isEnglish) "Album" else "Альбом"
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) PulseTheme.Accent else Color.Transparent)
                                    .clickable {
                                        playback.updateDspSettings { it.copy(replayGainMode = mode) }
                                    }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = Color.White
                                )
                            }
                        }
                    }

                    // Preamp slider (-12..+12 dB)
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (s.isEnglish) "Preamp" else "Предусиление",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color.White
                            )
                            Text(
                                text = String.format(Locale.US, "%+.1f dB", dsp.replayGainPreampDb),
                                style = PulseTheme.TechMonoStyle,
                                color = PulseTheme.Accent
                            )
                        }
                        Slider(
                            value = dsp.replayGainPreampDb,
                            onValueChange = { raw ->
                                val snapped = ((raw * 2f).roundToInt() / 2f).coerceIn(-12f, 12f)
                                playback.updateDspSettings { it.copy(replayGainPreampDb = snapped) }
                            },
                            valueRange = -12f..12f,
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = PulseTheme.Accent,
                                inactiveTrackColor = Color.White.copy(alpha = 0.2f)
                            )
                        )
                    }

                    Text(
                        text = if (s.isEnglish) {
                            "Normalized to -14 LUFS before the compressor. Analyzed: $rgScannedCount/${tracks.size}. Never modifies audio files."
                        } else {
                            "Нормализация к -14 LUFS до компрессора. Проанализировано: $rgScannedCount/${tracks.size}. Файлы не изменяются."
                        },
                        fontSize = 12.sp,
                        color = PulseTheme.SecondaryText
                    )

                    if (rgIsScanning) {
                        val p = rgProgress
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (p != null) {
                                Text(
                                    text = "${p.processedCount}/${p.totalCount} · ${p.currentFileName}",
                                    fontSize = 12.sp,
                                    color = Color.White.copy(alpha = 0.8f),
                                    maxLines = 1
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.White.copy(alpha = 0.12f))
                                    .clickable { playback.replayGainManager.cancelScan() }
                                    .padding(vertical = 10.dp),
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = if (s.isEnglish) "Cancel scan" else "Отменить сканирование",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(PulseTheme.Accent)
                                .clickable(enabled = tracks.isNotEmpty()) {
                                    playback.replayGainManager.startScan(tracks)
                                }
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = if (s.isEnglish) "Scan loudness" else "Сканировать громкость",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                        if (rgHasMeasured) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showClearRgConfirm = true }
                                    .padding(vertical = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (s.isEnglish) "Clear measured data" else "Очистить измеренные",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color(0xFFFF453A).copy(alpha = 0.9f)
                                )
                            }
                        }
                    }
                }
            }

            if (showClearRgConfirm) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { showClearRgConfirm = false },
                    containerColor = PulseTheme.ElevatedSurface,
                    title = {
                        Text(
                            text = if (s.isEnglish) "Clear measured ReplayGain?" else "Очистить измеренные данные?",
                            color = Color.White
                        )
                    },
                    text = {
                        Text(
                            text = if (s.isEnglish) {
                                "Measured ReplayGain values will be removed. Embedded tags and audio files are not affected."
                            } else {
                                "Измеренные значения ReplayGain будут удалены. Встроенные теги и аудиофайлы не затронуты."
                            },
                            color = PulseTheme.SecondaryText
                        )
                    },
                    confirmButton = {
                        Text(
                            text = if (s.isEnglish) "Clear" else "Очистить",
                            color = Color(0xFFFF453A),
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clickable {
                                    showClearRgConfirm = false
                                    playback.replayGainManager.clearMeasured {
                                        playback.applyCurrentReplayGain()
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    },
                    dismissButton = {
                        Text(
                            text = if (s.isEnglish) "Cancel" else "Отмена",
                            color = Color.White,
                            modifier = Modifier
                                .clickable { showClearRgConfirm = false }
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                )
            }

            // 5. Engine Diagnostics
            val apiName = if (diag.activeAudioApi == 1) "OpenSL ES" else "AAudio"
            ExpandableSettingsSection(
                icon = Icons.Rounded.Tune,
                title = s.settingsAudioEngine,
                summary = "$apiName · ${diag.hardwareSampleRate.toInt()} Hz",
                expanded = engineExpanded,
                onToggle = { engineExpanded = !engineExpanded }
            ) {
                val fullApiName = if (diag.activeAudioApi == 1) "OpenSL ES (Legacy)" else "AAudio (Auto)"
                val msUnit = if (s.isEnglish) "ms" else "мс"
                InfoRow(s.engineLabel, "Google Oboe + NDK AMediaCodec")
                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                InfoRow(s.audioBackendLabel, fullApiName)
                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                InfoRow(s.outputRateLabel, "${diag.hardwareSampleRate.toInt()} Hz")
                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                InfoRow(s.ioBufferLabel, String.format(Locale.US, "%.1f %s", diag.actualBufferMs, msUnit))
                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                InfoRow("AudioSessionId", "${diag.audioSessionId}")
                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                InfoRow(s.roomTracksLabel, "${tracks.size}")
            }

            // 5. About
            ExpandableSettingsSection(
                icon = Icons.Rounded.UploadFile,
                title = s.settingsBackupSection,
                summary = "JSON",
                expanded = backupExpanded,
                onToggle = { backupExpanded = !backupExpanded }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { exportJsonLauncher.launch("PulseDSP_Settings.json") }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = s.settingsExportJson,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                    Icon(
                        imageVector = Icons.Rounded.UploadFile,
                        contentDescription = null,
                        tint = PulseTheme.Accent,
                        modifier = Modifier.size(18.dp)
                    )
                }
                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { importJsonLauncher.launch(arrayOf("application/json", "text/plain")) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = s.settingsImportJson,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = null,
                        tint = PulseTheme.Accent,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            ExpandableSettingsSection(
                icon = Icons.Rounded.Info,
                title = s.settingsAbout,
                summary = BuildConfig.VERSION_NAME,
                expanded = aboutExpanded,
                onToggle = { aboutExpanded = !aboutExpanded }
            ) {
                InfoRow(s.versionLabel, "PulseDSP ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                InfoRow("Application ID", BuildConfig.APPLICATION_ID)
            }
        }
    }
}

@Composable
private fun ExpandableSettingsSection(
    icon: ImageVector,
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "sectionChevron"
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(PulseTheme.SettingsCardSurface)
            .oledCardBorder(16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, tint = PulseTheme.Accent, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (summary.isNotBlank()) {
                    Text(
                        text = summary,
                        fontSize = 12.5.sp,
                        color = PulseTheme.SecondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = PulseTheme.SecondaryText,
                modifier = Modifier
                    .size(22.dp)
                    .rotate(rotation)
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(color = PulseTheme.DividerColor)
                content()
            }
        }
    }
}

@Composable
private fun KeepScreenOnRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text(subtitle, fontSize = 12.5.sp, color = PulseTheme.SecondaryText)
        }
        Spacer(modifier = Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = PulseTheme.Accent
            )
        )
    }
}

@Composable
private fun FontOptionRow(
    option: PulseFontOption,
    language: AppLanguage,
    isSelected: Boolean,
    onSelect: () -> Unit
) {
    val previewFamily = remember(option) { option.toFontFamily() }
    val sampleLabel = if (language == AppLanguage.EN) "Home" else "Главная"
    val sampleText = remember(previewFamily, sampleLabel) {
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.85f))) {
                append(sampleLabel)
            }
            withStyle(SpanStyle(fontWeight = FontWeight.Normal, color = Color.White.copy(alpha = 0.55f))) {
                append(" · red dawn · 02:08")
            }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .padding(start = 16.dp, end = 8.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = option.localizedTitle(language),
                fontFamily = previewFamily,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = if (isSelected) PulseTheme.Accent else Color.White
            )
            Text(
                text = option.localizedSubtitle(language),
                fontFamily = previewFamily,
                fontSize = 12.sp,
                fontWeight = FontWeight.Normal,
                color = PulseTheme.SecondaryText
            )
            Text(
                text = sampleText,
                fontFamily = previewFamily,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        RadioButton(
            selected = isSelected,
            onClick = onSelect,
            colors = RadioButtonDefaults.colors(
                selectedColor = PulseTheme.Accent,
                unselectedColor = PulseTheme.TertiaryText
            )
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
        Text(
            text = value,
            style = PulseTheme.TechMonoStyle.copy(fontSize = 13.5.sp),
            color = PulseTheme.SecondaryText
        )
    }
}
