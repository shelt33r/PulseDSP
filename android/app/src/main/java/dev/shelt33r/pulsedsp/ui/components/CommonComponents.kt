package dev.shelt33r.pulsedsp.ui.components

import android.graphics.Bitmap
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shelt33r.pulsedsp.R
import dev.shelt33r.pulsedsp.library.LibraryManager
import dev.shelt33r.pulsedsp.library.ScanProgress
import dev.shelt33r.pulsedsp.library.Track
import dev.shelt33r.pulsedsp.ui.theme.ArtworkBackdropCache
import dev.shelt33r.pulsedsp.ui.theme.BackdropResult
import dev.shelt33r.pulsedsp.ui.theme.LocalStrings
import dev.shelt33r.pulsedsp.ui.theme.PulseTheme
import dev.shelt33r.pulsedsp.ui.theme.ScreenBlurStyle

private val ArtworkPlaceholderBrush = Brush.linearGradient(
    listOf(Color(0xFF2E2E32), Color(0xFF1A1A1E))
)

@Composable
fun ArtworkImage(
    library: LibraryManager,
    track: Track?,
    cornerRadius: Dp = 8.dp,
    thumbnail: Boolean = true,
    targetSizePx: Int = 0,
    modifier: Modifier = Modifier
) {
    val artworkName = track?.artworkFileName
    var bmp by remember(artworkName, thumbnail, targetSizePx) {
        mutableStateOf(
            if (thumbnail) library.cachedThumbnail(artworkName, targetSizePx)
            else library.cachedArtwork(artworkName)
        )
    }

    LaunchedEffect(artworkName, thumbnail, targetSizePx) {
        if (artworkName == null) {
            bmp = null
            return@LaunchedEffect
        }
        if (bmp == null) {
            bmp = if (thumbnail) {
                library.loadSizedArtwork(artworkName, targetSizePx)
            } else {
                library.loadFullArtwork(artworkName)
            }
        }
    }

    val imageBitmap = remember(bmp) { bmp?.asImageBitmap() }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(ArtworkPlaceholderBrush),
        contentAlignment = Alignment.Center
    ) {
        if (imageBitmap != null) {
            Image(
                bitmap = imageBitmap,
                contentDescription = track?.title,
                contentScale = ContentScale.Crop,
                filterQuality = if (thumbnail) FilterQuality.Medium else FilterQuality.High,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.MusicNote,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.35f),
                modifier = Modifier.fillMaxSize(0.42f)
            )
        }
    }
}

@Composable
fun StaticBlurredBackdrop(
    library: LibraryManager,
    track: Track?,
    blurEnabled: Boolean = true,
    backdropDarkness: Float = 1.0f,
    blurIntensity: Float = 0.67f,
    onAccentColor: (Color) -> Unit = {}
) {
    var backdrop by remember { mutableStateOf<BackdropResult?>(null) }
    val quantizedRadius = remember(blurIntensity) { ArtworkBackdropCache.quantizeRadius(blurIntensity) }

    LaunchedEffect(track?.id, track?.artworkFileName, blurEnabled, quantizedRadius) {
        if (track == null || !blurEnabled) {
            backdrop = null
            onAccentColor(PulseTheme.Accent)
            return@LaunchedEffect
        }
        val source = library.loadBackdropSource(track.artworkFileName)
        val key = track.artworkFileName ?: track.id
        val res = ArtworkBackdropCache.getOrCreate(key, source, blurIntensity)
        backdrop = res
        onAccentColor(res?.accentColor ?: PulseTheme.Accent)
    }

    val imageBitmap = remember(backdrop) {
        backdrop?.takeIf { !it.bitmap.isRecycled }?.bitmap?.asImageBitmap()
    }
    val darkness = backdropDarkness.coerceIn(0f, 2.5f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (blurEnabled) Color(0xFF101014) else PulseTheme.PlayerBackground)
    ) {
        if (blurEnabled) {
            if (imageBitmap != null) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Low,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val gradient = Brush.verticalGradient(
                            listOf(
                                Color.Black.copy(alpha = (0.21f * darkness).coerceAtMost(1f)),
                                Color.Black.copy(alpha = (0.35f * darkness).coerceAtMost(1f)),
                                Color.Black.copy(alpha = (0.62f * darkness).coerceAtMost(1f))
                            )
                        )
                        onDrawBehind {
                            drawRect(gradient)
                        }
                    }
            )
        }
    }
}

