package dev.shelt33r.pulsedsp.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.ui.platform.LocalContext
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Forward5
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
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
    val isPlaying by playback.isPlaying.collectAsState()

    val lines = remember(track.id) {
        mutableStateListOf<LyricLine>().apply {
            addAll(lyricsManager.currentLinesForEditing())
            if (isEmpty()) add(LyricLine(timeMs = null, text = ""))
        }
    }
    var selectedIndex by remember { mutableIntStateOf(0) }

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
                IconButton(onClick = { playback.seekToSeconds((playback.currentTimeSec.value - 3.0).coerceAtLeast(0.0)) }) {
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
                IconButton(onClick = { playback.seekToSeconds(playback.currentTimeSec.value + 3.0) }) {
                    Icon(Icons.Rounded.Forward5, contentDescription = "+3с", tint = Color.White)
                }

                Spacer(modifier = Modifier.weight(1f))

                LiveTimestampChip(playback = playback)
            }

            // Global LRC timing offset controls (non-destructive, persisted per track)
            val offsetsMap by lyricsManager.lyricsOffsets.collectAsState()
            val offsetMs = offsetsMap[track.id] ?: 0
            val offsetText = if (offsetMs == 0) {
                "0.0s"
            } else {
                String.format(java.util.Locale.US, "%+.1fs", offsetMs / 1000.0)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF141416))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (s.isEnglish) "Timing offset" else "Сдвиг тайминга",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = PulseTheme.SecondaryText
                )
                Spacer(modifier = Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable { lyricsManager.adjustOffset(track.id, -100) }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text("−0.1s", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    text = offsetText,
                    style = PulseTheme.TechMonoStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                    color = if (offsetMs == 0) Color.White.copy(alpha = 0.8f) else PulseTheme.Accent
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable { lyricsManager.adjustOffset(track.id, 100) }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text("+0.1s", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }
                if (offsetMs != 0) {
                    val context = LocalContext.current
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(PulseTheme.Accent)
                            .clickable {
                                val shifted = lines.map { line ->
                                    val t = line.timeMs ?: return@map line
                                    val shiftedWords = line.words?.map { w ->
                                        w.copy(timeMs = (w.timeMs - offsetMs).coerceAtLeast(0L))
                                    }
                                    line.copy(
                                        timeMs = (t - offsetMs).coerceAtLeast(0L),
                                        words = shiftedWords
                                    )
                                }
                                lines.clear()
                                lines.addAll(shifted)
                                lyricsManager.saveLrc(shifted, track)
                                lyricsManager.resetOffset(track.id)
                                Toast.makeText(context, s.offsetSavedToLrc, Toast.LENGTH_SHORT).show()
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    ) {
                        Text(s.saveOffsetToLrc, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }

                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.12f))
                            .clickable { lyricsManager.resetOffset(track.id) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            // Editable lines with live playback sync preview (respects timing offset and output latency)
            val anchor by playback.playbackAnchor.collectAsState()
            val playingIndex by androidx.compose.runtime.produceState(
                initialValue = -1,
                key1 = playback,
                key2 = offsetMs,
                key3 = anchor
            ) {
                playback.currentTimeSec.collect { sec ->
                    val rate = anchor.playbackRate.coerceIn(0.50f, 2.00f)
                    val latencySourceMs = if (anchor.isPlaying) {
                        (anchor.outputLatencyMs.coerceIn(0.0, 1500.0) * rate).toLong()
                    } else {
                        0L
                    }
                    val effectiveMs = ((sec * 1000.0).toLong().coerceAtLeast(0L) - latencySourceMs + offsetMs).coerceAtLeast(0L)
                    var best = -1
                    for (i in lines.indices) {
                        val t = lines[i].timeMs
                        if (t != null && t <= effectiveMs) {
                            best = i
                        }
                    }
                    if (value != best) {
                        value = best
                    }
                }
            }
            val listState = rememberLazyListState()
            androidx.compose.runtime.LaunchedEffect(playingIndex, isPlaying) {
                if (isPlaying && playingIndex in lines.indices) {
                    val alreadyVisible = listState.layoutInfo.visibleItemsInfo.any { it.index == playingIndex }
                    if (!alreadyVisible) {
                        listState.scrollToItem(playingIndex)
                    }
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                itemsIndexed(
                    items = lines,
                    key = { _, item -> item.id },
                    contentType = { _, _ -> "lrc_line" }
                ) { idx, line ->
                    val isSelected = idx == selectedIndex
                    val isPlayingLine = idx == playingIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                when {
                                    isPlayingLine -> PulseTheme.Accent.copy(alpha = 0.16f)
                                    isSelected -> Color.White.copy(alpha = 0.06f)
                                    else -> Color.Transparent
                                }
                            )
                            .clickable { selectedIndex = idx }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (line.timeMs != null) line.formattedTimestamp else "[--:--.--]",
                            style = PulseTheme.TechMonoStyle.copy(
                                fontSize = 12.5.sp,
                                fontWeight = if (isPlayingLine) FontWeight.Bold else FontWeight.Normal
                            ),
                            color = when {
                                isPlayingLine -> Color.White
                                isSelected -> PulseTheme.Accent
                                else -> PulseTheme.SecondaryText
                            },
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    when {
                                        isPlayingLine -> PulseTheme.Accent
                                        isSelected -> PulseTheme.Accent.copy(alpha = 0.18f)
                                        else -> Color.White.copy(alpha = 0.06f)
                                    }
                                )
                                .clickable {
                                    selectedIndex = idx
                                    line.timeMs?.let { t ->
                                        val seekMs = (t - offsetMs).coerceAtLeast(0L)
                                        playback.seekToSeconds(seekMs / 1000.0)
                                    }
                                }
                                .padding(horizontal = 7.dp, vertical = 5.dp)
                        )

                        Spacer(modifier = Modifier.width(10.dp))

                        BasicTextField(
                            value = line.text,
                            onValueChange = { updated ->
                                selectedIndex = idx
                                if (updated != line.text) {
                                    lines[idx] = line.copy(text = updated, words = null)
                                }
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
                            val currentAnchor = playback.playbackAnchor.value
                            val rate = currentAnchor.playbackRate.coerceIn(0.50f, 2.00f)
                            val latencySourceMs = if (currentAnchor.isPlaying) {
                                (currentAnchor.outputLatencyMs.coerceIn(0.0, 1500.0) * rate).toLong()
                            } else {
                                0L
                            }
                            val currentMs = ((playback.currentTimeSec.value * 1000.0).toLong() - latencySourceMs).coerceAtLeast(0L)
                            val currentLine = lines[selectedIndex]
                            val oldMs = currentLine.timeMs
                            val shiftedWords = if (oldMs != null && currentLine.words != null) {
                                val delta = currentMs - oldMs
                                currentLine.words.map { w ->
                                    w.copy(timeMs = (w.timeMs + delta).coerceAtLeast(0L))
                                }
                            } else {
                                currentLine.words
                            }
                            lines[selectedIndex] = currentLine.copy(
                                timeMs = currentMs,
                                words = shiftedWords
                            )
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
                    LiveInsertTimecodeLabel(prefix = s.insertTimecode, playback = playback)
                }
            }
        }
    }
}

@Composable
private fun LiveTimestampChip(playback: PlaybackController) {
    val currentTime by playback.currentTimeSec.collectAsState()
    val currentMs = (currentTime * 1000.0).toLong().coerceAtLeast(0L)
    Text(
        text = LyricLine.formatTimestampMs(currentMs),
        style = PulseTheme.TechMonoStyle.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
        color = Color.White,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(PulseTheme.CardSurface)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    )
}

@Composable
private fun LiveInsertTimecodeLabel(prefix: String, playback: PlaybackController) {
    val currentTime by playback.currentTimeSec.collectAsState()
    val currentMs = (currentTime * 1000.0).toLong().coerceAtLeast(0L)
    Text(
        text = "$prefix ${LyricLine.formatTimestampMs(currentMs)}",
        style = PulseTheme.TechMonoStyle.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
        color = Color.White
    )
}
