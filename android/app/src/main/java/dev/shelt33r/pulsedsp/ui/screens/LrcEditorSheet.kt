package dev.shelt33r.pulsedsp.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Forward5
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shelt33r.pulsedsp.audio.PlaybackController
import dev.shelt33r.pulsedsp.library.Track
import dev.shelt33r.pulsedsp.lyrics.LyricLine
import dev.shelt33r.pulsedsp.lyrics.LyricsManager
import dev.shelt33r.pulsedsp.ui.theme.LocalStrings
import dev.shelt33r.pulsedsp.ui.theme.PulseBaseTextStyle
import dev.shelt33r.pulsedsp.ui.theme.PulseTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LrcEditorSheet(
    track: Track,
    playback: PlaybackController,
    lyricsManager: LyricsManager,
    onImportLrc: () -> Unit,
    onDismiss: () -> Unit
) {
    val s = LocalStrings.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val currentTime by playback.currentTimeSec.collectAsState()
    val isPlaying by playback.isPlaying.collectAsState()

    val lines = remember(track.id) {
        mutableStateListOf<LyricLine>().apply {
            addAll(lyricsManager.currentLinesForEditing())
            if (isEmpty()) add(LyricLine(timeMs = null, text = ""))
        }
    }
    var selectedIndex by remember { mutableIntStateOf(0) }

    val currentMs = (currentTime * 1000.0).toLong().coerceAtLeast(0L)
    val currentStamp = LyricLine.formatTimestampMs(currentMs)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PulseTheme.Background,
        modifier = Modifier.statusBarsPadding(),
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .navigationBarsPadding()
        ) {
            // Top bar: Cancel, Title, Import, Save
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (s.isEnglish) "Cancel" else "Отмена",
                    color = PulseTheme.SecondaryText,
                    fontSize = 16.sp,
                    modifier = Modifier
                        .clickable(onClick = onDismiss)
                        .padding(6.dp)
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(s.lrcEditor, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.weight(1f))
                IconButton(onClick = onImportLrc, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = s.importLrc, tint = Color.White)
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = s.save,
                    color = PulseTheme.Accent,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clickable {
                            lyricsManager.saveLrc(lines.toList(), track)
                            onDismiss()
                        }
                        .padding(6.dp)
                )
            }

            // Mini transport bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF18181B))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                IconButton(onClick = { playback.seekToSeconds((currentTime - 3.0).coerceAtLeast(0.0)) }) {
                    Icon(Icons.Rounded.Replay5, contentDescription = "-3с", tint = Color.White)
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(PulseTheme.Accent)
                        .clickable { playback.togglePlayPause() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color.White
                    )
                }
                IconButton(onClick = { playback.seekToSeconds(currentTime + 3.0) }) {
                    Icon(Icons.Rounded.Forward5, contentDescription = "+3с", tint = Color.White)
                }

                Spacer(modifier = Modifier.weight(1f))

                Text(
                    text = currentStamp,
                    style = PulseTheme.TechMonoStyle.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(PulseTheme.CardSurface)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            // Editable lines
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                itemsIndexed(lines, key = { _, item -> item.id }) { idx, line ->
                    val isSelected = idx == selectedIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (isSelected) Color.White.copy(alpha = 0.06f) else Color.Transparent)
                            .clickable { selectedIndex = idx }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (line.timeMs != null) line.formattedTimestamp else "[--:--.--]",
                            style = PulseTheme.TechMonoStyle.copy(fontSize = 12.5.sp),
                            color = if (isSelected) PulseTheme.Accent else PulseTheme.SecondaryText,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (isSelected) PulseTheme.Accent.copy(alpha = 0.18f)
                                    else Color.White.copy(alpha = 0.06f)
                                )
                                .clickable { selectedIndex = idx }
                                .padding(horizontal = 7.dp, vertical = 5.dp)
                        )

                        Spacer(modifier = Modifier.width(10.dp))

                        BasicTextField(
                            value = line.text,
                            onValueChange = { updated ->
                                selectedIndex = idx
                                lines[idx] = line.copy(text = updated)
                            },
                            textStyle = PulseBaseTextStyle.copy(color = Color.White, fontSize = 15.sp),
                            cursorBrush = SolidColor(PulseTheme.Accent),
                            modifier = Modifier.weight(1f),
                            decorationBox = { inner ->
                                if (line.text.isEmpty()) {
                                    Text(s.lineTextHint, color = PulseTheme.TertiaryText, fontSize = 15.sp)
                                }
                                inner()
                            }
                        )

                        IconButton(
                            onClick = {
                                lines.removeAt(idx)
                                if (lines.isEmpty()) lines.add(LyricLine(timeMs = null, text = ""))
                                selectedIndex = selectedIndex.coerceIn(0, lines.lastIndex)
                            },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Удалить",
                                tint = PulseTheme.TertiaryText,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            // Bottom bar: + and "Вставить таймкод"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF18181B))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(PulseTheme.CardSurface)
                        .clickable {
                            lines.add(LyricLine(timeMs = null, text = ""))
                            selectedIndex = lines.lastIndex
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = s.addLine, tint = Color.White)
                }

                Button(
                    onClick = {
                        if (selectedIndex in lines.indices) {
                            lines[selectedIndex] = lines[selectedIndex].copy(timeMs = currentMs)
                            if (selectedIndex + 1 < lines.size) {
                                selectedIndex += 1
                            }
                        }
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = PulseTheme.Accent),
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                ) {
                    Icon(Icons.Rounded.Schedule, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${s.insertTimecode} $currentStamp",
                        style = PulseTheme.TechMonoStyle.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                        color = Color.White
                    )
                }
            }
        }
    }
}