/**
 * Combines Android Predictive Back (`PredictiveBackHandler`) and a horizontal right-swipe gesture
 * with GPU-only `graphicsLayer { translationX }` animation (zero relayout at 120 Hz).
 */
@Composable
fun SwipeBackContainer(
    enabled: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val scope = rememberCoroutineScope()
    val offsetX = remember { Animatable(0f) }
    var widthPx by remember { androidx.compose.runtime.mutableFloatStateOf(1f) }

    LaunchedEffect(enabled) {
        if (!enabled && offsetX.value != 0f) {
            offsetX.snapTo(0f)
        }
    }

    PredictiveBackHandler(enabled = enabled) { progress ->
        try {
            progress.collect { event ->
                val target = event.progress * widthPx * 0.35f
                offsetX.snapTo(target)
            }
            offsetX.animateTo(
                targetValue = widthPx,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
            )
            onBack()
            offsetX.snapTo(0f)
        } catch (_: CancellationException) {
            offsetX.animateTo(
                targetValue = 0f,
                animationSpec = spring(stiffness = Spring.StiffnessMedium)
            )
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { widthPx = it.width.coerceAtLeast(1).toFloat() }
            .then(
                if (!enabled) Modifier
                else Modifier.pointerInput(onBack) {
                    var startFromEdge = false
                    detectHorizontalDragGestures(
                        onDragStart = { start ->
                            // Trigger from left half so inner horizontal scrolls aren't disrupted
                            startFromEdge = start.x < size.width * 0.35f
                        },
                        onDragEnd = {
                            if (startFromEdge) {
                                val current = offsetX.value
                                val threshold = widthPx * 0.25f
                                if (current > threshold) {
                                    scope.launch {
                                        offsetX.animateTo(
                                            targetValue = widthPx,
                                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                                        )
                                        onBack()
                                        offsetX.snapTo(0f)
                                    }
                                } else {
                                    scope.launch {
                                        offsetX.animateTo(
                                            targetValue = 0f,
                                            animationSpec = spring(stiffness = Spring.StiffnessMedium)
                                        )
                                    }
                                }
                            }
                            startFromEdge = false
                        },
                        onDragCancel = {
                            if (startFromEdge) {
                                scope.launch {
                                    offsetX.animateTo(
                                        targetValue = 0f,
                                        animationSpec = spring(stiffness = Spring.StiffnessMedium)
                                    )
                                }
                            }
                            startFromEdge = false
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            if (startFromEdge && (dragAmount > 0f || offsetX.value > 0f)) {
                                change.consume()
                                val next = (offsetX.value + dragAmount).coerceIn(0f, widthPx)
                                scope.launch { offsetX.snapTo(next) }
                            }
                        }
                    )
                }
            )
            .graphicsLayer {
                translationX = offsetX.value
                alpha = (1f - (offsetX.value / (widthPx * 1.4f))).coerceIn(0.65f, 1f)
            }
    ) {
        content()
    }
}

@Composable
fun ScreenAmbientBackdrop(
    library: LibraryManager,
    track: Track?,
    style: ScreenBlurStyle,
    oledMode: Boolean,
    blurIntensity: Float = 0.67f
) {
    if (style == ScreenBlurStyle.ARTWORK && track != null) {
        StaticBlurredBackdrop(
            library = library,
            track = track,
            blurEnabled = true,
            backdropDarkness = if (oledMode) 1.95f else 1.65f,
            blurIntensity = blurIntensity
        )
    } else {
        val baseBg = PulseTheme.Background
        val topAlpha = if (oledMode) 0.15f else 0.24f
        val bottomAlpha = if (oledMode) 0.06f else 0.10f
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val topBrush = Brush.radialGradient(
                        colors = listOf(
                            PulseTheme.Accent.copy(alpha = topAlpha),
                            PulseTheme.Accent.copy(alpha = topAlpha * 0.35f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.5f, size.height * 0.12f),
                        radius = maxOf(size.width, size.height) * 0.65f
                    )
                    val bottomBrush = Brush.radialGradient(
                        colors = listOf(
                            PulseTheme.Accent.copy(alpha = bottomAlpha),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.85f, size.height * 0.88f),
                        radius = maxOf(size.width, size.height) * 0.55f
                    )
                    onDrawBehind {
                        drawRect(baseBg)
                        drawRect(topBrush)
                        drawRect(bottomBrush)
                    }
                }
        )
    }
}

