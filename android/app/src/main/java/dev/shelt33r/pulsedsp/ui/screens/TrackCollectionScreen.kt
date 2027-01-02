package dev.shelt33r.pulsedsp.ui.screens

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shelt33r.pulsedsp.audio.PlaybackController
import dev.shelt33r.pulsedsp.library.LibraryManager
import dev.shelt33r.pulsedsp.library.Track
import dev.shelt33r.pulsedsp.library.TrackSortOrder
import dev.shelt33r.pulsedsp.ui.components.ArtworkImage
import dev.shelt33r.pulsedsp.ui.components.ImmutableList
import dev.shelt33r.pulsedsp.ui.components.StaticBlurredBackdrop
import dev.shelt33r.pulsedsp.ui.components.TrackRow
import dev.shelt33r.pulsedsp.ui.components.toImmutableList
import dev.shelt33r.pulsedsp.ui.theme.LocalAppLanguage
import dev.shelt33r.pulsedsp.ui.theme.LocalStrings
import dev.shelt33r.pulsedsp.ui.theme.PulseTheme
import dev.shelt33r.pulsedsp.ui.theme.localizedTitle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
fun TrackCollectionScreen(
    title: String,
    tracks: List<Track>,
    showSortPicker: Boolean,
    library: LibraryManager,
    playback: PlaybackController,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    onOpenLrcEditor: (Track) -> Unit,
    onOpenDSP: () -> Unit,
    oledMode: Boolean = false,
    artworkTrack: Track? = null
) {
    val s = LocalStrings.current
    val lang = LocalAppLanguage.current
    val sortOrder by library.sortOrder.collectAsStateWithLifecycle()
    val currentTrackIdFlow = remember(playback) {
        playback.currentTrack.map { it?.id }.distinctUntilChanged()
    }
    val currentTrackId by currentTrackIdFlow.collectAsStateWithLifecycle(initialValue = playback.currentTrack.value?.id)
    val isPlaying by playback.isPlaying.collectAsStateWithLifecycle()
    val immutableTracks = remember(tracks) { tracks.toImmutableList() }
    var sortMenuExpanded by remember { mutableStateOf(false) }

    val totalSec = remember(tracks) { tracks.sumOf { it.durationSec }.toInt() }
    val hours = totalSec / 3600
    val mins = (totalSec % 3600) / 60
    val summary = s.collectionSummary(tracks.size, hours, mins)
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    val bgColor = if (oledMode) Color.Black else PulseTheme.Background
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                bottom = bottomContentPadding
            )
        ) {
            item(key = "collection_hero", contentType = "hero") {
                Box(modifier = Modifier.fillMaxWidth()) {
                    if (!oledMode) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                        ) {
                            StaticBlurredBackdrop(library = library, track = artworkTrack ?: tracks.firstOrNull())
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .drawWithCache {
                                        val gradient = Brush.verticalGradient(
                                            colorStops = arrayOf(
                                                0.0f to Color.Transparent,
                                                0.62f to Color.Transparent,
                                                0.88f to bgColor.copy(alpha = 0.85f),
                                                1.0f to bgColor
                                            )
                                        )
                                        onDrawBehind {
                                            drawRect(gradient)
                                        }
                                    }
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = statusBarTop + 60.dp, bottom = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ArtworkImage(
                            library = library,
                            track = artworkTrack ?: tracks.firstOrNull(),
                            cornerRadius = 14.dp,
                            thumbnail = false,
                            modifier = Modifier
                                .size(190.dp)
                                .shadow(18.dp, RoundedCornerShape(14.dp))
                        )
                        Text(
                            text = title,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = summary,
                            style = PulseTheme.TechMonoStyle.copy(fontSize = 13.sp),
                            color = PulseTheme.SecondaryText
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(CircleShape)
                                    .background(PulseTheme.CardSurface.copy(alpha = 0.9f))
                                    .clickable {
                                        tracks.firstOrNull()?.let { playback.playTrack(it, tracks, startShuffled = false) }
                                    }
                                    .padding(vertical = 12.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.PlayArrow, null, tint = PulseTheme.Accent, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(s.play, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = PulseTheme.Accent)
                            }

                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(CircleShape)
                                    .background(PulseTheme.CardSurface.copy(alpha = 0.9f))
                                    .clickable {
                                        tracks.randomOrNull()?.let { playback.playTrack(it, tracks, startShuffled = true) }
                                    }
                                    .padding(vertical = 12.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.Shuffle, null, tint = PulseTheme.Accent, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(s.shuffle, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = PulseTheme.Accent)
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                }
            }

            items(
                items = immutableTracks,
                key = { it.id },
                contentType = { "track" }
            ) { track ->
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    val isActive = track.id == currentTrackId
                    val onEditLyrics = remember(track.id, onOpenLrcEditor) { { onOpenLrcEditor(track) } }
                    CollectionTrackRowItem(
                        library = library,
                        playback = playback,
                        track = track,
                        isActive = isActive,
                        isRowPlaying = isActive && isPlaying,
                        allTracks = immutableTracks,
                        onEditLyrics = onEditLyrics,
                        onOpenDSP = onOpenDSP
                    )
                    HorizontalDivider(
                        color = PulseTheme.DividerColor,
                        modifier = Modifier.padding(start = 62.dp)
                    )
                }
            }
        }

        // Top floating nav bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = statusBarTop + 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.12f))
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = s.back, tint = Color.White)
            }

            Spacer(modifier = Modifier.weight(1f))

            if (showSortPicker) {
                Box {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.12f))
                            .clickable { sortMenuExpanded = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.SwapVert, contentDescription = s.sorting, tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(
                        expanded = sortMenuExpanded,
                        onDismissRequest = { sortMenuExpanded = false },
                        containerColor = PulseTheme.ElevatedSurface
                    ) {
                        TrackSortOrder.entries.forEach { order ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        order.localizedTitle(lang),
                                        color = Color.White,
                                        fontWeight = if (order == sortOrder) FontWeight.Bold else FontWeight.Normal
                                    )
                                },
                                trailingIcon = {
                                    if (order == sortOrder) {
                                        Icon(Icons.Rounded.Check, null, tint = PulseTheme.Accent)
                                    }
                                },
                                onClick = {
                                    sortMenuExpanded = false
                                    library.setSortOrder(order)
                                }
                            )
                        }
                    }
                }
            } else {
                Spacer(modifier = Modifier.size(36.dp))
            }
        }
    }
}

@Composable
private fun CollectionTrackRowItem(
    library: LibraryManager,
    playback: PlaybackController,
    track: Track,
    isActive: Boolean,
    isRowPlaying: Boolean,
    allTracks: ImmutableList<Track>,
    onEditLyrics: () -> Unit,
    onOpenDSP: () -> Unit
) {
    val onTap = remember(track.id, allTracks) { { playback.playTrack(track, allTracks) } }
    val onToggleFavorite = remember(track.id) { { library.toggleFavorite(track) } }
    TrackRow(
        library = library,
        track = track,
        isActive = isActive,
        isPlaying = isRowPlaying,
        onTap = onTap,
        onToggleFavorite = onToggleFavorite,
        onEditLyrics = onEditLyrics,
        onOpenDSP = onOpenDSP,
        onPlayNext = { playback.playNext(track) },
        onAddToQueue = { playback.addToQueue(track) }
    )
}
