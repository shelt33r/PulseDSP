package dev.shelt33r.pulsedsp.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shelt33r.pulsedsp.audio.PlaybackController
import dev.shelt33r.pulsedsp.library.LibraryManager
import dev.shelt33r.pulsedsp.library.Track
import dev.shelt33r.pulsedsp.library.TrackSortOrder
import dev.shelt33r.pulsedsp.ui.components.PulseMainTopBar
import dev.shelt33r.pulsedsp.ui.components.ScanProgressCard
import dev.shelt33r.pulsedsp.ui.components.TrackRow
import dev.shelt33r.pulsedsp.ui.theme.LocalAppLanguage
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import dev.shelt33r.pulsedsp.ui.theme.LocalStrings
import dev.shelt33r.pulsedsp.ui.theme.PulseBaseTextStyle
import dev.shelt33r.pulsedsp.ui.theme.LocalScreenBackdropActive
import dev.shelt33r.pulsedsp.ui.theme.PulseTheme
import dev.shelt33r.pulsedsp.ui.theme.localizedTitle

@Composable
fun LibraryScreen(
    library: LibraryManager,
    playback: PlaybackController,
    bottomContentPadding: Dp,
    onOpenOnDevice: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onOpenAlbums: () -> Unit,
    onOpenFolders: () -> Unit,
    onOpenFolderPicker: () -> Unit,
    onOpenImportFile: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenLrcEditor: (Track) -> Unit,
    onOpenDSP: () -> Unit
) {
    val s = LocalStrings.current
    val lang = LocalAppLanguage.current
    val tracks by library.tracks.collectAsStateWithLifecycle()
    val folders by library.folders.collectAsStateWithLifecycle()
    val scanProgress by library.scanProgress.collectAsStateWithLifecycle()
    val sortOrder by library.sortOrder.collectAsStateWithLifecycle()
    val currentTrackIdFlow = remember(playback) {
        playback.currentTrack.map { it?.id }.distinctUntilChanged()
    }
    val currentTrackId by currentTrackIdFlow.collectAsStateWithLifecycle(initialValue = playback.currentTrack.value?.id)
    val isPlaying by playback.isPlaying.collectAsStateWithLifecycle()
    val favorites = remember(tracks) { library.favoriteTracks(tracks) }
    val albumsVersion by library.albumsVersion.collectAsStateWithLifecycle()
    val albums = remember(albumsVersion) { library.albumGroups(tracks) }
    val playlists by library.playlistManager.playlists.collectAsStateWithLifecycle()
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    val displayedTracks = remember(tracks, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) tracks
        else tracks.filter {
            it.title.contains(q, ignoreCase = true) ||
                it.artist.contains(q, ignoreCase = true) ||
                it.album.contains(q, ignoreCase = true) ||
                it.fileName.contains(q, ignoreCase = true)
        }
    }.let { list -> remember(list) { dev.shelt33r.pulsedsp.ui.components.ImmutableList(list) } }

    val screenBg = if (LocalScreenBackdropActive.current) Color.Transparent else PulseTheme.Background
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(screenBg)
    ) {
        PulseMainTopBar(
            title = s.tabLibrary,
            onRescan = { library.rescan() },
            onOpenFolderPicker = onOpenFolderPicker,
            onOpenImportFile = onOpenImportFile,
            onOpenSearch = onOpenSearch
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 14.dp,
                bottom = bottomContentPadding
            )
        ) {
            item(key = "lib_search", contentType = "search") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(PulseTheme.CardSurface)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = PulseTheme.SecondaryText,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                BasicTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    textStyle = PulseBaseTextStyle.copy(color = Color.White, fontSize = 16.sp),
                    cursorBrush = SolidColor(PulseTheme.Accent),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        if (searchQuery.isEmpty()) {
                            Text(s.searchPlaceholder, color = PulseTheme.SecondaryText, fontSize = 15.sp)
                        }
                        inner()
                    }
                )
                if (searchQuery.isNotEmpty()) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = s.clear,
                        tint = PulseTheme.SecondaryText,
                        modifier = Modifier
                            .size(18.dp)
                            .clickable { searchQuery = "" }
                    )
                }
            }
        }

        item(key = "lib_scan", contentType = "scan_progress") {
            AnimatedVisibility(
                visible = scanProgress != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                scanProgress?.let { progress ->
                    ScanProgressCard(
                        progress = progress,
                        onCancel = { library.cancelScan() },
                        modifier = Modifier.padding(bottom = 14.dp)
                    )
                }
            }
        }

        if (searchQuery.isBlank()) {
            item(key = "lib_categories", contentType = "categories") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(PulseTheme.CardSurface)
                ) {
                    LibraryCategoryRow(
                        icon = Icons.Rounded.PhoneAndroid,
                        title = s.onThisDevice,
                        countText = tracks.size.toString(),
                        onClick = onOpenOnDevice
                    )
                    HorizontalDivider(
                        color = PulseTheme.DividerColor,
                        modifier = Modifier.padding(start = 52.dp)
                    )
                    LibraryCategoryRow(
                        icon = Icons.Rounded.Favorite,
                        title = s.favorites,
                        countText = favorites.size.toString(),
                        onClick = onOpenFavorites
                    )
                    HorizontalDivider(
                        color = PulseTheme.DividerColor,
                        modifier = Modifier.padding(start = 52.dp)
                    )
                    LibraryCategoryRow(
                        icon = Icons.AutoMirrored.Rounded.QueueMusic,
                        title = if (s.isEnglish) "Playlists" else "Плейлисты",
                        countText = playlists.size.toString(),
                        onClick = onOpenPlaylists
                    )
                    HorizontalDivider(
                        color = PulseTheme.DividerColor,
                        modifier = Modifier.padding(start = 52.dp)
                    )
                    LibraryCategoryRow(
                        icon = Icons.Rounded.Album,
                        title = s.albums,
                        countText = albums.size.toString(),
                        onClick = onOpenAlbums
                    )
                    HorizontalDivider(
                        color = PulseTheme.DividerColor,
                        modifier = Modifier.padding(start = 52.dp)
                    )
                    LibraryCategoryRow(
                        icon = Icons.Rounded.Folder,
                        title = s.folders,
                        countText = folders.size.toString(),
                        onClick = onOpenFolders
                    )
                }
            }
        }

        if (displayedTracks.isNotEmpty()) {
            item(key = "lib_sort_header", contentType = "section_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = if (searchQuery.isBlank()) 20.dp else 4.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (searchQuery.isBlank()) s.tracksSection else s.foundCount(displayedTracks.size),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Box {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { sortMenuExpanded = true }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SwapVert,
                                contentDescription = null,
                                tint = PulseTheme.Accent,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = sortOrder.localizedTitle(lang),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = PulseTheme.Accent
                            )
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
                }
            }

            items(
                items = displayedTracks,
                key = { it.id },
                contentType = { "track" }
            ) { track ->
                val isActive = track.id == currentTrackId
                val onEditLyrics = remember(track.id, onOpenLrcEditor) { { onOpenLrcEditor(track) } }
                LibraryTrackRowItem(
                    library = library,
                    playback = playback,
                    track = track,
                    isActive = isActive,
                    isRowPlaying = isActive && isPlaying,
                    displayedTracks = displayedTracks,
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
    }
}