@Composable
fun TrackRow(
    library: LibraryManager,
    track: Track,
    isActive: Boolean,
    isPlaying: Boolean,
    onTap: () -> Unit,
    onToggleFavorite: () -> Unit,
    onEditLyrics: () -> Unit,
    onOpenDSP: () -> Unit,
    onPlayNext: (() -> Unit)? = null,
    onAddToQueue: (() -> Unit)? = null
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var playlistPickerOpen by remember { mutableStateOf(false) }
    val s = LocalStrings.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onTap)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ArtworkImage(
            library = library,
            track = track,
            cornerRadius = 8.dp,
            modifier = Modifier.size(50.dp)
        )

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = track.title,
                    style = PulseTheme.ListTitleStyle,
                    color = if (isActive) PulseTheme.Accent else Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (isActive && isPlaying) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                        contentDescription = null,
                        tint = PulseTheme.Accent,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
            Text(
                text = track.artist,
                style = PulseTheme.ListSubtitleStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Text(
            text = track.formattedDuration,
            style = PulseTheme.TechMonoStyle.copy(fontSize = 13.sp),
            color = PulseTheme.SecondaryText
        )

        Box {
            IconButton(
                onClick = { menuExpanded = true },
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreHoriz,
                    contentDescription = s.menu,
                    tint = Color.White.copy(alpha = 0.7f),
                    modifier = Modifier.size(20.dp)
                )
            }

            if (menuExpanded) {
                DropdownMenu(
                    expanded = true,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = PulseTheme.ElevatedSurface
                ) {
                if (onPlayNext != null) {
                    DropdownMenuItem(
                        text = { Text(s.playNext, color = Color.White, fontWeight = FontWeight.Medium) },
                        leadingIcon = { Icon(Icons.Rounded.Add, null, tint = Color.White) },
                        onClick = {
                            menuExpanded = false
                            onPlayNext()
                        }
                    )
                }
                if (onAddToQueue != null) {
                    DropdownMenuItem(
                        text = { Text(s.addToQueue, color = Color.White, fontWeight = FontWeight.Medium) },
                        leadingIcon = { Icon(Icons.Rounded.Add, null, tint = Color.White) },
                        onClick = {
                            menuExpanded = false
                            onAddToQueue()
                        }
                    )
                }
                DropdownMenuItem(
                    text = {
                        Text(
                            if (track.isFavorite) s.removeFromFavorites else s.addToFavorites,
                            color = Color.White,
                            fontWeight = FontWeight.Medium
                        )
                    },
                    leadingIcon = {
                        Icon(
                            if (track.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            null,
                            tint = if (track.isFavorite) PulseTheme.Accent else Color.White
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onToggleFavorite()
                    }
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            if (s.isEnglish) "Add to Playlist" else "Добавить в плейлист",
                            color = Color.White,
                            fontWeight = FontWeight.Medium
                        )
                    },
                    leadingIcon = { Icon(Icons.Rounded.Add, null, tint = Color.White) },
                    onClick = {
                        menuExpanded = false
                        playlistPickerOpen = true
                    }
                )
                DropdownMenuItem(
                    text = { Text(s.lrcEditor, color = Color.White, fontWeight = FontWeight.Medium) },
                    leadingIcon = { Icon(Icons.Rounded.Lyrics, null, tint = Color.White) },
                    onClick = {
                        menuExpanded = false
                        onEditLyrics()
                    }
                )
                }
            }
            if (playlistPickerOpen) {
                val playlists by library.playlistManager.playlists.collectAsState()
                DropdownMenu(
                    expanded = true,
                    onDismissRequest = { playlistPickerOpen = false },
                    containerColor = PulseTheme.ElevatedSurface
                ) {
                    if (playlists.isEmpty()) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (s.isEnglish) "No playlists yet" else "Плейлистов пока нет",
                                    color = PulseTheme.SecondaryText
                                )
                            },
                            onClick = { playlistPickerOpen = false }
                        )
                    } else {
                        playlists.forEach { pl ->
                            DropdownMenuItem(
                                text = { Text(pl.name, color = Color.White, fontWeight = FontWeight.Medium) },
                                onClick = {
                                    library.playlistManager.addTrack(pl.id, track)
                                    playlistPickerOpen = false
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
fun ScanProgressCard(
    progress: ScanProgress,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = Color(0xFFFF2D55)
    val targetFraction = if (progress.totalCount > 0) {
        (progress.processedCount.toFloat() / progress.totalCount.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        label = "scanProgressFraction"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(PulseTheme.CardSurface.copy(alpha = 0.94f))
            .border(0.5.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (progress.isScanning) {
                CircularProgressIndicator(
                    color = accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp)
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = Color(0xFF4ADE80),
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = progress.stageTitle,
                    style = PulseTheme.TechMonoStyle.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (progress.currentFileName.isNotEmpty()) {
                    Text(
                        text = progress.currentFileName,
                        fontSize = 12.sp,
                        color = PulseTheme.SecondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (progress.isScanning) {
                IconButton(onClick = onCancel, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = LocalStrings.current.cancelScan,
                        tint = PulseTheme.SecondaryText,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        if (progress.totalCount > 0) {
            LinearProgressIndicator(
                progress = { animatedFraction },
                color = accent,
                trackColor = Color.White.copy(alpha = 0.10f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
            )
        } else {
            LinearProgressIndicator(
                color = accent,
                trackColor = Color.White.copy(alpha = 0.10f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
            )
        }
    }
}

@Composable
fun PulseMainTopBar(
    title: String,
    onRescan: () -> Unit,
    onOpenFolderPicker: () -> Unit,
    onOpenImportFile: () -> Unit,
    onOpenSettings: (() -> Unit)? = null,
    onOpenSearch: (() -> Unit)? = null,
    showRescanAndAdd: Boolean = true,
    modifier: Modifier = Modifier
) {
    val s = LocalStrings.current
    var addMenuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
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
                text = title,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            if (showRescanAndAdd) {
                IconButton(onClick = onRescan, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.Refresh, contentDescription = s.refresh, tint = PulseTheme.Accent)
                }

                Box {
                    IconButton(onClick = { addMenuExpanded = true }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.Add, contentDescription = s.add, tint = PulseTheme.Accent)
                    }
                    DropdownMenu(
                        expanded = addMenuExpanded,
                        onDismissRequest = { addMenuExpanded = false },
                        containerColor = PulseTheme.ElevatedSurface
                    ) {
                        DropdownMenuItem(
                            text = { Text(s.pickFolder, color = Color.White) },
                            leadingIcon = { Icon(Icons.Rounded.CreateNewFolder, null, tint = PulseTheme.Accent) },
                            onClick = {
                                addMenuExpanded = false
                                onOpenFolderPicker()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(s.importFile, color = Color.White) },
                            leadingIcon = { Icon(Icons.Rounded.Add, null, tint = PulseTheme.Accent) },
                            onClick = {
                                addMenuExpanded = false
                                onOpenImportFile()
                            }
                        )
                    }
                }
            }

            if (onOpenSearch != null) {
                IconButton(onClick = onOpenSearch, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.Search, contentDescription = s.searchTitle, tint = PulseTheme.Accent)
                }
            } else if (onOpenSettings != null) {
                IconButton(onClick = onOpenSettings, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.Settings, contentDescription = s.tabSettings, tint = PulseTheme.Accent)
                }
            }
        }
        HorizontalDivider(color = PulseTheme.DividerColor)
    }
}
