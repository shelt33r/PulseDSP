package dev.shelt33r.pulsedsp.ui.screens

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlin.math.abs
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shelt33r.pulsedsp.audio.AudioBackendOption
import dev.shelt33r.pulsedsp.audio.BuiltInCompressorPreset
import dev.shelt33r.pulsedsp.audio.DSPSettings
import dev.shelt33r.pulsedsp.audio.PlaybackController
import dev.shelt33r.pulsedsp.audio.PulseFxCompatMode
import dev.shelt33r.pulsedsp.ui.theme.LocalStrings
import dev.shelt33r.pulsedsp.ui.theme.PulseTheme
import dev.shelt33r.pulsedsp.ui.theme.oledCardBorder
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DSPSheet(
    playback: PlaybackController,
    onDismiss: () -> Unit
) {
    val s = LocalStrings.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val dsp by playback.dspSettings.collectAsStateWithLifecycle()
    val diag by playback.diagnostics.collectAsStateWithLifecycle()
    val pulseFxDetected by playback.isPulseFxModuleDetected.collectAsStateWithLifecycle()
    val pulseFxAutoBypassed by playback.isAutoBypassedByPulseFx.collectAsStateWithLifecycle()

    // One-shot check when DSP sheet opens (zero background polling).
    LaunchedEffect(Unit) {
        playback.refreshPulseFxModuleState()
    }

    var showEQDetails by remember { mutableStateOf(false) }
    var showCompDetails by remember { mutableStateOf(true) }
    var presetMenuExpanded by remember { mutableStateOf(false) }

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
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = s.dspAndEffects,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (dsp.globalBypass) Color.White else PulseTheme.Accent)
                        .clickable {
                            playback.updateDspSettings { it.copy(globalBypass = !it.globalBypass) }
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = if (dsp.globalBypass) "BYPASS" else "DSP ON",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (dsp.globalBypass) Color.Black else Color.White
                    )
                }
            }
            HorizontalDivider(color = PulseTheme.DividerColor)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(top = 14.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {

            if (pulseFxAutoBypassed) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(PulseTheme.Accent.copy(alpha = 0.16f))
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = s.pulseFxActiveBanner,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = Color.White,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            // Section 1: Varispeed
            DspSection(
                title = s.playbackSpeed,
                footer = s.speedFooter
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(s.speedLabel, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Color.White)
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = String.format(Locale.US, "%.2fx", dsp.speed),
                        style = PulseTheme.TechMonoStyle.copy(fontSize = 16.sp),
                        color = PulseTheme.SecondaryText
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    StepPill("-0.01") {
                        val next = (((dsp.speed - 0.01f).coerceAtLeast(0.50f)) * 100f).roundToInt() / 100f
                        playback.updateDspSettings { it.copy(speed = next) }
                    }

                    Slider(
                        value = dsp.speed,
                        onValueChange = { raw ->
                            val rounded = (raw * 100f).roundToInt() / 100f
                            playback.updateDspSettings { it.copy(speed = rounded.coerceIn(0.50f, 2.00f)) }
                        },
                        valueRange = 0.50f..2.00f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = PulseTheme.Accent,
                            inactiveTrackColor = Color.White.copy(alpha = 0.16f)
                        ),
                        modifier = Modifier.weight(1f)
                    )

                    StepPill("+0.01") {
                        val next = (((dsp.speed + 0.01f).coerceAtMost(2.00f)) * 100f).roundToInt() / 100f
                        playback.updateDspSettings { it.copy(speed = next) }
                    }
                }

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { playback.updateDspSettings { it.copy(speed = 1.00f) } }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Refresh, null, tint = PulseTheme.Accent, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(s.reset1x, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = PulseTheme.Accent)
                }
            }

            // Section 2: Built-in C++ Compressor (RoughRider3 style)
            DspSection(
                title = s.compressorSection,
                footer = s.compressorFooter
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { presetMenuExpanded = true }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(s.cppProfile, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Color.White)
                    Spacer(modifier = Modifier.weight(1f))
                    Box {
                        Text(
                            text = dsp.compressorPreset.title,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = PulseTheme.Accent
                        )
                        DropdownMenu(
                            expanded = presetMenuExpanded,
                            onDismissRequest = { presetMenuExpanded = false },
                            containerColor = PulseTheme.ElevatedSurface
                        ) {
                            BuiltInCompressorPreset.entries.forEach { preset ->
                                DropdownMenuItem(
                                    text = { Text(preset.title, color = Color.White) },
                                    trailingIcon = {
                                        if (preset == dsp.compressorPreset) {
                                            Icon(Icons.Rounded.Check, null, tint = PulseTheme.Accent)
                                        }
                                    },
                                    onClick = {
                                        presetMenuExpanded = false
                                        val defaults = preset.defaultParams()
                                        playback.updateDspSettings {
                                            it.copy(
                                                compressorPreset = preset,
                                                compressorBypass = false,
                                                compressorThresholdDb = defaults.thresholdDb,
                                                compressorRatio = defaults.ratio,
                                                compressorAttackMs = defaults.attackMs,
                                                compressorReleaseMs = defaults.releaseMs,
                                                compressorMix = defaults.mix
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (s.isEnglish) "Bypass" else "Обход", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Color.White, modifier = Modifier.weight(1f))
                    Switch(
                        checked = dsp.compressorBypass,
                        onCheckedChange = { checked ->
                            playback.updateDspSettings { it.copy(compressorBypass = checked) }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = PulseTheme.Accent
                        )
                    )
                }

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (s.isEnglish) "Output Level" else "Уровень выхода", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Color.White)
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            text = String.format(Locale.US, "%+.1f dB", dsp.compressorOutputDb),
                            style = PulseTheme.TechMonoStyle.copy(fontSize = 15.sp),
                            color = PulseTheme.SecondaryText
                        )
                    }
                    Slider(
                        value = dsp.compressorOutputDb,
                        onValueChange = { raw ->
                            val snapped = (raw * 2f).roundToInt() / 2f
                            playback.updateDspSettings {
                                it.copy(
                                    compressorBypass = false,
                                    compressorOutputDb = snapped.coerceIn(-18f, 12f)
                                )
                            }
                        },
                        valueRange = -18.0f..12.0f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = PulseTheme.Accent,
                            inactiveTrackColor = Color.White.copy(alpha = 0.16f)
                        )
                    )
                }

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showCompDetails = !showCompDetails }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (showCompDetails) {
                            if (s.isEnglish) "Hide compressor parameters" else "Скрыть параметры компрессора"
                        } else {
                            if (s.isEnglish) "Compressor parameters" else "Параметры компрессора"
                        },
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = PulseTheme.Accent,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = if (showCompDetails) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = PulseTheme.Accent
                    )
                }

                if (showCompDetails) {
                    HorizontalDivider(color = PulseTheme.DividerColor)
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val isPlaying by playback.isPlaying.collectAsStateWithLifecycle()
                        CompressorGainReductionMeter(
                            label = if (s.isEnglish) "Gain Reduction" else "Снижение усиления",
                            active = isPlaying && !dsp.compressorBypass && !dsp.globalBypass,
                            readGrDb = { playback.getCompressorGainReductionDb() }
                        )

                        CompParamSlider(
                            label = "Threshold",
                            valueText = String.format(Locale.US, "%.1f dB", dsp.compressorThresholdDb),
                            value = dsp.compressorThresholdDb,
                            range = -40f..0f
                        ) { raw ->
                            val snapped = (raw * 2f).roundToInt() / 2f
                            playback.updateDspSettings {
                                it.copy(
                                    compressorBypass = false,
                                    compressorThresholdDb = snapped.coerceIn(-40f, 0f)
                                )
                            }
                        }

                        CompParamSlider(
                            label = "Ratio",
                            valueText = String.format(Locale.US, "%.1f:1", dsp.compressorRatio),
                            value = dsp.compressorRatio,
                            range = 1f..20f
                        ) { raw ->
                            val snapped = (raw * 2f).roundToInt() / 2f
                            playback.updateDspSettings {
                                it.copy(
                                    compressorBypass = false,
                                    compressorRatio = snapped.coerceIn(1f, 20f)
                                )
                            }
                        }

                        CompParamSlider(
                            label = "Attack",
                            valueText = "${dsp.compressorAttackMs.roundToInt()} мс",
                            value = dsp.compressorAttackMs,
                            range = 1f..100f
                        ) { raw ->
                            playback.updateDspSettings {
                                it.copy(
                                    compressorBypass = false,
                                    compressorAttackMs = raw.roundToInt().toFloat().coerceIn(1f, 100f)
                                )
                            }
                        }

                        CompParamSlider(
                            label = "Release",
                            valueText = "${dsp.compressorReleaseMs.roundToInt()} мс",
                            value = dsp.compressorReleaseMs,
                            range = 10f..500f
                        ) { raw ->
                            val snapped = ((raw / 5f).roundToInt() * 5f).coerceIn(10f, 500f)
                            playback.updateDspSettings {
                                it.copy(
                                    compressorBypass = false,
                                    compressorReleaseMs = snapped
                                )
                            }
                        }

                        CompParamSlider(
                            label = "Makeup",
                            valueText = String.format(Locale.US, "%+.1f dB", dsp.compressorMakeupDb),
                            value = dsp.compressorMakeupDb,
                            range = -12f..24f
                        ) { raw ->
                            val snapped = ((raw * 2f).roundToInt() / 2f).coerceIn(-12f, 24f)
                            playback.updateDspSettings {
                                it.copy(
                                    compressorBypass = false,
                                    compressorMakeupDb = snapped
                                )
                            }
                        }

                        CompParamSlider(
                            label = "Sidechain HPF",
                            valueText = "${dsp.compressorSidechainHpfHz.roundToInt()} Hz",
                            value = dsp.compressorSidechainHpfHz,
                            range = 20f..500f
                        ) { raw ->
                            val snapped = ((raw / 5f).roundToInt() * 5f).coerceIn(20f, 500f)
                            playback.updateDspSettings {
                                it.copy(
                                    compressorBypass = false,
                                    compressorSidechainHpfHz = snapped
                                )
                            }
                        }

                        CompParamSlider(
                            label = "Mix",
                            valueText = "${(dsp.compressorMix * 100f).roundToInt()}%",
                            value = dsp.compressorMix * 100f,
                            range = 0f..100f
                        ) { raw ->
                            val pct = raw.roundToInt().coerceIn(0, 100)
                            playback.updateDspSettings {
                                it.copy(
                                    compressorBypass = false,
                                    compressorMix = pct / 100f
                                )
                            }
                        }
                    }
                }
            }

            // Section 3: 10-Band EQ
            DspSection(title = if (s.isEnglish) "Equalizer (10 bands)" else "Эквалайзер (10 полос)") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(s.eqBypass, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Color.White)
                        if (dsp.eqBypass || dsp.isEqFlat) {
                            Text(
                                text = if (s.isEnglish) "Zero-CPU" else "0% CPU",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF4ADE80),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color(0xFF4ADE80).copy(alpha = 0.15f))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Switch(
                        checked = dsp.eqBypass,
                        onCheckedChange = { checked ->
                            playback.updateDspSettings { it.copy(eqBypass = checked) }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = PulseTheme.Accent
                        )
                    )
                }

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (s.isEnglish) "Auto-Preamp" else "Авто-преамп",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color.White
                        )
                        if (dsp.eqAutoPreamp && !dsp.eqBypass && dsp.eqAutoPreampDb < -0.05f) {
                            Text(
                                text = String.format(Locale.US, "%.1f dB", dsp.eqAutoPreampDb),
                                style = PulseTheme.TechMonoStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                color = Color(0xFFFBBF24),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color(0xFFFBBF24).copy(alpha = 0.15f))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Switch(
                        checked = dsp.eqAutoPreamp,
                        onCheckedChange = { checked ->
                            playback.updateDspSettings { it.copy(eqAutoPreamp = checked) }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = PulseTheme.Accent
                        )
                    )
                }

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showEQDetails = !showEQDetails }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (showEQDetails) {
                            if (s.isEnglish) "Hide bands" else "Скрыть полосы"
                        } else {
                            if (s.isEnglish) "Adjust bands (32 Hz – 16 kHz)" else "Настроить полосы (32 Hz – 16 kHz)"
                        },
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = PulseTheme.Accent,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = if (showEQDetails) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = PulseTheme.Accent
                    )
                }

                if (showEQDetails) {
                    HorizontalDivider(color = PulseTheme.DividerColor)
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            EqPresetChip("Flat") {
                                playback.updateDspSettings { it.copy(eqBands = List(10) { 0f }) }
                            }
                            EqPresetChip("Bass+") {
                                playback.updateDspSettings {
                                    it.copy(eqBypass = false, eqBands = listOf(5f, 4f, 2.5f, 1f, 0f, 0f, 0f, 0f, 0f, 0f))
                                }
                            }
                            EqPresetChip("Vocal") {
                                playback.updateDspSettings {
                                    it.copy(eqBypass = false, eqBands = listOf(-2f, -1f, 0f, 1.5f, 3f, 3.5f, 2f, 0.5f, 0f, 0f))
                                }
                            }
                            EqPresetChip("Club") {
                                playback.updateDspSettings {
                                    it.copy(eqBypass = false, eqBands = listOf(4f, 3f, 1f, 0f, -1f, 0f, 1.5f, 2.5f, 3f, 2f))
                                }
                            }
                        }

                        DSPSettings.eqFrequencies.forEachIndexed { idx, freq ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = freq,
                                    style = PulseTheme.TechMonoStyle,
                                    color = PulseTheme.SecondaryText,
                                    modifier = Modifier.width(34.dp)
                                )
                                Slider(
                                    value = dsp.eqBands[idx],
                                    onValueChange = { raw ->
                                        val snapped = (raw * 2f).roundToInt() / 2f
                                        val nextBands = dsp.eqBands.toMutableList().apply {
                                            this[idx] = snapped.coerceIn(-12f, 12f)
                                        }
                                        playback.updateDspSettings { it.copy(eqBypass = false, eqBands = nextBands) }
                                    },
                                    valueRange = -12f..12f,
                                    colors = SliderDefaults.colors(
                                        thumbColor = Color.White,
                                        activeTrackColor = PulseTheme.Accent,
                                        inactiveTrackColor = Color.White.copy(alpha = 0.16f)
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = String.format(Locale.US, "%+.1f", dsp.eqBands[idx]),
                                    style = PulseTheme.TechMonoStyle,
                                    color = Color.White.copy(alpha = 0.85f),
                                    textAlign = TextAlign.End,
                                    modifier = Modifier.width(44.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Section 3.5: Post-EQ Output Level
            DspSection(title = if (s.isEnglish) "Output Level (Post-EQ)" else "Выходной уровень (после EQ)") {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    CompParamSlider(
                        label = if (s.isEnglish) "Output Level" else "Уровень выхода",
                        valueText = String.format(Locale.US, "%+.1f dB", dsp.postEqOutputDb),
                        value = dsp.postEqOutputDb,
                        range = -18f..12f
                    ) { raw ->
                        val snapped = ((raw * 2f).roundToInt() / 2f).coerceIn(-18f, 12f)
                        playback.updateDspSettings { it.copy(postEqOutputDb = snapped) }
                    }
                }
            }

            // Section 3.8: Stereo & Stage (Width, Bass Mono, Crossfeed, L/R Balance)
            DspSection(
                title = s.stereoStageSection,
                footer = s.stereoStageFooter
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    CompParamSlider(
                        label = s.stereoWidthLabel,
                        valueText = String.format(Locale.US, "%.2fx", dsp.stereoWidth),
                        value = dsp.stereoWidth,
                        range = 0f..2f
                    ) { raw ->
                        val snapped = ((raw * 100f).roundToInt() / 100f).coerceIn(0f, 2f)
                        playback.updateDspSettings { it.copy(stereoWidth = snapped) }
                    }
                    if (kotlin.math.abs(dsp.stereoWidth - 1.0f) > 0.005f) {
                        Text(
                            text = if (s.isEnglish) "Reset to 1.00x" else "Сбросить на 1.00x",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = PulseTheme.Accent,
                            modifier = Modifier
                                .align(Alignment.End)
                                .clickable {
                                    playback.updateDspSettings { it.copy(stereoWidth = 1.0f) }
                                }
                                .padding(top = 2.dp, bottom = 6.dp)
                        )
                    }

                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(vertical = 8.dp))

                    CompParamSlider(
                        label = s.bassMonoLabel,
                        valueText = if (dsp.bassMonoHz < 20f) s.offLabel else "${dsp.bassMonoHz.roundToInt()} Hz",
                        value = if (dsp.bassMonoHz < 20f) 50f else dsp.bassMonoHz,
                        range = 50f..200f
                    ) { raw ->
                        val snapped = if (raw < 60f) 0f else ((raw / 5f).roundToInt() * 5f).coerceIn(60f, 200f)
                        playback.updateDspSettings { it.copy(bassMonoHz = snapped) }
                    }
                    if (dsp.bassMonoHz >= 20f) {
                        Text(
                            text = s.resetLabel,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = PulseTheme.Accent,
                            modifier = Modifier
                                .align(Alignment.End)
                                .clickable {
                                    playback.updateDspSettings { it.copy(bassMonoHz = 0f) }
                                }
                                .padding(top = 2.dp, bottom = 6.dp)
                        )
                    }

                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(vertical = 8.dp))

                    CompParamSlider(
                        label = s.crossfeedLabel,
                        valueText = if (dsp.crossfeedLevel < 0.005f) s.offLabel else "${(dsp.crossfeedLevel * 100f).roundToInt()}%",
                        value = dsp.crossfeedLevel,
                        range = 0f..1f
                    ) { raw ->
                        val snapped = ((raw * 20f).roundToInt() / 20f).coerceIn(0f, 1f)
                        playback.updateDspSettings { it.copy(crossfeedLevel = snapped) }
                    }
                    if (dsp.crossfeedLevel >= 0.005f) {
                        Text(
                            text = s.resetLabel,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = PulseTheme.Accent,
                            modifier = Modifier
                                .align(Alignment.End)
                                .clickable {
                                    playback.updateDspSettings { it.copy(crossfeedLevel = 0f) }
                                }
                                .padding(top = 2.dp, bottom = 6.dp)
                        )
                    }

                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(vertical = 8.dp))

                    val balanceText = when {
                        kotlin.math.abs(dsp.balanceDb) < 0.05f -> s.balanceCenterLabel
                        dsp.balanceDb > 0f -> String.format(Locale.US, "L -%.1f dB", dsp.balanceDb)
                        else -> String.format(Locale.US, "R -%.1f dB", -dsp.balanceDb)
                    }
                    CompParamSlider(
                        label = s.balanceLabel,
                        valueText = balanceText,
                        value = dsp.balanceDb,
                        range = -6f..6f
                    ) { raw ->
                        val snapped = ((raw * 2f).roundToInt() / 2f).coerceIn(-6f, 6f)
                        playback.updateDspSettings { it.copy(balanceDb = if (kotlin.math.abs(snapped) < 0.05f) 0f else snapped) }
                    }
                    if (kotlin.math.abs(dsp.balanceDb) >= 0.05f) {
                        Text(
                            text = s.resetLabel,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = PulseTheme.Accent,
                            modifier = Modifier
                                .align(Alignment.End)
                                .clickable {
                                    playback.updateDspSettings { it.copy(balanceDb = 0f) }
                                }
                                .padding(top = 2.dp, bottom = 2.dp)
                        )
                    }
                }
            }

            // Section 4: Anti-Clip Limiter
            DspSection(
                title = s.limiterSection,
                footer = s.limiterFooter
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (s.isEnglish) "Anti-Clip Limiter (-0.5 dB)" else "Анти-клип лимитер (-0.5 дБ)", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Color.White, modifier = Modifier.weight(1f))
                    Switch(
                        checked = dsp.limiterEnabled,
                        onCheckedChange = { checked ->
                            playback.updateDspSettings { it.copy(limiterEnabled = checked) }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = PulseTheme.Accent
                        )
                    )
                }

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(s.autoGainMatchLabel, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Color.White)
                        Text(s.autoGainMatchSubtitle, fontSize = 12.sp, lineHeight = 16.sp, color = PulseTheme.SecondaryText)
                    }
                    Switch(
                        checked = dsp.autoGainMatch,
                        onCheckedChange = { checked ->
                            playback.updateDspSettings { it.copy(autoGainMatch = checked) }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = PulseTheme.Accent
                        )
                    )
                }

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                val isPlaying by playback.isPlaying.collectAsStateWithLifecycle()
                OutputPeakHeadroomMeter(
                    active = isPlaying && !dsp.globalBypass,
                    label = if (s.isEnglish) "Output Peak / Headroom" else "Пик выхода / Запас",
                    setEnabled = { playback.setPeakMeterEnabled(it) },
                    readPeakDb = { playback.getOutputPeakDb() },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }

            // Section 5: Android Output Backend & Root DSP (JamesDSP / ViPER4Android / Dolby Atmos)
            DspSection(
                title = s.pulseFxCompatSection,
                footer = s.pulseFxCompatFooter
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    PulseFxCompatMode.entries.forEach { option ->
                        val selected = dsp.pulseFxCompatMode == option
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) PulseTheme.Accent else Color.Transparent)
                                .clickable {
                                    playback.updateDspSettings { it.copy(pulseFxCompatMode = option) }
                                }
                                .padding(vertical = 9.dp, horizontal = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = when (option) {
                                    PulseFxCompatMode.AUTO_BYPASS -> s.pulseFxCompatAutoBypass
                                    PulseFxCompatMode.INDEPENDENT -> s.pulseFxCompatIndependent
                                },
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                textAlign = TextAlign.Center,
                                maxLines = 1
                            )
                        }
                    }
                }
                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("PulseFX-CoreDSP-Module", fontSize = 14.sp, color = PulseTheme.SecondaryText)
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = if (pulseFxDetected) s.pulseFxStatusDetected else s.pulseFxStatusNotDetected,
                        style = PulseTheme.TechMonoStyle.copy(fontSize = 13.sp),
                        color = if (pulseFxDetected) Color(0xFF4ADE80) else PulseTheme.SecondaryText
                    )
                }
            }

            // Section 6: Android Output Backend & Root DSP (JamesDSP / ViPER4Android / Dolby Atmos)
            DspSection(
                title = s.audioOutputSection,
                footer = "${s.audioOutputFooter} AudioSessionId: ${diag.audioSessionId}."
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AudioBackendOption.entries.forEach { option ->
                        val selected = dsp.audioBackend == option
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) PulseTheme.Accent else Color.Transparent)
                                .clickable {
                                    playback.updateDspSettings { it.copy(audioBackend = option) }
                                }
                                .padding(vertical = 9.dp, horizontal = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            val optionTitle = when (option) {
                                AudioBackendOption.AUTO_AAUDIO -> if (s.isEnglish) "Auto (AAudio)" else "Авто (AAudio)"
                                AudioBackendOption.COMPAT_OPENSL_ES -> option.title
                            }
                            Text(
                                text = optionTitle,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                textAlign = TextAlign.Center,
                                maxLines = 1
                            )
                        }
                    }
                }

                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(s.engineStateLabel, fontSize = 15.sp, color = PulseTheme.SecondaryText)
                    Spacer(modifier = Modifier.weight(1f))
                    val apiName = if (diag.activeAudioApi == 1) "OpenSL ES" else "AAudio"
                    val msUnit = if (s.isEnglish) "ms" else "мс"
                    Text(
                        text = "$apiName · ${diag.hardwareSampleRate.toInt()} Hz · ${String.format(Locale.US, "%.1f", diag.actualBufferMs)} $msUnit",
                        style = PulseTheme.TechMonoStyle.copy(fontSize = 13.sp),
                        color = Color.White
                    )
                }
            }
            }
        }
    }
}

