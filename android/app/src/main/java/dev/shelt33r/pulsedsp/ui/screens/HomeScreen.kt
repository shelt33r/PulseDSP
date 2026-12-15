package dev.shelt33r.pulsedsp.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shelt33r.pulsedsp.R
import dev.shelt33r.pulsedsp.audio.PlaybackController
import dev.shelt33r.pulsedsp.library.LibraryManager
import dev.shelt33r.pulsedsp.library.Track
import dev.shelt33r.pulsedsp.ui.components.ArtworkImage
import dev.shelt33r.pulsedsp.ui.components.ScanProgressCard
import dev.shelt33r.pulsedsp.ui.theme.PulseTheme

@Composable
fun HomeScreen(
    library: LibraryManager,
    playback: PlaybackController,
    bottomContentPadding: androidx.compose.ui.unit.Dp,
    onOpenSettings: () -> Unit,
    onOpenFolderPicker: () -> Unit,
    onOpenImportFile: () -> Unit,
    onOpenAllTracks: () -> Unit
) {
    val tracks by library.tracks.collectAsState()
    val scanProgress by library.scanProgress.collectAsState()
    val dailyMix = remember(tracks) { library.dailyMixTracks(tracks) }
    val topArtist = remember(tracks) { library.topArtistMix(tracks) }
    val recent = remember(tracks) { library.recentlyAddedTracks(tracks).take(6) }
    val totalPlays = remember(tracks) { tracks.sumOf { it.playCount } }
    var addMenuExpanded by remember { mutableStateOf(false) }
    var shuffleSeed by remember { mutableIntStateOf(0) }
    val quickStartTracks = remember(tracks, shuffleSeed) {
        if (tracks.isEmpty()) emptyList() else tracks.shuffled().take(8)
    }
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PulseTheme.Background)
    ) {
        // Subtle static crimson radial glow matching the Home screen screenshot
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            PulseTheme.Accent.copy(alpha = 0.16f),
                            PulseTheme.Accent.copy(alpha = 0.05f),
                            PulseTheme.Background
                        ),
                        radius = 950f
                    )
                )
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = statusBarTop + 12.dp,
                bottom = bottomContentPadding
            ),
            verticalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            item(key = "home_header", contentType = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF0E0E12)),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_launcher_foreground),
                            contentDescription = "PulseDSP",
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = 1.72f
                                    scaleY = 1.72f
                                }
                        )
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Text(
                        text = "Главная",
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )

                    Spacer(modifier = Modifier.weight(1f))

                    IconButton(onClick = { library.rescan() }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Обновить", tint = PulseTheme.Accent)
                    }

                    Box {
                        IconButton(onClick = { addMenuExpanded = true }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Rounded.Add, contentDescription = "Добавить", tint = PulseTheme.Accent)
                        }
                        DropdownMenu(
                            expanded = addMenuExpanded,
                            onDismissRequest = { addMenuExpanded = false },
                            containerColor = PulseTheme.ElevatedSurface
                        ) {
                            DropdownMenuItem(
                                text = { Text("Выбрать папку с музыкой", color = Color.White) },
                                leadingIcon = { Icon(Icons.Rounded.CreateNewFolder, null, tint = PulseTheme.Accent) },
                                onClick = {
                                    addMenuExpanded = false
                                    onOpenFolderPicker()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Импортировать файл", color = Color.White) },
                                leadingIcon = { Icon(Icons.Rounded.Add, null, tint = PulseTheme.Accent) },
                                onClick = {
                                    addMenuExpanded = false
                                    onOpenImportFile()
                                }
                            )
                        }
                    }

                    IconButton(onClick = onOpenSettings, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.Settings, contentDescription = "Настройки", tint = PulseTheme.Accent)
                    }
                }
            }

            item(key = "scan_progress", contentType = "scan_progress") {
                AnimatedVisibility(
                    visible = scanProgress != null,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    scanProgress?.let { progress ->
                        ScanProgressCard(
                            progress = progress,
                            onCancel = { library.cancelScan() }
                        )
                    }
                }
            }

            if (tracks.isEmpty()) {
            item(key = "empty_library", contentType = "empty") {
                EmptyLibraryCard(
                    onPickFolder = onOpenFolderPicker,
                    onImportFile = onOpenImportFile
                )
            }
        } else {
            // Section: Начать слушать (Lune Music Player / Apple Music style)
            item(key = "quick_start", contentType = "section") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Начать слушать",
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.08f))
                                .clickable { shuffleSeed++ }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Shuffle,
                                contentDescription = "Обновить подборку",
                                tint = PulseTheme.Accent,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Обновить",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = PulseTheme.Accent
                            )
                        }
                    }

                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(
                            items = quickStartTracks,
                            key = { it.id },
                            contentType = { "track" }
                        ) { track ->
                            QuickStartTrackCard(
                                library = library,
                                track = track,
                                onClick = { playback.playTrack(track, quickStartTracks) }
                            )
                        }
                    }
                }
            }

            item(key = "for_you", contentType = "section") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Для вас",
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        ForYouCollageCard(
                            library = library,
                            title = "Ваши дни",
                            subtitle = "Что вы слушаете чаще · $totalPlays прослушиваний",
                            tracks = dailyMix,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                dailyMix.firstOrNull()?.let { playback.playTrack(it, dailyMix) }
                            }
                        )

                        if (topArtist != null) {
                            ForYouCollageCard(
                                library = library,
                                title = "Микс:\n${topArtist.artist}",
                                subtitle = "Вокруг: ${topArtist.artist} · ${topArtist.totalPlays} прослушиваний",
                                tracks = topArtist.tracks,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    topArtist.tracks.firstOrNull()?.let {
                                        playback.playTrack(it, topArtist.tracks)
                                    }
                                }
                            )
                        } else {
                            ForYouCollageCard(
                                library = library,
                                title = "Случайный микс",
                                subtitle = "${tracks.size} треков на устройстве",
                                tracks = tracks,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    tracks.randomOrNull()?.let {
                                        playback.playTrack(it, tracks, startShuffled = true)
                                    }
                                }
                            )
                        }
                    }
                }
            }

            item(key = "recently_added", contentType = "section") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Недавно добавленные",
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onOpenAllTracks)
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Показать все",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = PulseTheme.SecondaryText
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = PulseTheme.SecondaryText,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    val rows = recent.chunked(2)
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        rows.forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                pair.forEach { track ->
                                    RecentTrackCard(
                                        library = library,
                                        track = track,
                                        modifier = Modifier.weight(1f),
                                        onClick = { playback.playTrack(track, recent) }
                                    )
                                }
                                if (pair.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
}

