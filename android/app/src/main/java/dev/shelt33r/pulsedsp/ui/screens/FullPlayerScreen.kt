package dev.shelt33r.pulsedsp.ui.screens

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.provider.Settings
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.shelt33r.pulsedsp.audio.PlaybackController
import dev.shelt33r.pulsedsp.audio.RepeatMode
import dev.shelt33r.pulsedsp.library.LibraryManager
import dev.shelt33r.pulsedsp.library.Track
import dev.shelt33r.pulsedsp.lyrics.LyricLine
import dev.shelt33r.pulsedsp.lyrics.LyricsManager
import dev.shelt33r.pulsedsp.lyrics.LyricsState
import dev.shelt33r.pulsedsp.ui.components.ArtworkImage
import dev.shelt33r.pulsedsp.ui.components.StaticBlurredBackdrop
import dev.shelt33r.pulsedsp.ui.theme.DSPKnobIcon
import dev.shelt33r.pulsedsp.ui.theme.PulseTheme
import kotlin.math.abs

enum class PlayerDisplayMode {
    ARTWORK,
    LYRICS,
    QUEUE
}

@Composable
fun FullPlayerScreen(
    library: LibraryManager,
    playback: PlaybackController,
    lyricsManager: LyricsManager,
    onDismiss: () -> Unit,
    onOpenDSP: () -> Unit,
    onOpenLrcEditor: (Track) -> Unit,
    onImportLrc: () -> Unit
) {
    val track by playback.currentTrack.collectAsState()
    val isPlaying by playback.isPlaying.collectAsState()
    var displayMode by remember { mutableStateOf(PlayerDisplayMode.ARTWORK) }
    var accentColor by remember { mutableStateOf(PulseTheme.Accent) }
    var showOutputPicker by remember { mutableStateOf(false) }
    var lyricsMenuExpanded by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        StaticBlurredBackdrop(
            library = library,
            track = track,
            onAccentColor = { accentColor = it }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top bar: Close (v) + Grabber + optional Lyrics Menu
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Свернуть",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                Box(
                    modifier = Modifier
                        .width(40.dp)
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.35f))
                )

                Spacer(modifier = Modifier.weight(1f))

                if (displayMode == PlayerDisplayMode.LYRICS) {
                    Box {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.14f))
                                .clickable { lyricsMenuExpanded = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.MoreHoriz, contentDescription = "Текст", tint = Color.White, modifier = Modifier.size(20.dp))
                        }

                        DropdownMenu(
                            expanded = lyricsMenuExpanded,
                            onDismissRequest = { lyricsMenuExpanded = false },
                            containerColor = PulseTheme.ElevatedSurface
                        ) {
                            track?.let { t ->
                                DropdownMenuItem(
                                    text = { Text("Редактор .lrc", color = Color.White) },
                                    leadingIcon = { Icon(Icons.Rounded.FormatQuote, null, tint = Color.White) },
                                    onClick = {
                                        lyricsMenuExpanded = false
                                        onOpenLrcEditor(t)
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Импортировать .lrc", color = Color.White) },
                                leadingIcon = { Icon(Icons.Rounded.UploadFile, null, tint = Color.White) },
                                onClick = {
                                    lyricsMenuExpanded = false
                                    onImportLrc()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Найти текст заново", color = Color.White) },
                                leadingIcon = { Icon(Icons.Rounded.Refresh, null, tint = Color.White) },
                                onClick = {
                                    lyricsMenuExpanded = false
                                    lyricsManager.loadLyrics(track, forceNetworkRetry = true)
                                }
                            )
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.size(36.dp))
                }
            }

            // Main content area
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when (displayMode) {
                    PlayerDisplayMode.ARTWORK -> ArtworkModeContent(
                        library = library,
                        track = track,
                        isPlaying = isPlaying,
                        onToggleFavorite = { track?.let { library.toggleFavorite(it) } },
                        onOpenLrcEditor = { track?.let(onOpenLrcEditor) },
                        onImportLrc = onImportLrc,
                        onOpenDSP = onOpenDSP
                    )
                    PlayerDisplayMode.LYRICS -> LyricsModeContent(
                        playback = playback,
                        lyricsManager = lyricsManager,
                        onOpenEditor = { track?.let(onOpenLrcEditor) },
                        onRetrySearch = { lyricsManager.loadLyrics(track, forceNetworkRetry = true) }
                    )
                    PlayerDisplayMode.QUEUE -> QueueModeContent(
                        library = library,
                        playback = playback
                    )
                }
            }

            // Bottom shared controls bar
            PlayerControlsBar(
                playback = playback,
                accentColor = accentColor,
                displayMode = displayMode,
                onToggleLyrics = {
                    displayMode = if (displayMode == PlayerDisplayMode.LYRICS) PlayerDisplayMode.ARTWORK else PlayerDisplayMode.LYRICS
                },
                onOpenOutputPicker = { showOutputPicker = true },
                onOpenDSP = onOpenDSP,
                onToggleQueue = {
                    displayMode = if (displayMode == PlayerDisplayMode.QUEUE) PlayerDisplayMode.ARTWORK else PlayerDisplayMode.QUEUE
                }
            )
        }
    }

    if (showOutputPicker) {
        AudioOutputRouteDialog(onDismiss = { showOutputPicker = false })
    }
}