@Composable
private fun OutputPeakHeadroomMeter(
    active: Boolean,
    label: String,
    setEnabled: (Boolean) -> Unit,
    readPeakDb: () -> Float,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    // Non-delegated FloatState so 150 ms peak updates skip recomposing the outer layout & label.
    val peakDbState = remember { mutableFloatStateOf(-96f) }

    // Ultra-low-power: RT peak scan is strictly enabled only while this sheet is visible, playing & foregrounded.
    LaunchedEffect(active, lifecycleOwner) {
        if (!active) {
            setEnabled(false)
            peakDbState.floatValue = -96f
            return@LaunchedEffect
        }
        try {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                setEnabled(true)
                try {
                    while (true) {
                        val next = readPeakDb().coerceIn(-96f, 12f)
                        if (abs(next - peakDbState.floatValue) >= 0.2f) {
                            peakDbState.floatValue = next
                        }
                        delay(150L)
                    }
                } finally {
                    setEnabled(false)
                }
            }
        } finally {
            setEnabled(false)
        }
    }

    val readPeakProvider = remember(peakDbState) { { peakDbState.floatValue } }
    val trackColor = remember { Color.White.copy(alpha = 0.08f) }
    val greenColor = remember { Color(0xFF4ADE80) }
    val amberColor = remember { Color(0xFFF59E0B) }
    val redColor = remember { Color(0xFFEF4444) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            PeakDbReadoutText(readPeakDb = readPeakProvider)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .drawBehind {
                    val peak = readPeakProvider()
                    val fraction = ((peak + 36f) / 36f).coerceIn(0f, 1f)
                    val corner = CornerRadius(size.height * 0.5f, size.height * 0.5f)
                    drawRoundRect(color = trackColor, cornerRadius = corner)
                    val fillW = size.width * fraction
                    if (fillW > 0f) {
                        val barColor = when {
                            peak >= -0.5f -> redColor
                            peak >= -3.0f -> amberColor
                            else -> greenColor
                        }
                        drawRoundRect(
                            color = barColor,
                            size = Size(fillW, size.height),
                            cornerRadius = corner
                        )
                    }
                }
        )
    }
}