@Composable
private fun LibraryTrackRowItem(
    library: LibraryManager,
    playback: PlaybackController,
    track: Track,
    isActive: Boolean,
    isRowPlaying: Boolean,
    displayedTracks: dev.shelt33r.pulsedsp.ui.components.ImmutableList<Track>,
    onEditLyrics: () -> Unit,
    onOpenDSP: () -> Unit
) {
    val onTap = remember(track.id, displayedTracks) { { playback.playTrack(track, displayedTracks) } }
    val onToggleFavorite = remember(track.id) { { library.toggleFavorite(track) } }
    val onPlayNext = remember(track.id) { { playback.playNext(track) } }
    val onAddToQueue = remember(track.id) { { playback.addToQueue(track) } }
    TrackRow(
        library = library,
        track = track,
        isActive = isActive,
        isPlaying = isRowPlaying,
        onTap = onTap,
        onToggleFavorite = onToggleFavorite,
        onEditLyrics = onEditLyrics,
        onOpenDSP = onOpenDSP,
        onPlayNext = onPlayNext,
        onAddToQueue = onAddToQueue
    )
}

@Composable
private fun LibraryCategoryRow(
    icon: ImageVector,
    title: String,
    countText: String?,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = PulseTheme.Accent,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = title,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            modifier = Modifier.weight(1f)
        )
        if (countText != null) {
            Text(
                text = countText,
                style = PulseTheme.TechMonoStyle.copy(fontSize = 14.sp),
                color = PulseTheme.SecondaryText
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = PulseTheme.TertiaryText,
            modifier = Modifier.size(18.dp)
        )
    }
}