@Composable
private fun ArtworkModeContent(
    library: LibraryManager,
    track: Track?,
    isPlaying: Boolean,
    onToggleFavorite: () -> Unit,
    onOpenLrcEditor: () -> Unit,
    onImportLrc: () -> Unit,
    onOpenDSP: () -> Unit
) {
    val scale by animateFloatAsState(
        targetValue = if (isPlaying) 1.0f else 0.88f,
        animationSpec = spring(
            dampingRatio = 0.78f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "artworkScale"
    )
    var moreMenuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.weight(1f))

        ArtworkImage(
            library = library,
            track = track,
            cornerRadius = 16.dp,
            modifier = Modifier
                .widthIn(max = 340.dp)
                .fillMaxWidth()
                .aspectRatio(1f)
                .scale(scale)
                .shadow(if (isPlaying) 24.dp else 10.dp, RoundedCornerShape(16.dp))
        )

        Spacer(modifier = Modifier.weight(1f))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track?.title ?: "Нет трека",
                    style = PulseTheme.PlayerTitleStyle,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = track?.artist ?: "",
                    style = PulseTheme.PlayerSubtitleStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (track != null) {
                Spacer(modifier = Modifier.width(12.dp))

                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable(onClick = onToggleFavorite),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (track.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = "Избранное",
                        tint = if (track.isFavorite) PulseTheme.Accent else Color.White,
                        modifier = Modifier.size(19.dp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Box {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable { moreMenuExpanded = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreHoriz,
                            contentDescription = "Ещё",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    DropdownMenu(
                        expanded = moreMenuExpanded,
                        onDismissRequest = { moreMenuExpanded = false },
                        containerColor = PulseTheme.ElevatedSurface
                    ) {
                        DropdownMenuItem(
                            text = { Text("Редактор .lrc", color = Color.White) },
                            leadingIcon = { Icon(Icons.Rounded.FormatQuote, null, tint = Color.White) },
                            onClick = {
                                moreMenuExpanded = false
                                onOpenLrcEditor()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Импортировать .lrc", color = Color.White) },
                            leadingIcon = { Icon(Icons.Rounded.UploadFile, null, tint = Color.White) },
                            onClick = {
                                moreMenuExpanded = false
                                onImportLrc()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("DSP и Эффекты", color = Color.White) },
                            leadingIcon = { Icon(Icons.Rounded.Tune, null, tint = Color.White) },
                            onClick = {
                                moreMenuExpanded = false
                                onOpenDSP()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsModeContent(
    playback: PlaybackController,
    lyricsManager: LyricsManager,
    onOpenEditor: () -> Unit,
    onRetrySearch: () -> Unit
) {
    val state by lyricsManager.state.collectAsState()
    val currentTimeSec by playback.currentTimeSec.collectAsState()

    when (val s = state) {
        is LyricsState.Idle -> EmptyLyricsView("Нет активного трека", onRetrySearch, onOpenEditor)
        is LyricsState.Loading -> {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator(color = Color.White, modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                Spacer(modifier = Modifier.height(12.dp))
                Text("Поиск текста песни...", fontSize = 15.sp, color = Color.White.copy(alpha = 0.7f))
            }
        }
        is LyricsState.Synced -> SyncedLyricsList(
            lines = s.lines,
            currentTimeSec = currentTimeSec,
            onSeekSeconds = { playback.seekToSeconds(it) }
        )
        is LyricsState.Plain -> {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = s.text,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White.copy(alpha = 0.9f),
                    textAlign = TextAlign.Center,
                    lineHeight = 29.sp
                )
            }
        }
        is LyricsState.NotFound -> EmptyLyricsView("Текст песни не найден", onRetrySearch, onOpenEditor)
    }
}

@Composable
private fun SyncedLyricsList(
    lines: List<LyricLine>,
    currentTimeSec: Double,
    onSeekSeconds: (Double) -> Unit
) {
    val currentMs = (currentTimeSec * 1000.0).toLong()
    val activeIndex = remember(lines, currentMs) {
        var best = -1
        for (i in lines.indices) {
            val ms = lines[i].timeMs
            if (ms != null && ms <= currentMs) {
                best = i
            }
        }
        best
    }

    val listState = rememberLazyListState()
    val lifecycleOwner = LocalLifecycleOwner.current

    // Auto-scroll strictly only while Activity is STARTED (zero background work)
    LaunchedEffect(activeIndex) {
        if (activeIndex >= 0 && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            listState.animateScrollToItem(
                index = activeIndex,
                scrollOffset = -180
            )
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 48.dp, horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        itemsIndexed(lines, key = { idx, item -> "${idx}_${item.id}" }) { index, line ->
            val isActive = index == activeIndex
            val distance = if (activeIndex >= 0) abs(index - activeIndex) else 3
            val alpha = when {
                isActive -> 1.0f
                distance == 1 -> 0.55f
                distance == 2 -> 0.34f
                else -> 0.18f
            }

            Text(
                text = line.text.ifBlank { "•••" },
                fontSize = if (isActive) 24.sp else 20.sp,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
                color = Color.White.copy(alpha = alpha),
                textAlign = TextAlign.Center,
                lineHeight = if (isActive) 30.sp else 26.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        line.timeSeconds?.let(onSeekSeconds)
                    }
            )
        }
    }
}

@Composable
private fun EmptyLyricsView(
    message: String,
    onRetrySearch: () -> Unit,
    onOpenEditor: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Rounded.FormatQuote,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.5f),
            modifier = Modifier.size(42.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(message, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.85f))
        Spacer(modifier = Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = onRetrySearch,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.16f))
            ) {
                Text("Повторить поиск", color = Color.White, fontWeight = FontWeight.SemiBold)
            }
            Button(
                onClick = onOpenEditor,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = PulseTheme.Accent)
            ) {
                Text("Редактор .lrc", color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun QueueModeContent(
    library: LibraryManager,
    playback: PlaybackController
) {
    val queue by playback.queue.collectAsState()
    val currentIndex by playback.currentIndex.collectAsState()
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) {
        if (currentIndex in queue.indices) {
            listState.scrollToItem(currentIndex)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        itemsIndexed(queue, key = { idx, t -> "${idx}_${t.id}" }) { index, item ->
            val isActive = index == currentIndex
            var reorderMenu by remember { mutableStateOf(false) }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (isActive) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                    .clickable { playback.jumpToQueueIndex(index) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ArtworkImage(
                    library = library,
                    track = item,
                    cornerRadius = 8.dp,
                    modifier = Modifier.size(46.dp)
                )

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = item.title,
                            fontSize = 16.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isActive) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.9f),
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                    Text(
                        text = item.artist,
                        fontSize = 14.sp,
                        color = PulseTheme.SecondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Box {
                    IconButton(onClick = { reorderMenu = true }, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.DragHandle,
                            contentDescription = "Переместить",
                            tint = Color.White.copy(alpha = 0.45f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = reorderMenu,
                        onDismissRequest = { reorderMenu = false },
                        containerColor = PulseTheme.ElevatedSurface
                    ) {
                        if (index > 0) {
                            DropdownMenuItem(
                                text = { Text("Переместить выше", color = Color.White) },
                                leadingIcon = { Icon(Icons.Rounded.ArrowUpward, null, tint = Color.White) },
                                onClick = {
                                    reorderMenu = false
                                    playback.moveQueueItem(index, index - 1)
                                }
                            )
                        }
                        if (index + 1 < queue.size) {
                            DropdownMenuItem(
                                text = { Text("Переместить ниже", color = Color.White) },
                                leadingIcon = { Icon(Icons.Rounded.ArrowDownward, null, tint = Color.White) },
                                onClick = {
                                    reorderMenu = false
                                    playback.moveQueueItem(index, index + 1)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerControlsBar(
    playback: PlaybackController,
    accentColor: Color,
    displayMode: PlayerDisplayMode,
    onToggleLyrics: () -> Unit,
    onOpenOutputPicker: () -> Unit,
    onOpenDSP: () -> Unit,
    onToggleQueue: () -> Unit
) {
    val currentTrack by playback.currentTrack.collectAsState()
    val currentTime by playback.currentTimeSec.collectAsState()
    val duration by playback.durationSec.collectAsState()
    val isPlaying by playback.isPlaying.collectAsState()
    val isShuffle by playback.isShuffleEnabled.collectAsState()
    val repeatMode by playback.repeatMode.collectAsState()

    var isDragging by remember { mutableStateOf(false) }
    var dragSeconds by remember { mutableDoubleStateOf(0.0) }

    val totalDuration = maxOf(0.1, if (duration > 0.0) duration else (currentTrack?.durationSec ?: 0.1))
    val shownTime = if (isDragging) dragSeconds else currentTime
    val pct = (shownTime / totalDuration).toFloat().coerceIn(0f, 1f)
    val techLabel = currentTrack?.technicalSummary ?: "PCM"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Custom thin draggable progress bar + technical readout
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp)
                    .pointerInput(totalDuration) {
                        detectTapGestures { offset ->
                            val ratio = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            playback.seekToSeconds(ratio * totalDuration)
                        }
                    }
                    .pointerInput(totalDuration) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                isDragging = true
                                val ratio = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                dragSeconds = ratio * totalDuration
                            },
                            onHorizontalDrag = { change, _ ->
                                val ratio = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                                dragSeconds = ratio * totalDuration
                            },
                            onDragEnd = {
                                playback.seekToSeconds(dragSeconds)
                                isDragging = false
                            },
                            onDragCancel = { isDragging = false }
                        )
                    },
                contentAlignment = Alignment.CenterStart
            ) {
                val barHeight = if (isDragging) 7.dp else 4.5.dp
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(barHeight)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.22f))
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(pct.coerceAtLeast(0.01f))
                        .height(barHeight)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.95f))
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = Track.formatDuration(shownTime),
                    style = PulseTheme.TechMonoStyle,
                    color = Color.White.copy(alpha = 0.75f)
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = techLabel,
                    style = PulseTheme.TechMonoStyle,
                    color = Color.White.copy(alpha = 0.65f)
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = Track.formatRemaining(totalDuration - shownTime),
                    style = PulseTheme.TechMonoStyle,
                    color = Color.White.copy(alpha = 0.75f)
                )
            }
        }

        // Transport row: Shuffle, Prev, Play/Pause, Next, Repeat
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { playback.toggleShuffle() }, modifier = Modifier.size(44.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Shuffle,
                    contentDescription = "Перемешать",
                    tint = if (isShuffle) PulseTheme.Accent else Color.White.copy(alpha = 0.75f),
                    modifier = Modifier.size(22.dp)
                )
            }

            IconButton(onClick = { playback.previousTrack() }, modifier = Modifier.size(54.dp)) {
                Icon(
                    imageVector = Icons.Rounded.FastRewind,
                    contentDescription = "Назад",
                    tint = Color.White,
                    modifier = Modifier.size(38.dp)
                )
            }

            IconButton(onClick = { playback.togglePlayPause() }, modifier = Modifier.size(66.dp)) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) "Пауза" else "Играть",
                    tint = Color.White,
                    modifier = Modifier.size(50.dp)
                )
            }

            IconButton(onClick = { playback.nextTrack() }, modifier = Modifier.size(54.dp)) {
                Icon(
                    imageVector = Icons.Rounded.FastForward,
                    contentDescription = "Вперёд",
                    tint = Color.White,
                    modifier = Modifier.size(38.dp)
                )
            }

            IconButton(onClick = { playback.cycleRepeatMode() }, modifier = Modifier.size(44.dp)) {
                Icon(
                    imageVector = if (repeatMode == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    contentDescription = "Повтор",
                    tint = if (repeatMode != RepeatMode.OFF) PulseTheme.Accent else Color.White.copy(alpha = 0.75f),
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        // Bottom 4-button action row: Lyrics, Output Route, DSP Knob, Queue
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val lyricsActive = displayMode == PlayerDisplayMode.LYRICS
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (lyricsActive) Color.White else Color.Transparent)
                    .clickable(onClick = onToggleLyrics),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.FormatQuote,
                    contentDescription = "Текст песни",
                    tint = if (lyricsActive) Color.Black else Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(22.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onOpenOutputPicker),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Headphones,
                    contentDescription = "Вывод звука",
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(22.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onOpenDSP),
                contentAlignment = Alignment.Center
            ) {
                DSPKnobIcon(size = 22.dp, color = Color.White.copy(alpha = 0.9f))
            }

            val queueActive = displayMode == PlayerDisplayMode.QUEUE
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (queueActive) Color.White else Color.Transparent)
                    .clickable(onClick = onToggleQueue),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.FormatListBulleted,
                    contentDescription = "Очередь",
                    tint = if (queueActive) Color.Black else Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
private fun AudioOutputRouteDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val outputs = remember {
        audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter {
            it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF1A1A1E))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Устройство вывода звука",
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )

            outputs.forEach { device ->
                val isExternal = device.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                val label = when (device.type) {
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Динамик телефона"
                    AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Проводные наушники"
                    AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB DAC / Гарнитура"
                    else -> device.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Bluetooth аудио"
                }
                val icon = when {
                    device.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> Icons.Rounded.PhoneAndroid
                    device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || device.type == AudioDeviceInfo.TYPE_BLE_HEADSET -> Icons.Rounded.BluetoothAudio
                    else -> Icons.Rounded.Speaker
                }
                val isPreferred = isExternal || outputs.none { it.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isPreferred) Color.White.copy(alpha = 0.88f) else Color.White.copy(alpha = 0.08f))
                        .clickable { onDismiss() }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (isPreferred) Color.Black else Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = label,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isPreferred) Color.Black else Color.White,
                        modifier = Modifier.weight(1f)
                    )
                    if (isPreferred) {
                        Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                    }
                }
            }

            Button(
                onClick = {
                    context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                    onDismiss()
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = PulseTheme.ElevatedSurface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Настройки Bluetooth", color = PulseTheme.Accent, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