@Composable
private fun PeakDbReadoutText(readPeakDb: () -> Float) {
    val peakDb = readPeakDb()
    val isClip = peakDb >= -0.1f
    Text(
        text = when {
            peakDb <= -60f -> "—"
            isClip -> "CLIP"
            else -> String.format(Locale.US, "%+.1f dB", peakDb)
        },
        style = PulseTheme.TechMonoStyle.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
        color = when {
            isClip -> Color(0xFFEF4444)
            peakDb >= -3.0f -> Color(0xFFF59E0B)
            else -> Color.White.copy(alpha = 0.55f)
        }
    )
}

@Composable
private fun CompressorGainReductionMeter(
    active: Boolean,
    label: String = "Gain Reduction",
    readGrDb: () -> Float
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    // Non-delegated FloatState so 100 ms GR updates skip recomposing the outer layout & label.
    val grDbState = remember { mutableFloatStateOf(0f) }

    // Zero-idle-cost: only polls while sheet is open, params expanded, un-bypassed, playing & foregrounded.
    LaunchedEffect(active, lifecycleOwner) {
        if (!active) {
            grDbState.floatValue = 0f
            return@LaunchedEffect
        }
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val next = readGrDb().coerceIn(-24f, 0f)
                if (abs(next - grDbState.floatValue) >= 0.1f) {
                    grDbState.floatValue = next
                }
                delay(100L)
            }
        }
    }

    val readGrProvider = remember(grDbState) { { grDbState.floatValue } }
    val trackColor = remember { Color.White.opacityCompat(0.10f) }
    val accentColor = PulseTheme.Accent

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            GrDbReadoutText(readGrDb = readGrProvider)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .drawBehind {
                    val fraction = (-readGrProvider() / 24f).coerceIn(0f, 1f)
                    val corner = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    drawRoundRect(color = trackColor, cornerRadius = corner)
                    val fillW = size.width * fraction
                    if (fillW > 0f) {
                        drawRoundRect(
                            color = accentColor,
                            topLeft = Offset(size.width - fillW, 0f),
                            size = Size(fillW, size.height),
                            cornerRadius = corner
                        )
                    }
                }
        )
    }
}

