package dev.shelt33r.pulsedsp.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shelt33r.pulsedsp.audio.PlaybackController
import dev.shelt33r.pulsedsp.library.ArtistMix
import dev.shelt33r.pulsedsp.library.LibraryManager
import dev.shelt33r.pulsedsp.library.Track
import dev.shelt33r.pulsedsp.ui.components.ArtworkImage
import dev.shelt33r.pulsedsp.ui.components.PulseMainTopBar
import dev.shelt33r.pulsedsp.ui.components.ScanProgressCard
import dev.shelt33r.pulsedsp.ui.theme.LocalOledMode
import dev.shelt33r.pulsedsp.ui.theme.LocalScreenBackdropActive
import dev.shelt33r.pulsedsp.ui.theme.LocalStrings
import dev.shelt33r.pulsedsp.ui.theme.PulseTheme

@Immutable
private data class HomeTrackList(val items: List<Track>)

@Immutable
private data class ForYouCardModel(
    val id: String,
    val title: String,
    val openTitle: String,
    val subtitle: String,
    val tracks: HomeTrackList
)

@Composable
fun HomeScreen(
    library: LibraryManager,
    playback: PlaybackController,
    customHomeTitle: String,
    bottomContentPadding: androidx.compose.ui.unit.Dp,
    onOpenSearch: () -> Unit,
    onOpenFolderPicker: () -> Unit,
    onOpenImportFile: () -> Unit,
    onOpenAllTracks: () -> Unit,
    onOpenPlaylist: (title: String, tracks: List<Track>) -> Unit
) {
    val s = LocalStrings.current
    val tracks by library.tracks.collectAsStateWithLifecycle()
    val scanProgress by library.scanProgress.collectAsStateWithLifecycle()
    val currentTrack by playback.currentTrack.collectAsStateWithLifecycle()
    val isPlaying by playback.isPlaying.collectAsStateWithLifecycle()

    val homeMixRevision by library.homeMixRevision.collectAsStateWithLifecycle()
    val dailyMix = remember(tracks) { library.dailyMixTracks(tracks) }
    val playedTrackCount = remember(tracks) { tracks.count { it.playCount > 0 } }
    val topArtist = remember(homeMixRevision, tracks.isEmpty()) { library.sessionTopArtistMix(tracks) }
    val randomMix2 = remember(homeMixRevision, tracks.isEmpty()) { library.sessionFreshMix(tracks) }
    val forgotten = remember(homeMixRevision, tracks.isEmpty(), playedTrackCount >= 5) { library.sessionForgottenMix(tracks) }
    val topArtists = remember(tracks) { library.topArtistsList(tracks, maxCount = 12) }
    val recent = remember(tracks) { library.recentlyAddedTracks(tracks).take(8) }
    val totalPlays = remember(tracks) { tracks.sumOf { it.playCount } }

    var shuffleSeed by remember { mutableIntStateOf(0) }
    val quickStartTracks = remember(homeMixRevision, tracks.isEmpty()) {
        HomeTrackList(library.sessionQuickStartTracks(tracks))
    }
    val headerTitle = customHomeTitle.trim().ifEmpty { s.tabHome }

    val screenBackdropActive = LocalScreenBackdropActive.current
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(if (screenBackdropActive) Color.Transparent else PulseTheme.Background)
    ) {
        val isWideGrid = maxWidth >= 600.dp
        val recentCols = when {
            maxWidth >= 840.dp -> 4
            maxWidth >= 600.dp -> 3
            else -> 2
        }
        val adaptedRecentRows = remember(recent, recentCols) { recent.chunked(recentCols) }
        val accent = PulseTheme.Accent
        val bg = PulseTheme.Background

        // Subtle static crimson radial glow (cached brush — zero allocations on scroll)
        if (!LocalOledMode.current && !screenBackdropActive) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val radial = Brush.radialGradient(
                            colors = listOf(
                                accent.copy(alpha = 0.16f),
                                accent.copy(alpha = 0.05f),
                                bg
                            ),
                            radius = 950f
                        )
                        onDrawBehind {
                            drawRect(radial)
                        }
                    }
            )
        }

        Column(modifier = Modifier.fillMaxSize()) {
            PulseMainTopBar(
                title = headerTitle,
                onRescan = { library.rescan() },
                onOpenFolderPicker = onOpenFolderPicker,
                onOpenImportFile = onOpenImportFile,
                onOpenSearch = onOpenSearch,
                showRescanAndAdd = false
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 16.dp,
                    bottom = bottomContentPadding
                ),
                verticalArrangement = Arrangement.spacedBy(22.dp)
            ) {
                if (scanProgress != null) {
                    item(key = "scan_progress", contentType = "scan_progress") {
                        AnimatedVisibility(
                            visible = true,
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
                }

            if (tracks.isEmpty()) {
                item(key = "empty_library", contentType = "empty") {
                    EmptyLibraryCard(
                        onPickFolder = onOpenFolderPicker,
                        onImportFile = onOpenImportFile
                    )
                }
            } else {
                // 1. Quick Start
                item(key = "quick_start", contentType = "section") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = s.quickStart,
                                fontSize = 21.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Spacer(modifier = Modifier.weight(1f))
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(PulseTheme.Accent.copy(alpha = 0.14f))
                                    .clickable {
                                        library.refreshQuickStartTracks(tracks)
                                        shuffleSeed++
                                    }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Shuffle,
                                    contentDescription = s.refresh,
                                    tint = PulseTheme.Accent,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = s.refresh,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = PulseTheme.Accent
                                )
                            }
                        }

                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(
                                items = quickStartTracks.items,
                                key = { it.id },
                                contentType = { "track" }
                            ) { track ->
                                val isCurrent = currentTrack?.id == track.id
                                val onCardClick = remember(track.id, isCurrent, quickStartTracks) {
                                    {
                                        if (isCurrent) playback.togglePlayPause()
                                        else playback.playTrack(track, quickStartTracks.items)
                                    }
                                }
                                QuickStartTrackCard(
                                    library = library,
                                    track = track,
                                    isNowPlaying = isCurrent && isPlaying,
                                    onClick = onCardClick
                                )
                            }
                        }
                    }
                }

                // 2. For You (header + separate lazy rows so Compose recycles bitmaps smoothly)
                item(key = "for_you_header", contentType = "section_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = s.forYou,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(PulseTheme.Accent.copy(alpha = 0.14f))
                                .clickable { library.refreshHomeMixes(tracks) }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Shuffle,
                                contentDescription = s.refresh,
                                tint = PulseTheme.Accent,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = s.refresh,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = PulseTheme.Accent
                            )
                        }
                    }
                }

                if (isWideGrid) {
                    item(key = "for_you_row_wide", contentType = "for_you_row") {
                        val fallback = remember(tracks, topArtist) {
                            if (topArtist == null) library.randomMixTracks(tracks, maxTracks = 15) else emptyList()
                        }
                        val title2 = s.freshMix.replace('\n', ' ')
                        val forgottenTitle = s.forgottenMix.replace('\n', ' ')
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            ForYouCollageCard(
                                library = library,
                                title = s.yourDays,
                                subtitle = if (dailyMix.isEmpty()) s.forYouNotEnoughData else s.yourDaysSub(totalPlays),
                                tracks = dailyMix,
                                emptyIcon = Icons.Rounded.GraphicEq,
                                modifier = Modifier.weight(1f),
                                onClick = { onOpenPlaylist(s.yourDays, dailyMix) }
                            )
                            if (topArtist != null) {
                                val mixTitle = "${s.mixPrefix}\n${topArtist.artist}"
                                val openTitle = "${s.mixPrefix} ${topArtist.artist}"
                                ForYouCollageCard(
                                    library = library,
                                    title = mixTitle,
                                    subtitle = s.mixArtistSub(topArtist.artist, topArtist.totalPlays),
                                    tracks = topArtist.tracks,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onOpenPlaylist(openTitle, topArtist.tracks) }
                                )
                            } else {
                                val cleanTitle = s.discoveryMix.replace('\n', ' ')
                                ForYouCollageCard(
                                    library = library,
                                    title = s.discoveryMix,
                                    subtitle = s.discoveryMixSub(fallback.size),
                                    tracks = fallback,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onOpenPlaylist(cleanTitle, fallback) }
                                )
                            }
                            ForYouCollageCard(
                                library = library,
                                title = s.freshMix,
                                subtitle = s.freshMixSub(randomMix2.size),
                                tracks = randomMix2,
                                modifier = Modifier.weight(1f),
                                onClick = { onOpenPlaylist(title2, randomMix2) }
                            )
                            ForYouCollageCard(
                                library = library,
                                title = s.forgottenMix,
                                subtitle = if (forgotten.isEmpty()) s.forYouNotEnoughData else s.forgottenMixSub,
                                tracks = forgotten,
                                emptyIcon = Icons.Rounded.History,
                                modifier = Modifier.weight(1f),
                                onClick = { onOpenPlaylist(forgottenTitle, forgotten) }
                            )
                        }
                    }
                } else {
                    item(key = "for_you_row_0", contentType = "for_you_row") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            ForYouCollageCard(
                                library = library,
                                title = s.yourDays,
                                subtitle = if (dailyMix.isEmpty()) s.forYouNotEnoughData else s.yourDaysSub(totalPlays),
                                tracks = dailyMix,
                                emptyIcon = Icons.Rounded.GraphicEq,
                                modifier = Modifier.weight(1f),
                                onClick = { onOpenPlaylist(s.yourDays, dailyMix) }
                            )

                            if (topArtist != null) {
                                val mixTitle = "${s.mixPrefix}\n${topArtist.artist}"
                                val openTitle = "${s.mixPrefix} ${topArtist.artist}"
                                ForYouCollageCard(
                                    library = library,
                                    title = mixTitle,
                                    subtitle = s.mixArtistSub(topArtist.artist, topArtist.totalPlays),
                                    tracks = topArtist.tracks,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onOpenPlaylist(openTitle, topArtist.tracks) }
                                )
                            } else {
                                val fallback = remember(tracks) { library.randomMixTracks(tracks, maxTracks = 15) }
                                val cleanTitle = s.discoveryMix.replace('\n', ' ')
                                ForYouCollageCard(
                                    library = library,
                                    title = s.discoveryMix,
                                    subtitle = s.discoveryMixSub(fallback.size),
                                    tracks = fallback,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onOpenPlaylist(cleanTitle, fallback) }
                                )
                            }
                        }
                    }

                    item(key = "for_you_row_1", contentType = "for_you_row") {
                        val title2 = s.freshMix.replace('\n', ' ')
                        val forgottenTitle = s.forgottenMix.replace('\n', ' ')
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            ForYouCollageCard(
                                library = library,
                                title = s.freshMix,
                                subtitle = s.freshMixSub(randomMix2.size),
                                tracks = randomMix2,
                                modifier = Modifier.weight(1f),
                                onClick = { onOpenPlaylist(title2, randomMix2) }
                            )

                            ForYouCollageCard(
                                library = library,
                                title = s.forgottenMix,
                                subtitle = if (forgotten.isEmpty()) s.forYouNotEnoughData else s.forgottenMixSub,
                                tracks = forgotten,
                                emptyIcon = Icons.Rounded.History,
                                modifier = Modifier.weight(1f),
                                onClick = { onOpenPlaylist(forgottenTitle, forgotten) }
                            )
                        }
                    }
                }

                // 3. Top Artists (Circular avatars)
                if (topArtists.isNotEmpty()) {
                    item(key = "top_artists", contentType = "section") {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                text = s.topArtists,
                                fontSize = 21.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )

                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                items(
                                    items = topArtists,
                                    key = { it.artist },
                                    contentType = { "artist" }
                                ) { artistMix ->
                                    val onArtistClick = remember(artistMix.artist, onOpenPlaylist) {
                                        { onOpenPlaylist(artistMix.artist, artistMix.tracks) }
                                    }
                                    TopArtistCircleCard(
                                        library = library,
                                        artistMix = artistMix,
                                        onClick = onArtistClick
                                    )
                                }
                            }
                        }
                    }
                }

                // 4. Recently Added (header + separate lazy rows for 120 Hz recycling)
                item(key = "recently_added_header", contentType = "section_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = s.recentlyAdded,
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
                                text = s.showAll,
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
                }

                items(
                    items = adaptedRecentRows,
                    key = { row -> "recent_row_${row.joinToString("_") { it.id }}" },
                    contentType = { "recent_row" }
                ) { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        row.forEach { track ->
                            val isCurrent = currentTrack?.id == track.id
                            val onRecentClick = remember(track.id, isCurrent, recent) {
                                {
                                    if (isCurrent) playback.togglePlayPause()
                                    else playback.playTrack(track, recent)
                                }
                            }
                            RecentTrackCard(
                                library = library,
                                track = track,
                                isNowPlaying = isCurrent && isPlaying,
                                modifier = Modifier.weight(1f),
                                onClick = onRecentClick
                            )
                        }
                        repeat(recentCols - row.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun TopArtistCircleCard(
    library: LibraryManager,
    artistMix: ArtistMix,
    onClick: () -> Unit
) {
    val avatarSizePx = with(LocalDensity.current) { 92.dp.roundToPx() }
    Column(
        modifier = Modifier
            .width(96.dp)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ArtworkImage(
            library = library,
            track = artistMix.avatarTrack ?: artistMix.tracks.firstOrNull(),
            cornerRadius = 0.dp,
            targetSizePx = avatarSizePx,
            modifier = Modifier
                .size(92.dp)
                .clip(CircleShape)
        )
        Text(
            text = artistMix.artist,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            lineHeight = 16.sp
        )
    }
}

@Composable
private fun QuickStartTrackCard(
    library: LibraryManager,
    track: Track,
    isNowPlaying: Boolean = false,
    onClick: () -> Unit
) {
    val cardSizePx = with(LocalDensity.current) { 136.dp.roundToPx() }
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
                targetSizePx = cardSizePx,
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
                    imageVector = if (isNowPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(15.dp)
                )
            }
        }

        Text(
            text = track.title,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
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
    emptyIcon: ImageVector = Icons.AutoMirrored.Rounded.QueueMusic,
    onClick: () -> Unit
) {
    val isEmpty = tracks.isEmpty()
    val oledMode = LocalOledMode.current
    Column(
        modifier = modifier.then(if (!isEmpty) Modifier.clickable(onClick = onClick) else Modifier),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(14.dp))
                .then(
                    if (isEmpty) {
                        Modifier
                            .background(
                                Brush.verticalGradient(
                                    if (oledMode) {
                                        listOf(Color(0xFF0D0D10), Color(0xFF070709))
                                    } else {
                                        listOf(Color(0xFF18181E), Color(0xFF0E0E12))
                                    }
                                )
                            )
                            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
                    } else {
                        Modifier
                    }
                )
        ) {
            if (isEmpty) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(bottom = 26.dp)
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.05f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = emptyIcon,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.24f),
                        modifier = Modifier.size(22.dp)
                    )
                }
            } else {
                val tileSizePx = with(LocalDensity.current) { 110.dp.roundToPx() }.coerceIn(200, 320)
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(modifier = Modifier.weight(1f)) {
                        ArtworkImage(library, tracks.getOrNull(0), cornerRadius = 0.dp, targetSizePx = tileSizePx, modifier = Modifier.weight(1f).fillMaxSize())
                        ArtworkImage(library, tracks.getOrNull(1) ?: tracks.firstOrNull(), cornerRadius = 0.dp, targetSizePx = tileSizePx, modifier = Modifier.weight(1f).fillMaxSize())
                    }
                    Row(modifier = Modifier.weight(1f)) {
                        ArtworkImage(library, tracks.getOrNull(2) ?: tracks.firstOrNull(), cornerRadius = 0.dp, targetSizePx = tileSizePx, modifier = Modifier.weight(1f).fillMaxSize())
                        ArtworkImage(library, tracks.getOrNull(3) ?: tracks.firstOrNull(), cornerRadius = 0.dp, targetSizePx = tileSizePx, modifier = Modifier.weight(1f).fillMaxSize())
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithCache {
                            val gradient = Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.68f))
                            )
                            onDrawBehind {
                                drawRect(gradient)
                            }
                        }
                )
            }

            Text(
                text = title,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = if (isEmpty) Color.White.copy(alpha = 0.72f) else Color.White,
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
            lineHeight = 15.5.sp,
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
    isNowPlaying: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier.clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        val recentArtSizePx = with(LocalDensity.current) { 180.dp.roundToPx() }.coerceIn(280, 420)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
        ) {
            ArtworkImage(
                library = library,
                track = track,
                cornerRadius = 14.dp,
                targetSizePx = recentArtSizePx,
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
                    imageVector = if (isNowPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        Text(
            text = track.title,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Bold,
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
    val s = LocalStrings.current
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
            text = s.emptyLibraryTitle,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
        Text(
            text = s.emptyLibraryDesc,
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
                Text(s.addFolderAction, fontWeight = FontWeight.Bold)
            }
            Button(
                onClick = onImportFile,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = PulseTheme.ElevatedSurface)
            ) {
                Text(s.importLabel, color = PulseTheme.Accent, fontWeight = FontWeight.Bold)
            }
        }
    }
}