@Composable
private fun QuickStartTrackCard(
    library: LibraryManager,
    track: Track,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(136.dp)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(modifier = Modifier.size(136.dp)) {
            ArtworkImage(
                library = library,
                track = track,
                cornerRadius = 12.dp,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(7.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(15.dp)
                )
            }
        }

        Text(
            text = track.title,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = track.artist,
            fontSize = 12.5.sp,
            color = PulseTheme.SecondaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ForYouCollageCard(
    library: LibraryManager,
    title: String,
    subtitle: String,
    tracks: List<Track>,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier.clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(14.dp))
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(modifier = Modifier.weight(1f)) {
                    ArtworkImage(library, tracks.getOrNull(0), cornerRadius = 0.dp, modifier = Modifier.weight(1f).fillMaxSize())
                    ArtworkImage(library, tracks.getOrNull(1) ?: tracks.firstOrNull(), cornerRadius = 0.dp, modifier = Modifier.weight(1f).fillMaxSize())
                }
                Row(modifier = Modifier.weight(1f)) {
                    ArtworkImage(library, tracks.getOrNull(2) ?: tracks.firstOrNull(), cornerRadius = 0.dp, modifier = Modifier.weight(1f).fillMaxSize())
                    ArtworkImage(library, tracks.getOrNull(3) ?: tracks.firstOrNull(), cornerRadius = 0.dp, modifier = Modifier.weight(1f).fillMaxSize())
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.68f))
                        )
                    )
            )

            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }

            Text(
                text = title,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 2,
                lineHeight = 21.sp,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(12.dp)
            )
        }

        Text(
            text = subtitle,
            fontSize = 12.5.sp,
            color = PulseTheme.SecondaryText,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun RecentTrackCard(
    library: LibraryManager,
    track: Track,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier.clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
        ) {
            ArtworkImage(
                library = library,
                track = track,
                cornerRadius = 14.dp,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        Text(
            text = if (track.album != LibraryManager.UNKNOWN_ALBUM) track.album else track.title,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = track.artist,
            fontSize = 13.sp,
            color = PulseTheme.SecondaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun EmptyLibraryCard(
    onPickFolder: () -> Unit,
    onImportFile: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(PulseTheme.CardSurface)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
            contentDescription = null,
            tint = PulseTheme.Accent,
            modifier = Modifier.size(44.dp)
        )
        Text(
            text = "Медиатека пуста",
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
        Text(
            text = "Выберите папку с музыкой (FLAC, MP3, M4A, AAC, OGG, Opus, WAV) или скопируйте треки в Music/PulseDSP.",
            fontSize = 14.sp,
            color = PulseTheme.SecondaryText,
            textAlign = TextAlign.Center
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = onPickFolder,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = PulseTheme.Accent)
            ) {
                Text("Выбрать папку", fontWeight = FontWeight.SemiBold)
            }
            Button(
                onClick = onImportFile,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = PulseTheme.ElevatedSurface)
            ) {
                Text("Импорт файла", color = PulseTheme.Accent, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