@Composable
private fun GrDbReadoutText(readGrDb: () -> Float) {
    val grDb = readGrDb()
    Text(
        text = String.format(Locale.US, "%.1f dB", grDb),
        style = PulseTheme.TechMonoStyle.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
        color = if (grDb <= -0.5f) PulseTheme.Accent else Color.White.copy(alpha = 0.5f)
    )
}

private fun Color.opacityCompat(alpha: Float): Color = this.copy(alpha = alpha)

@Composable
private fun CompParamSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color.White)
            Spacer(modifier = Modifier.weight(1f))
            Text(valueText, style = PulseTheme.TechMonoStyle, color = PulseTheme.SecondaryText)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = PulseTheme.Accent,
                inactiveTrackColor = Color.White.copy(alpha = 0.16f)
            )
        )
    }
}

@Composable
private fun DspSection(
    title: String,
    footer: String? = null,
    content: @Composable () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Bold,
            color = PulseTheme.SecondaryText,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(PulseTheme.SettingsCardSurface)
                .oledCardBorder(16.dp)
        ) {
            content()
        }
        if (footer != null) {
            Text(
                text = footer,
                fontSize = 12.5.sp,
                color = PulseTheme.TertiaryText,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
        }
    }
}

@Composable
private fun StepPill(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(PulseTheme.Accent.copy(alpha = 0.16f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = PulseTheme.TechMonoStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
            color = PulseTheme.Accent
        )
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.EqPresetChip(title: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .weight(1f)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.10f))
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(title, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
    }
}
