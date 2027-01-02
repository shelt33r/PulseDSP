package dev.shelt33r.pulsedsp.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shelt33r.pulsedsp.audio.PlaybackController
import dev.shelt33r.pulsedsp.library.LibraryManager
import dev.shelt33r.pulsedsp.library.Track
import dev.shelt33r.pulsedsp.ui.components.TrackRow
import dev.shelt33r.pulsedsp.ui.components.toImmutableList
import dev.shelt33r.pulsedsp.ui.theme.LocalStrings
import dev.shelt33r.pulsedsp.ui.theme.PulseBaseTextStyle
import dev.shelt33r.pulsedsp.ui.theme.LocalScreenBackdropActive
import dev.shelt33r.pulsedsp.ui.theme.PulseTheme
import kotlinx.coroutines.delay

@Composable
fun SearchScreen(
    library: LibraryManager,
    playback: PlaybackController,
    bottomContentPadding: Dp,
    onBack: (() -> Unit)? = null,
    onOpenLrcEditor: (Track) -> Unit,
    onOpenDSP: () -> Unit
) {
    val s = LocalStrings.current
    val tracks by library.tracks.collectAsStateWithLifecycle()
    val currentTrack by playback.currentTrack.collectAsStateWithLifecycle()
    val isPlaying by playback.isPlaying.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        delay(120)
        try {
            focusRequester.requestFocus()
        } catch (_: Throwable) {
        }
    }

    val filtered = remember(tracks, query) {
        val q = query.trim()
        if (q.isEmpty()) tracks
        else tracks.filter {
            it.title.contains(q, ignoreCase = true) ||
                it.artist.contains(q, ignoreCase = true) ||
                it.album.contains(q, ignoreCase = true) ||
                it.fileName.contains(q, ignoreCase = true)
        }
    }.let { list -> remember(list) { list.toImmutableList() } }

    val screenBg = if (LocalScreenBackdropActive.current) Color.Transparent else PulseTheme.Background
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(screenBg)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onBack != null) {
                androidx.compose.foundation.layout.Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = s.back,
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
            }
            Text(
                text = s.searchTitle,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(PulseTheme.CardSurface)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Search, contentDescription = null, tint = PulseTheme.SecondaryText, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(10.dp))
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                textStyle = PulseBaseTextStyle.copy(color = Color.White, fontSize = 16.sp),
                cursorBrush = SolidColor(PulseTheme.Accent),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester),
                decorationBox = { inner ->
                    if (query.isEmpty()) {
                        Text(s.searchPlaceholder, color = PulseTheme.SecondaryText, fontSize = 16.sp)
                    }
                    inner()
                }
            )
            if (query.isNotEmpty()) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = s.clear,
                    tint = PulseTheme.SecondaryText,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable { query = "" }
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 10.dp,
                bottom = bottomContentPadding
            )
        ) {
            items(
                items = filtered,
                key = { it.id },
                contentType = { "track" }
            ) { track ->
                val isActive = currentTrack?.id == track.id
                val onTap = remember(track.id, filtered) { { playback.playTrack(track, filtered) } }
                val onToggleFavorite = remember(track.id) { { library.toggleFavorite(track) } }
                val onEditLyrics = remember(track.id, onOpenLrcEditor) { { onOpenLrcEditor(track) } }
                TrackRow(
                    library = library,
                    track = track,
                    isActive = isActive,
                    isPlaying = isActive && isPlaying,
                    onTap = onTap,
                    onToggleFavorite = onToggleFavorite,
                    onEditLyrics = onEditLyrics,
                    onOpenDSP = onOpenDSP,
                    onPlayNext = { playback.playNext(track) },
                    onAddToQueue = { playback.addToQueue(track) }
                )
                HorizontalDivider(
                    color = PulseTheme.DividerColor,
                    modifier = Modifier.padding(start = 62.dp)
                )
            }
        }
    }
}
