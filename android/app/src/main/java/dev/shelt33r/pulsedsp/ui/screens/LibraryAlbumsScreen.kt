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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shelt33r.pulsedsp.library.LibraryManager
import dev.shelt33r.pulsedsp.ui.components.ArtworkImage
import dev.shelt33r.pulsedsp.ui.theme.LocalStrings
import dev.shelt33r.pulsedsp.ui.theme.LocalScreenBackdropActive
import dev.shelt33r.pulsedsp.ui.theme.PulseTheme

private val AlbumShapeSingle = RoundedCornerShape(16.dp)
private val AlbumShapeTop = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
private val AlbumShapeBottom = RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
private val AlbumShapeMiddle = RoundedCornerShape(0.dp)

@Composable
fun LibraryAlbumsScreen(
    library: LibraryManager,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    onOpenAlbum: (albumKey: String) -> Unit
) {
    val s = LocalStrings.current
    val albumsVersion by library.albumsVersion.collectAsStateWithLifecycle()
    val albums = remember(albumsVersion) { library.albumGroups() }
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    val screenBg = if (LocalScreenBackdropActive.current) Color.Transparent else PulseTheme.Background
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(screenBg)
    ) {
        // Top nav bar (fixed above scrollable list so titles never overlap)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(screenBg)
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
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = s.back,
                    tint = Color.White
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = s.albums,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Spacer(modifier = Modifier.weight(1f))
            Spacer(modifier = Modifier.size(36.dp))
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = bottomContentPadding
            ),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            if (albums.isEmpty()) {
                item(key = "empty_albums", contentType = "empty") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(PulseTheme.CardSurface)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Album,
                            contentDescription = null,
                            tint = PulseTheme.Accent,
                            modifier = Modifier.size(42.dp)
                        )
                        Text(
                            text = s.noAlbumsTitle,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = s.noAlbumsDesc,
                            fontSize = 14.sp,
                            color = PulseTheme.SecondaryText,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                itemsIndexed(
                    items = albums,
                    key = { _, album -> album.id },
                    contentType = { _, _ -> "album" }
                ) { index, album ->
                    val shape = when {
                        albums.size == 1 -> AlbumShapeSingle
                        index == 0 -> AlbumShapeTop
                        index == albums.lastIndex -> AlbumShapeBottom
                        else -> AlbumShapeMiddle
                    }
                    val subtitleText = if (!album.artistDisplay.isNullOrBlank()) {
                        "${album.artistDisplay} • ${s.tracksCountShort(album.tracks.size)}"
                    } else {
                        s.tracksCountShort(album.tracks.size)
                    }
                    val onAlbumClick = remember(album.id, onOpenAlbum) { { onOpenAlbum(album.id) } }
                    val thumbSizePx = with(androidx.compose.ui.platform.LocalDensity.current) { 50.dp.roundToPx() }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(PulseTheme.CardSurface)
                    ) {
                        if (index > 0) {
                            HorizontalDivider(
                                color = PulseTheme.DividerColor,
                                modifier = Modifier.padding(start = 76.dp)
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onAlbumClick)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ArtworkImage(
                                library = library,
                                track = album.coverTrack,
                                cornerRadius = 8.dp,
                                thumbnail = true,
                                targetSizePx = thumbSizePx,
                                modifier = Modifier.size(50.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = album.title,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = subtitleText,
                                    fontSize = 13.sp,
                                    color = PulseTheme.SecondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = PulseTheme.TertiaryText,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
