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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shelt33r.pulsedsp.audio.PlaybackController
import dev.shelt33r.pulsedsp.library.LibraryManager
import dev.shelt33r.pulsedsp.library.Track
import dev.shelt33r.pulsedsp.ui.components.TrackRow
import dev.shelt33r.pulsedsp.ui.theme.PulseBaseTextStyle
import dev.shelt33r.pulsedsp.ui.theme.PulseTheme

@Composable
fun SearchScreen(
    library: LibraryManager,
    playback: PlaybackController,
    bottomContentPadding: Dp,
    onOpenLrcEditor: (Track) -> Unit,
    onOpenDSP: () -> Unit
) {
    val tracks by library.tracks.collectAsState()
    val currentTrack by playback.currentTrack.collectAsState()
    val isPlaying by playback.isPlaying.collectAsState()
    var query by remember { mutableStateOf("") }

    val filtered = remember(tracks, query) {
        val q = query.trim()
        if (q.isEmpty()) tracks
        else tracks.filter {
            it.title.contains(q, ignoreCase = true) ||
                it.artist.contains(q, ignoreCase = true) ||
                it.album.contains(q, ignoreCase = true) ||
                it.fileName.contains(q, ignoreCase = true)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PulseTheme.Background)
    ) {
        Text(
            text = "Поиск",
            fontSize = 32.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            modifier = Modifier
                .statusBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp)
        )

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
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    if (query.isEmpty()) {
                        Text("Треки, исполнители, альбомы", color = PulseTheme.SecondaryText, fontSize = 16.sp)
                    }
                    inner()
                }
            )
            if (query.isNotEmpty()) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Очистить",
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
                TrackRow(
                    library = library,
                    track = track,
                    isActive = currentTrack?.id == track.id,
                    isPlaying = isPlaying,
                    onTap = { playback.playTrack(track, filtered) },
                    onToggleFavorite = { library.toggleFavorite(track) },
                    onEditLyrics = { onOpenLrcEditor(track) },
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
