package dev.shelt33r.pulsedsp.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shelt33r.pulsedsp.BuildConfig
import dev.shelt33r.pulsedsp.audio.PlaybackController
import dev.shelt33r.pulsedsp.library.LibraryManager
import dev.shelt33r.pulsedsp.ui.theme.PulseFontOption
import dev.shelt33r.pulsedsp.ui.theme.PulseTheme
import dev.shelt33r.pulsedsp.ui.theme.UiPreferencesManager
import dev.shelt33r.pulsedsp.ui.theme.toFontFamily
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    library: LibraryManager,
    playback: PlaybackController,
    uiPreferences: UiPreferencesManager,
    onOpenFolderPicker: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val folders by library.folders.collectAsState()
    val tracks by library.tracks.collectAsState()
    val diag by playback.diagnostics.collectAsState()
    val selectedFont by uiPreferences.fontOption.collectAsState()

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
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Настройки", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "Готово",
                    color = PulseTheme.Accent,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clickable(onClick = onDismiss)
                        .padding(6.dp)
                )
            }

            // Font Switcher
            SettingsCard(title = "Шрифт") {
                PulseFontOption.entries.forEachIndexed { index, option ->
                    if (index > 0) {
                        HorizontalDivider(
                            color = PulseTheme.DividerColor,
                            modifier = Modifier.padding(start = 16.dp)
                        )
                    }
                    FontOptionRow(
                        option = option,
                        isSelected = option == selectedFont,
                        onSelect = { uiPreferences.setFontOption(option) }
                    )
                }
            }

            // Library & Folders
            SettingsCard(title = "Медиатека и папки") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenFolderPicker)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.CreateNewFolder, null, tint = PulseTheme.Accent, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("Добавить папку с музыкой (SAF)", fontSize = 15.5.sp, color = PulseTheme.Accent, fontWeight = FontWeight.Bold)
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
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Убрать", tint = PulseTheme.TertiaryText, modifier = Modifier.size(18.dp))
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
                    Text("Пересканировать медиатеку", fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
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
                    Text("Очистить кэш обложек", fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF87171))
                }
            }

            // Engine Diagnostics
            SettingsCard(title = "Аудиодвижок (C++17 CoreDSP + Oboe)") {
                val apiName = if (diag.activeAudioApi == 1) "OpenSL ES (Legacy)" else "AAudio (Auto)"
                InfoRow("Движок", "Google Oboe + NDK AMediaCodec")
                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                InfoRow("Аудио-бэкенд", apiName)
                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                InfoRow("Частота вывода", "${diag.hardwareSampleRate.toInt()} Hz")
                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                InfoRow("Текущий буфер I/O", String.format(Locale.US, "%.1f мс", diag.actualBufferMs))
                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                InfoRow("AudioSessionId", "${diag.audioSessionId}")
                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                InfoRow("Треков в базе Room", "${tracks.size}")
            }

            SettingsCard(title = "О приложении") {
                InfoRow("Версия", "PulseDSP ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                InfoRow("Application ID", BuildConfig.APPLICATION_ID)
            }
        }
    }
}

@Composable
private fun FontOptionRow(
    option: PulseFontOption,
    isSelected: Boolean,
    onSelect: () -> Unit
) {
    val previewFamily = remember(option) { option.toFontFamily() }
    val sampleText = remember(previewFamily) {
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.85f))) {
                append("Главная")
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
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = option.title,
                fontFamily = previewFamily,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Bold,
                color = if (isSelected) PulseTheme.Accent else Color.White
            )
            Text(
                text = option.subtitle,
                fontFamily = previewFamily,
                fontSize = 12.5.sp,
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
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = PulseTheme.SecondaryText,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF1E1E22))
        ) {
            content()
        }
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
