package dev.shelt33r.pulsedsp.ui.screens

import android.content.Context
import android.content.Intent
import android.media.MediaRouter
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.DeleteOutline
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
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
import dev.shelt33r.pulsedsp.ui.theme.LocalLayoutConfig
import dev.shelt33r.pulsedsp.ui.theme.LocalStrings
import dev.shelt33r.pulsedsp.ui.theme.LyricsAlignmentOption
import dev.shelt33r.pulsedsp.ui.theme.LyricsFontOption
import dev.shelt33r.pulsedsp.ui.theme.PulseTheme
import dev.shelt33r.pulsedsp.ui.theme.toFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

enum class PlayerDisplayMode {
    ARTWORK,
    LYRICS,
    QUEUE
}

private val FavoriteCrimson = Color(0xFFFF2D55)

@Composable
fun FullPlayerScreen(
    library: LibraryManager,
    playback: PlaybackController,
    lyricsManager: LyricsManager,
    hasOpenModal: Boolean = false,
    keepScreenOnPlayer: Boolean = false,
    keepScreenOnLyrics: Boolean = false,
    powerSavingMode: Boolean = false,
    playerBlurEnabled: Boolean = true,
    backdropDarkness: Float = 1.0f,
    blurIntensity: Float = 0.67f,
    artworkCornerRadiusDp: Float = 16f,
    lyricsFontOption: LyricsFontOption = LyricsFontOption.DEFAULT,
    lyricsFontSizeSp: Float = 27f,
    lyricsAlignment: LyricsAlignmentOption = LyricsAlignmentOption.CENTER,
    onlineLyricsEnabled: Boolean = false,
    onDismiss: () -> Unit,
    onSwipeDismissComplete: () -> Unit = onDismiss,
    onOpenDSP: () -> Unit,
    onOpenLrcEditor: (Track) -> Unit,
    onImportLrc: () -> Unit,
    onOpenAlbum: ((String) -> Unit)? = null,
    onOpenArtist: ((String) -> Unit)? = null
) {
    val s = LocalStrings.current
    val track by playback.currentTrack.collectAsStateWithLifecycle()

    val isPlaying by playback.isPlaying.collectAsStateWithLifecycle()
    var displayMode by rememberSaveable { mutableStateOf(PlayerDisplayMode.ARTWORK) }
    val initialAccent = remember(track?.id, track?.artworkFileName, playerBlurEnabled, blurIntensity) {
        if (!playerBlurEnabled || track == null) {
            PulseTheme.Accent
        } else {
            val key = track!!.artworkFileName ?: track!!.id
            dev.shelt33r.pulsedsp.ui.theme.ArtworkBackdropCache.getCached(key, blurIntensity)?.accentColor
                ?: PulseTheme.Accent
        }
    }
    var accentColor by remember(track?.id, track?.artworkFileName, playerBlurEnabled, blurIntensity) {
        mutableStateOf(initialAccent)
    }
    var showOutputPicker by remember { mutableStateOf(false) }
    var showSleepTimerDialog by remember { mutableStateOf(false) }
    var lyricsMenuExpanded by remember { mutableStateOf(false) }
    val sleepEndMs by playback.sleepTimerEndEpochMs.collectAsStateWithLifecycle()
    val sleepEndOfTrack by playback.sleepTimerEndOfTrack.collectAsStateWithLifecycle()
    var sleepTick by remember { mutableStateOf(0) }
    val playerLifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(sleepEndMs, playerLifecycleOwner) {
        if (sleepEndMs != null) {
            playerLifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    sleepTick++
                    delay(60_000L)
                }
            }
        }
    }

    val view = LocalView.current
    val shouldKeepScreenOn = keepScreenOnPlayer ||
        (keepScreenOnLyrics && displayMode == PlayerDisplayMode.LYRICS)
    DisposableEffect(view, shouldKeepScreenOn) {
        val previous = view.keepScreenOn
        if (shouldKeepScreenOn) {
            view.keepScreenOn = true
        }
        onDispose {
            view.keepScreenOn = previous
        }
    }

    val anyModalOpen = hasOpenModal || showOutputPicker || showSleepTimerDialog
    val density = LocalDensity.current
    val playerDismissThresholdPx = with(density) { 150.dp.toPx() }
    val lyricsDismissThresholdPx = with(density) { 95.dp.toPx() }
    var rawPlayerDragOffsetY by remember { mutableFloatStateOf(0f) }
    var isPlayerDragging by remember { mutableStateOf(false) }
    val playerDragOffsetY = remember { Animatable(0f) }
    val lyricsDragOffsetY = remember { Animatable(0f) }
    var containerHeightPx by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    var playerDragJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var lyricsDragJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    val snapPlayerDragBy: (Float) -> Unit = { dragAmount ->
        if (!isPlayerDragging) {
            playerDragJob?.cancel()
            rawPlayerDragOffsetY = playerDragOffsetY.value
            isPlayerDragging = true
        }
        rawPlayerDragOffsetY = (rawPlayerDragOffsetY + dragAmount).coerceAtLeast(0f)
    }
    val finishPlayerDrag: () -> Unit = {
        val currentY = if (isPlayerDragging) rawPlayerDragOffsetY else playerDragOffsetY.value
        isPlayerDragging = false
        playerDragJob?.cancel()
        playerDragJob = scope.launch {
            playerDragOffsetY.snapTo(currentY)
            if (currentY > playerDismissThresholdPx) {
                if (containerHeightPx > 0f) {
                    playerDragOffsetY.animateTo(
                        targetValue = containerHeightPx,
                        animationSpec = tween(durationMillis = 190, easing = FastOutLinearInEasing)
                    )
                    onSwipeDismissComplete()
                } else {
                    onDismiss()
                }
            } else {
                playerDragOffsetY.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
            }
        }
    }
    val cancelPlayerDrag: () -> Unit = {
        val currentY = if (isPlayerDragging) rawPlayerDragOffsetY else playerDragOffsetY.value
        isPlayerDragging = false
        playerDragJob?.cancel()
        playerDragJob = scope.launch {
            playerDragOffsetY.snapTo(currentY)
            playerDragOffsetY.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
        }
    }
    val snapLyricsDragBy: (Float) -> Unit = { dragAmount ->
        val next = (lyricsDragOffsetY.value + dragAmount).coerceAtLeast(0f)
        lyricsDragJob?.cancel()
        lyricsDragJob = scope.launch { lyricsDragOffsetY.snapTo(next) }
    }
    val finishLyricsDrag: () -> Unit = {
        lyricsDragJob?.cancel()
        lyricsDragJob = scope.launch {
            if (lyricsDragOffsetY.value > lyricsDismissThresholdPx) {
                lyricsDragOffsetY.snapTo(0f)
                displayMode = PlayerDisplayMode.ARTWORK
            } else {
                lyricsDragOffsetY.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
            }
        }
    }
    val cancelLyricsDrag: () -> Unit = {
        lyricsDragJob?.cancel()
        lyricsDragJob = scope.launch {
            lyricsDragOffsetY.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
        }
    }

    LaunchedEffect(Unit) {
        playerDragOffsetY.snapTo(0f)
        lyricsDragOffsetY.snapTo(0f)
    }

    LaunchedEffect(displayMode) {
        lyricsDragJob?.cancel()
        lyricsDragOffsetY.snapTo(0f)
        if (displayMode != PlayerDisplayMode.ARTWORK) {
            playerDragJob?.cancel()
            playerDragOffsetY.snapTo(0f)
        }
    }

    val dragCornerShape = remember { RoundedCornerShape(24.dp) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerHeightPx = it.height.toFloat() }
            .graphicsLayer {
                val dragY = if (isPlayerDragging) rawPlayerDragOffsetY else playerDragOffsetY.value
                translationY = dragY
                if (dragY > 2f) {
                    clip = true
                    shape = dragCornerShape
                } else {
                    clip = false
                }
            }
            .background(PulseTheme.PlayerBackground)
    ) {
        StaticBlurredBackdrop(
            library = library,
            track = track,
            blurEnabled = playerBlurEnabled,
            backdropDarkness = backdropDarkness,
            blurIntensity = blurIntensity,
            onAccentColor = { accentColor = it }
        )

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
        val useTwoPane = maxWidth > maxHeight
        if (useTwoPane) {
            val sleepTimerActive = sleepEndOfTrack || sleepEndMs != null
            val swipeToDismissModifier: Modifier = Modifier.pointerInput(anyModalOpen) {
                if (anyModalOpen) return@pointerInput
                detectVerticalDragGestures(
                    onVerticalDrag = { _, dragAmount -> snapPlayerDragBy(dragAmount) },
                    onDragEnd = { finishPlayerDrag() },
                    onDragCancel = { cancelPlayerDrag() }
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(28.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Left pane (0.45f): Top-left dismiss button + centered high-res square artwork + swipe-down to close
                Box(
                    modifier = Modifier
                        .weight(0.45f)
                        .fillMaxHeight()
                        .then(swipeToDismissModifier)
                ) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds()
                            .padding(horizontal = 8.dp, vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val artSize = minOf(maxWidth * 0.90f, maxHeight * 0.88f)
                        SwipeableArtworkCarousel(
                            library = library,
                            playback = playback,
                            track = track,
                            isPlaying = isPlaying,
                            artSize = artSize,
                            cornerRadiusDp = artworkCornerRadiusDp,
                            swipeEnabled = !anyModalOpen,
                            onNextTrack = { playback.nextTrack() },
                            onPreviousTrack = { playback.previousTrackForce() },
                            onSwipeDownDrag = snapPlayerDragBy,
                            onSwipeDownEnd = finishPlayerDrag
                        )
                    }

                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.35f))
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = s.back,
                            tint = Color.White,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                // Right pane (0.55f): Centered controls by default; smooth toggle to Lyrics or Queue
                Box(
                    modifier = Modifier
                        .weight(0.55f)
                        .fillMaxHeight()
                        .then(if (displayMode == PlayerDisplayMode.ARTWORK) swipeToDismissModifier else Modifier),
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedContent(
                        targetState = displayMode,
                        transitionSpec = {
                            fadeIn(tween(220)) togetherWith fadeOut(tween(180))
                        },
                        label = "landscapeRightPaneMode",
                        modifier = Modifier.fillMaxSize()
                    ) { mode ->
                        when (mode) {
                            PlayerDisplayMode.ARTWORK -> {
                                val artScrollState = rememberScrollState()
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(
                                            state = artScrollState,
                                            enabled = artScrollState.maxValue in 1 until Int.MAX_VALUE
                                        )
                                        .padding(start = 8.dp, end = 8.dp, bottom = 4.dp),
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    // Balanced header: heart centered with title (1 or 2 lines), artist centered below
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Spacer(modifier = Modifier.size(44.dp))
                                            Text(
                                                text = track?.title ?: s.noActiveTrack,
                                                color = Color.White,
                                                fontSize = 23.sp,
                                                fontWeight = FontWeight.Bold,
                                                textAlign = TextAlign.Center,
                                                maxLines = 2,
                                                lineHeight = 27.sp,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            IconButton(
                                                onClick = { track?.let { library.toggleFavorite(it) } },
                                                modifier = Modifier.size(44.dp)
                                            ) {
                                                Icon(
                                                    imageVector = if (track?.isFavorite == true) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                                    contentDescription = s.favorites,
                                                    tint = if (track?.isFavorite == true) FavoriteCrimson else Color.White.copy(alpha = 0.85f),
                                                    modifier = Modifier.size(24.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = track?.artist.orEmpty(),
                                            color = Color.White.copy(alpha = 0.72f),
                                            fontSize = 15.sp,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .padding(horizontal = 44.dp)
                                                .offset(y = (-6).dp)
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(12.dp))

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
                                        },
                                        onOpenSleepTimer = { showSleepTimerDialog = true },
                                        sleepTimerActive = sleepTimerActive,
                                        compactVertical = true
                                    )
                                }
                            }

                            PlayerDisplayMode.LYRICS -> {
                                Column(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Spacer(modifier = Modifier.size(44.dp))
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                text = track?.title ?: s.noActiveTrack,
                                                color = Color.White,
                                                fontSize = 18.sp,
                                                fontWeight = FontWeight.Bold,
                                                textAlign = TextAlign.Center,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = track?.artist.orEmpty(),
                                                color = Color.White.copy(alpha = 0.68f),
                                                fontSize = 13.5.sp,
                                                textAlign = TextAlign.Center,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        IconButton(
                                            onClick = { track?.let { library.toggleFavorite(it) } },
                                            modifier = Modifier.size(44.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (track?.isFavorite == true) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                                contentDescription = s.favorites,
                                                tint = if (track?.isFavorite == true) FavoriteCrimson else Color.White.copy(alpha = 0.8f)
                                            )
                                        }
                                    }

                                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                        LyricsModeContent(
                                            playback = playback,
                                            lyricsManager = lyricsManager,
                                            onlineLyricsEnabled = onlineLyricsEnabled,
                                            lyricsFontOption = lyricsFontOption,
                                            lyricsFontSizeSp = lyricsFontSizeSp,
                                            lyricsAlignment = lyricsAlignment,
                                            lyricsDragOffsetY = lyricsDragOffsetY,
                                            lyricsDismissThresholdPx = lyricsDismissThresholdPx,
                                            onCloseLyrics = { displayMode = PlayerDisplayMode.ARTWORK },
                                            onOpenEditor = { track?.let(onOpenLrcEditor) },
                                            onRetrySearch = { lyricsManager.loadLyrics(track, forceNetworkRetry = true) }
                                        )
                                    }

                                    PlayerSecondaryActionsRow(
                                        displayMode = displayMode,
                                        onToggleLyrics = { displayMode = PlayerDisplayMode.ARTWORK },
                                        onOpenOutputPicker = { showOutputPicker = true },
                                        onOpenDSP = onOpenDSP,
                                        onOpenSleepTimer = { showSleepTimerDialog = true },
                                        sleepTimerActive = sleepTimerActive,
                                        onToggleQueue = { displayMode = PlayerDisplayMode.QUEUE },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 24.dp, vertical = 8.dp)
                                    )
                                }
                            }

                            PlayerDisplayMode.QUEUE -> {
                                Column(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        Text(
                                            text = s.queueLabel,
                                            color = Color.White,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Bold,
                                            textAlign = TextAlign.Center
                                        )
                                    }

                                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                        QueueModeContent(library = library, playback = playback)
                                    }

                                    PlayerSecondaryActionsRow(
                                        displayMode = displayMode,
                                        onToggleLyrics = { displayMode = PlayerDisplayMode.LYRICS },
                                        onOpenOutputPicker = { showOutputPicker = true },
                                        onOpenDSP = onOpenDSP,
                                        onOpenSleepTimer = { showSleepTimerDialog = true },
                                        sleepTimerActive = sleepTimerActive,
                                        onToggleQueue = { displayMode = PlayerDisplayMode.ARTWORK },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 24.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (showSleepTimerDialog) {
                SleepTimerDialog(
                    playback = playback,
                    isActive = sleepTimerActive,
                    onDismiss = { showSleepTimerDialog = false }
                )
            }
        } else {

        Column(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(displayMode, anyModalOpen) {
                    if (anyModalOpen || displayMode != PlayerDisplayMode.ARTWORK) return@pointerInput
                    detectVerticalDragGestures(
                        onVerticalDrag = { _, dragAmount -> snapPlayerDragBy(dragAmount) },
                        onDragEnd = { finishPlayerDrag() },
                        onDragCancel = { cancelPlayerDrag() }
                    )
                }
        ) {
            // Top bar with mode-aware vertical swipe-down gesture & 40dp close button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .zIndex(10f)
                    .pointerInput(displayMode, anyModalOpen) {
                        if (anyModalOpen) return@pointerInput
                        detectVerticalDragGestures(
                            onVerticalDrag = { _, dragAmount ->
                                when (displayMode) {
                                    PlayerDisplayMode.LYRICS, PlayerDisplayMode.QUEUE -> snapLyricsDragBy(dragAmount)
                                    PlayerDisplayMode.ARTWORK -> snapPlayerDragBy(dragAmount)
                                }
                            },
                            onDragEnd = {
                                when (displayMode) {
                                    PlayerDisplayMode.LYRICS, PlayerDisplayMode.QUEUE -> finishLyricsDrag()
                                    PlayerDisplayMode.ARTWORK -> finishPlayerDrag()
                                }
                            },
                            onDragCancel = {
                                cancelLyricsDrag()
                                cancelPlayerDrag()
                            }
                        )
                    }
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.size(width = 48.dp, height = 36.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.32f))
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = s.back,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                // iOS-style grabber pill: tap or swipe down to collapse the player
                Box(
                    modifier = Modifier
                        .size(width = 72.dp, height = 28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(38.dp)
                            .height(5.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.3f))
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                Box(
                    modifier = Modifier.widthIn(min = 48.dp).height(36.dp),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    if (displayMode != PlayerDisplayMode.LYRICS && (sleepEndOfTrack || sleepEndMs != null)) {
                        val badgeLabel = remember(sleepEndMs, sleepEndOfTrack, sleepTick, s.isEnglish) {
                            if (sleepEndOfTrack) {
                                if (s.isEnglish) "End" else "Конец"
                            } else {
                                val remSec = playback.sleepTimerRemainingSeconds()
                                val m = maxOf(1, (remSec + 59) / 60)
                                "$m${if (s.isEnglish) "m" else "м"}"
                            }
                        }
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.14f))
                                .clickable { playback.cancelSleepTimer() }
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Bedtime,
                                contentDescription = if (s.isEnglish) "Sleep Timer" else "Таймер сна",
                                tint = Color.White,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = badgeLabel,
                                style = PulseTheme.TechMonoStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
                                color = Color.White
                            )
                        }
                    }
                    androidx.compose.animation.AnimatedVisibility(
                        visible = displayMode == PlayerDisplayMode.LYRICS,
                        enter = fadeIn(tween(260, easing = FastOutSlowInEasing)) +
                            scaleIn(tween(260, easing = FastOutSlowInEasing), initialScale = 0.85f),
                        exit = fadeOut(tween(180, easing = FastOutSlowInEasing)) +
                            scaleOut(tween(180, easing = FastOutSlowInEasing), targetScale = 0.85f)
                    ) {
                        Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.16f))
                                    .clickable { lyricsMenuExpanded = true },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.MoreHoriz, contentDescription = s.lyricsLabel, tint = Color.White, modifier = Modifier.size(22.dp))
                            }

                            DropdownMenu(
                                expanded = lyricsMenuExpanded,
                                onDismissRequest = { lyricsMenuExpanded = false },
                                containerColor = PulseTheme.ElevatedSurface
                            ) {
                                track?.let { t ->
                                    DropdownMenuItem(
                                        text = { Text(s.lrcEditor, color = Color.White) },
                                        leadingIcon = { Icon(Icons.Rounded.FormatQuote, null, tint = Color.White) },
                                        onClick = {
                                            lyricsMenuExpanded = false
                                            onOpenLrcEditor(t)
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(s.importLrc, color = Color.White) },
                                    leadingIcon = { Icon(Icons.Rounded.UploadFile, null, tint = Color.White) },
                                    onClick = {
                                        lyricsMenuExpanded = false
                                        onImportLrc()
                                    }
                                )
                                val lyrState by lyricsManager.state.collectAsState()
                                val hasSavableLyrics = lyrState is LyricsState.Synced || lyrState is LyricsState.Plain
                                val activeTrack = track
                                if (hasSavableLyrics && activeTrack != null) {
                                    val ctx = LocalContext.current
                                    DropdownMenuItem(
                                        text = { Text(s.saveLyricsToLrc, color = Color.White) },
                                        leadingIcon = { Icon(Icons.Rounded.UploadFile, null, tint = Color.White) },
                                        onClick = {
                                            lyricsMenuExpanded = false
                                            if (lyricsManager.saveCurrentLyricsToFile(activeTrack)) {
                                                android.widget.Toast.makeText(ctx, s.lyricsSavedToFile, android.widget.Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(s.deleteLyrics, color = Color(0xFFFF453A)) },
                                        leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = Color(0xFFFF453A)) },
                                        onClick = {
                                            lyricsMenuExpanded = false
                                            lyricsManager.deleteLyrics(activeTrack)
                                            android.widget.Toast.makeText(ctx, s.lyricsDeleted, android.widget.Toast.LENGTH_SHORT).show()
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(s.retryLyricsSearch, color = Color.White) },
                                    leadingIcon = { Icon(Icons.Rounded.Refresh, null, tint = Color.White) },
                                    onClick = {
                                        lyricsMenuExpanded = false
                                        lyricsManager.loadLyrics(track, forceNetworkRetry = true)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Main content area
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds()
            ) {
                AnimatedContent(
                    targetState = displayMode,
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = {
                        val transition = when {
                            powerSavingMode -> {
                                fadeIn(tween(160, easing = FastOutSlowInEasing)) togetherWith
                                    fadeOut(tween(120, easing = FastOutSlowInEasing))
                            }
                            targetState == PlayerDisplayMode.LYRICS -> {
                                (fadeIn(tween(340, easing = FastOutSlowInEasing)) +
                                    slideInVertically(tween(380, easing = FastOutSlowInEasing)) { it / 10 } +
                                    scaleIn(tween(380, easing = FastOutSlowInEasing), initialScale = 0.96f)) togetherWith
                                    (fadeOut(tween(240, easing = FastOutSlowInEasing)) +
                                        scaleOut(tween(300, easing = FastOutSlowInEasing), targetScale = 0.94f))
                            }
                            initialState == PlayerDisplayMode.LYRICS && targetState == PlayerDisplayMode.ARTWORK -> {
                                (fadeIn(tween(320, easing = FastOutSlowInEasing)) +
                                    scaleIn(tween(360, easing = FastOutSlowInEasing), initialScale = 0.94f)) togetherWith
                                    (fadeOut(tween(240, easing = FastOutSlowInEasing)) +
                                        slideOutVertically(tween(300, easing = FastOutSlowInEasing)) { it / 10 })
                            }
                            else -> {
                                (fadeIn(tween(280, easing = FastOutSlowInEasing)) +
                                    slideInVertically(tween(320, easing = FastOutSlowInEasing)) { it / 14 }) togetherWith
                                    fadeOut(tween(220, easing = FastOutSlowInEasing))
                            }
                        }
                        transition using SizeTransform(clip = false)
                    },
                    label = "PlayerDisplayModeTransition"
                ) { targetMode ->
                    when (targetMode) {
                        PlayerDisplayMode.ARTWORK -> ArtworkModeContent(
                            library = library,
                            playback = playback,
                            track = track,
                            isPlaying = isPlaying,
                            cornerRadiusDp = artworkCornerRadiusDp,
                            swipeEnabled = !anyModalOpen,
                            onSwipeDownDrag = snapPlayerDragBy,
                            onSwipeDownEnd = finishPlayerDrag,
                            onToggleFavorite = { track?.let { library.toggleFavorite(it) } },
                            onOpenLrcEditor = { track?.let(onOpenLrcEditor) },
                            onImportLrc = onImportLrc,
                            onOpenDSP = onOpenDSP,
                            onNextTrack = { playback.nextTrack() },
                            onPreviousTrack = { playback.previousTrackForce() },
                            onDismissPlayer = onDismiss,
                            onOpenAlbum = onOpenAlbum,
                            onOpenArtist = onOpenArtist
                        )
                        PlayerDisplayMode.LYRICS -> LyricsModeContent(
                            playback = playback,
                            lyricsManager = lyricsManager,
                            onlineLyricsEnabled = onlineLyricsEnabled,
                            lyricsFontOption = lyricsFontOption,
                            lyricsFontSizeSp = lyricsFontSizeSp,
                            lyricsAlignment = lyricsAlignment,
                            lyricsDragOffsetY = lyricsDragOffsetY,
                            lyricsDismissThresholdPx = lyricsDismissThresholdPx,
                            onCloseLyrics = {
                                scope.launch {
                                    lyricsDragOffsetY.snapTo(0f)
                                    displayMode = PlayerDisplayMode.ARTWORK
                                }
                            },
                            onOpenEditor = { track?.let(onOpenLrcEditor) },
                            onRetrySearch = { lyricsManager.loadLyrics(track, forceNetworkRetry = true) }
                        )
                        PlayerDisplayMode.QUEUE -> QueueModeContent(
                            library = library,
                            playback = playback
                        )
                    }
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
        }
    }

    if (showOutputPicker) {
        AudioOutputRouteDialog(onDismiss = { showOutputPicker = false })
    }
}

@Composable
private fun SwipeableArtworkCarousel(
    library: LibraryManager,
    playback: PlaybackController,
    track: Track?,
    isPlaying: Boolean,
    artSize: androidx.compose.ui.unit.Dp,
    cornerRadiusDp: Float,
    swipeEnabled: Boolean,
    onNextTrack: () -> Unit,
    onPreviousTrack: () -> Unit,
    onSwipeDownDrag: (Float) -> Unit,
    onSwipeDownEnd: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val queue by playback.queue.collectAsStateWithLifecycle()
    val currentIndex by playback.currentIndex.collectAsStateWithLifecycle()
    val repeatMode by playback.repeatMode.collectAsStateWithLifecycle()

    val nextTrackItem = remember(queue, currentIndex, repeatMode) {
        when {
            queue.isEmpty() -> null
            currentIndex + 1 < queue.size -> queue[currentIndex + 1]
            repeatMode == RepeatMode.ALL -> queue.first()
            else -> null
        }
    }
    val prevTrackItem = remember(queue, currentIndex, repeatMode) {
        when {
            queue.isEmpty() -> null
            currentIndex - 1 >= 0 -> queue[currentIndex - 1]
            repeatMode == RepeatMode.ALL -> queue.last()
            else -> null
        }
    }

    val artworkOffsetX = remember { Animatable(0f) }
    var isArtworkTransitioning by remember { mutableStateOf(false) }
    var artworkDragJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    val currentSwipeEnabled by rememberUpdatedState(swipeEnabled)
    val currentNextTrack by rememberUpdatedState(nextTrackItem)
    val currentPrevTrack by rememberUpdatedState(prevTrackItem)
    val currentOnNextTrack by rememberUpdatedState(onNextTrack)
    val currentOnPreviousTrack by rememberUpdatedState(onPreviousTrack)
    val currentOnSwipeDownDrag by rememberUpdatedState(onSwipeDownDrag)
    val currentOnSwipeDownEnd by rememberUpdatedState(onSwipeDownEnd)

    Box(
        modifier = Modifier
            .size(artSize)
            .pointerInput(Unit) {
                val gapPx = 18.dp.toPx()
                val thresholdPx = 80.dp.toPx()
                var totalDragX = 0f
                var totalDragY = 0f
                var gestureLockedHorizontal = false
                var gestureDecided = false
                detectDragGestures(
                    onDragStart = {
                        totalDragX = 0f
                        totalDragY = 0f
                        gestureLockedHorizontal = false
                        gestureDecided = false
                    },
                    onDrag = { change, dragAmount ->
                        if (currentSwipeEnabled && !isArtworkTransitioning) {
                            totalDragX += dragAmount.x
                            totalDragY += dragAmount.y
                            if (!gestureDecided && (abs(totalDragX) > 10f || abs(totalDragY) > 10f)) {
                                gestureDecided = true
                                gestureLockedHorizontal = abs(totalDragX) > abs(totalDragY) * 1.3f
                            }
                            if (gestureLockedHorizontal) {
                                change.consume()
                                val clamped = totalDragX.let { dx ->
                                    if (dx > 0f && currentPrevTrack == null) dx * 0.25f
                                    else if (dx < 0f && currentNextTrack == null) dx * 0.25f
                                    else dx
                                }
                                artworkDragJob?.cancel()
                                artworkDragJob = scope.launch {
                                    artworkOffsetX.snapTo(clamped)
                                }
                            } else if (gestureDecided) {
                                change.consume()
                                currentOnSwipeDownDrag(dragAmount.y)
                            }
                        }
                    },
                    onDragCancel = {
                        if (!isArtworkTransitioning) {
                            if (gestureLockedHorizontal) {
                                artworkDragJob?.cancel()
                                artworkDragJob = scope.launch {
                                    artworkOffsetX.animateTo(0f, spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMedium))
                                }
                            } else if (gestureDecided) {
                                currentOnSwipeDownEnd()
                            }
                        }
                        gestureDecided = false
                        gestureLockedHorizontal = false
                    },
                    onDragEnd = {
                        if (!isArtworkTransitioning) {
                            if (gestureLockedHorizontal) {
                                val nextItem = currentNextTrack
                                val prevItem = currentPrevTrack
                                val triggerRight = totalDragX >= thresholdPx && prevItem != null
                                val triggerLeft = totalDragX <= -thresholdPx && nextItem != null
                                artworkDragJob?.cancel()
                                if (triggerRight || triggerLeft) {
                                    isArtworkTransitioning = true
                                    val pageStridePx = size.width.toFloat() + gapPx
                                    val targetOffset = if (triggerRight) pageStridePx else -pageStridePx
                                    artworkDragJob = scope.launch {
                                        artworkOffsetX.animateTo(
                                            targetOffset,
                                            tween(160, easing = FastOutSlowInEasing)
                                        )
                                        if (triggerRight) currentOnPreviousTrack() else currentOnNextTrack()
                                        artworkOffsetX.snapTo(0f)
                                        isArtworkTransitioning = false
                                    }
                                } else {
                                    artworkDragJob = scope.launch {
                                        artworkOffsetX.animateTo(0f, spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMedium))
                                    }
                                }
                            } else if (gestureDecided) {
                                currentOnSwipeDownEnd()
                            }
                        }
                        gestureDecided = false
                        gestureLockedHorizontal = false
                    }
                )
            }
    ) {
        val density = LocalDensity.current
        val cardSizePx = with(density) { artSize.toPx() }
        val gapPx = with(density) { 18.dp.toPx() }
        val stridePx = cardSizePx + gapPx
        val showPrevNeighbor by remember { derivedStateOf { artworkOffsetX.value > 0.5f } }
        val showNextNeighbor by remember { derivedStateOf { artworkOffsetX.value < -0.5f } }

        // Left neighbor: previous track (revealed when swiping right →)
        if (prevTrackItem != null && showPrevNeighbor) {
            ArtworkImage(
                library = library,
                track = prevTrackItem,
                cornerRadius = cornerRadiusDp.dp,
                thumbnail = false,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = artworkOffsetX.value - stridePx
                    }
            )
        }

        // Right neighbor: next track (revealed when swiping left ←)
        if (nextTrackItem != null && showNextNeighbor) {
            ArtworkImage(
                library = library,
                track = nextTrackItem,
                cornerRadius = cornerRadiusDp.dp,
                thumbnail = false,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = artworkOffsetX.value + stridePx
                    }
            )
        }

        // Center: active track artwork
        val artworkShape = remember(cornerRadiusDp) { RoundedCornerShape(cornerRadiusDp.dp) }
        ArtworkImage(
            library = library,
            track = track,
            cornerRadius = cornerRadiusDp.dp,
            thumbnail = false,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = artworkOffsetX.value
                }
                .shadow(
                    elevation = 10.dp,
                    shape = artworkShape,
                    ambientColor = Color.Black.copy(alpha = 0.25f),
                    spotColor = Color.Black.copy(alpha = 0.30f)
                )
        )
    }
}

@Composable
private fun ArtworkModeContent(
    library: LibraryManager,
    playback: PlaybackController,
    track: Track?,
    isPlaying: Boolean,
    cornerRadiusDp: Float,
    swipeEnabled: Boolean,
    onSwipeDownDrag: (Float) -> Unit,
    onSwipeDownEnd: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenLrcEditor: () -> Unit,
    onImportLrc: () -> Unit,
    onOpenDSP: () -> Unit,
    onNextTrack: () -> Unit,
    onPreviousTrack: () -> Unit,
    onDismissPlayer: () -> Unit,
    onOpenAlbum: ((String) -> Unit)? = null,
    onOpenArtist: ((String) -> Unit)? = null
) {
    val s = LocalStrings.current
    var moreMenuExpanded by remember { mutableStateOf(false) }
    var showSleepTimerDialog by remember { mutableStateOf(false) }
    var showAddToPlaylistDialog by remember { mutableStateOf(false) }
    var customSleepText by remember { mutableStateOf("20") }
    val playlists by library.playlistManager.playlists.collectAsStateWithLifecycle()
    val sleepEndMs by playback.sleepTimerEndEpochMs.collectAsStateWithLifecycle()
    val sleepEndOfTrack by playback.sleepTimerEndOfTrack.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(swipeEnabled) {
                if (!swipeEnabled) return@pointerInput
                detectVerticalDragGestures(
                    onVerticalDrag = { _, dragAmount -> onSwipeDownDrag(dragAmount) },
                    onDragEnd = onSwipeDownEnd,
                    onDragCancel = onSwipeDownEnd
                )
            }
            .padding(horizontal = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            val artSize = minOf(maxWidth, maxHeight, 630.dp)
            SwipeableArtworkCarousel(
                library = library,
                playback = playback,
                track = track,
                isPlaying = isPlaying,
                artSize = artSize,
                cornerRadiusDp = cornerRadiusDp,
                swipeEnabled = swipeEnabled,
                onNextTrack = onNextTrack,
                onPreviousTrack = onPreviousTrack,
                onSwipeDownDrag = onSwipeDownDrag,
                onSwipeDownEnd = onSwipeDownEnd
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp)
                .heightIn(min = 86.dp),
            contentAlignment = Alignment.BottomStart
        ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.Start
            ) {
                val albumsVersion by library.albumsVersion.collectAsStateWithLifecycle()
                val validAlbumKey = remember(track?.album, albumsVersion) {
                    track?.album
                        ?.let { LibraryManager.normalizedAlbumKey(it) }
                        ?.takeIf { library.albumGroup(it) != null }
                }
                val validArtistName = remember(track?.artist) {
                    track?.artist?.let { LibraryManager.validArtistName(it) }
                }
                val titleInteraction = remember { MutableInteractionSource() }
                val artistInteraction = remember { MutableInteractionSource() }

                Text(
                    text = track?.title ?: s.noTrack,
                    style = PulseTheme.PlayerTitleStyle,
                    textAlign = TextAlign.Start,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .offset(x = (-1).dp)
                        .then(
                            if (validAlbumKey != null && onOpenAlbum != null) {
                                Modifier.clickable(
                                    interactionSource = titleInteraction,
                                    indication = null
                                ) { onOpenAlbum(validAlbumKey) }
                            } else {
                                Modifier
                            }
                        )
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = track?.artist ?: "",
                    style = PulseTheme.PlayerSubtitleStyle,
                    textAlign = TextAlign.Start,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (validArtistName != null && onOpenArtist != null) {
                                Modifier.clickable(
                                    interactionSource = artistInteraction,
                                    indication = null
                                ) { onOpenArtist(validArtistName) }
                            } else {
                                Modifier
                            }
                        )
                )
            }

            if (track != null) {
                Spacer(modifier = Modifier.width(12.dp))

                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable(onClick = onToggleFavorite),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (track.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = s.favorites,
                        tint = if (track.isFavorite) FavoriteCrimson else Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Box {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable { moreMenuExpanded = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreHoriz,
                            contentDescription = s.more,
                            tint = Color.White,
                            modifier = Modifier.size(21.dp)
                        )
                    }

                    DropdownMenu(
                        expanded = moreMenuExpanded,
                        onDismissRequest = { moreMenuExpanded = false },
                        containerColor = PulseTheme.ElevatedSurface
                    ) {
                        DropdownMenuItem(
                            text = { Text(s.lrcEditor, color = Color.White) },
                            leadingIcon = { Icon(Icons.Rounded.FormatQuote, null, tint = Color.White) },
                            onClick = {
                                moreMenuExpanded = false
                                onOpenLrcEditor()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(s.importLrc, color = Color.White) },
                            leadingIcon = { Icon(Icons.Rounded.UploadFile, null, tint = Color.White) },
                            onClick = {
                                moreMenuExpanded = false
                                onImportLrc()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(s.dspAndEffects, color = Color.White) },
                            leadingIcon = { Icon(Icons.Rounded.Tune, null, tint = Color.White) },
                            onClick = {
                                moreMenuExpanded = false
                                onOpenDSP()
                            }
                        )
                        val sleepLabel = remember(sleepEndMs, sleepEndOfTrack, s.isEnglish) {
                            val base = if (s.isEnglish) "Sleep Timer" else "Таймер сна"
                            when {
                                sleepEndOfTrack -> "$base (${if (s.isEnglish) "End" else "Конец"})"
                                sleepEndMs != null -> {
                                    val remSec = playback.sleepTimerRemainingSeconds()
                                    val m = maxOf(1, (remSec + 59) / 60)
                                    "$base ($m ${if (s.isEnglish) "m" else "м"})"
                                }
                                else -> base
                            }
                        }
                        DropdownMenuItem(
                            text = { Text(sleepLabel, color = Color.White) },
                            leadingIcon = { Icon(Icons.Rounded.Bedtime, null, tint = Color.White) },
                            onClick = {
                                moreMenuExpanded = false
                                showSleepTimerDialog = true
                            }
                        )
                        if (playlists.isNotEmpty()) {
                            DropdownMenuItem(
                                text = { Text(if (s.isEnglish) "Add to Playlist" else "Добавить в плейлист", color = Color.White) },
                                leadingIcon = { Icon(Icons.Rounded.Add, null, tint = Color.White) },
                                onClick = {
                                    moreMenuExpanded = false
                                    showAddToPlaylistDialog = true
                                }
                            )
                        }
                    }
                }
            }
        }
        }
    }

    if (showAddToPlaylistDialog && track != null) {
        Dialog(onDismissRequest = { showAddToPlaylistDialog = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(PulseTheme.ElevatedSurface)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (s.isEnglish) "Add to Playlist" else "Добавить в плейлист",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                playlists.forEach { pl ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .clickable {
                                library.playlistManager.addTrack(pl.id, track)
                                showAddToPlaylistDialog = false
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = pl.name,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }

    if (showSleepTimerDialog) {
        val isActive = sleepEndOfTrack || sleepEndMs != null
        Dialog(onDismissRequest = { showSleepTimerDialog = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(PulseTheme.ElevatedSurface)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (s.isEnglish) "Sleep Timer" else "Таймер сна",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                val presets = listOf(5, 10, 15, 30, 45, 60)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presets.take(3).forEach { mins ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.1f))
                                .clickable {
                                    playback.startSleepTimer(mins)
                                    showSleepTimerDialog = false
                                }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("$mins ${if (s.isEnglish) "m" else "м"}", color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presets.drop(3).forEach { mins ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.1f))
                                .clickable {
                                    playback.startSleepTimer(mins)
                                    showSleepTimerDialog = false
                                }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("$mins ${if (s.isEnglish) "m" else "м"}", color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.1f))
                        .clickable {
                            playback.setSleepTimerEndOfTrack()
                            showSleepTimerDialog = false
                        }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (s.isEnglish) "End of track" else "До конца трека",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    androidx.compose.foundation.text.BasicTextField(
                        value = customSleepText,
                        onValueChange = { txt -> customSleepText = txt.filter { it.isDigit() }.take(3) },
                        singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 15.sp),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(PulseTheme.Accent)
                            .clickable {
                                customSleepText.toIntOrNull()?.takeIf { it > 0 }?.let { mins ->
                                    playback.startSleepTimer(mins)
                                    showSleepTimerDialog = false
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Text(if (s.isEnglish) "Set" else "Задать", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
                if (isActive) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFFFF2D55).copy(alpha = 0.22f))
                            .clickable {
                                playback.cancelSleepTimer()
                                showSleepTimerDialog = false
                            }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (s.isEnglish) "Turn off" else "Выключить",
                            color = Color(0xFFFF2D55),
                            fontWeight = FontWeight.Bold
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
    onlineLyricsEnabled: Boolean,
    lyricsFontOption: LyricsFontOption,
    lyricsFontSizeSp: Float,
    lyricsAlignment: LyricsAlignmentOption,
    lyricsDragOffsetY: Animatable<Float, *>,
    lyricsDismissThresholdPx: Float,
    onCloseLyrics: () -> Unit,
    onOpenEditor: () -> Unit,
    onRetrySearch: () -> Unit
) {
    val s = LocalStrings.current
    val state by lyricsManager.state.collectAsState()
    val currentTrack by playback.currentTrack.collectAsState()
    val scope = rememberCoroutineScope()

    val dragAlpha = (1f - (lyricsDragOffsetY.value / (lyricsDismissThresholdPx * 2.5f))).coerceIn(0.25f, 1f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .offset { IntOffset(0, lyricsDragOffsetY.value.roundToInt()) }
            .graphicsLayer { alpha = dragAlpha }
    ) {
        when (val s = state) {
            is LyricsState.Idle -> EmptyLyricsView(
                message = LocalStrings.current.noActiveTrack,
                onRetrySearch = onRetrySearch,
                onOpenEditor = onOpenEditor
            )
            is LyricsState.Loading -> {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(LocalStrings.current.searchingLyrics, fontSize = 15.sp, color = Color.White.copy(alpha = 0.7f))
                }
            }
            is LyricsState.Synced -> SyncedLyricsList(
                trackId = currentTrack?.id ?: "",
                lines = s.lines,
                playback = playback,
                lyricsManager = lyricsManager,
                lyricsFontOption = lyricsFontOption,
                lyricsFontSizeSp = lyricsFontSizeSp,
                lyricsAlignment = lyricsAlignment,
                lyricsDragOffsetY = lyricsDragOffsetY,
                lyricsDismissThresholdPx = lyricsDismissThresholdPx,
                onCloseLyrics = onCloseLyrics
            )
            is LyricsState.Plain -> {
                val plainScroll = rememberScrollState()
                LaunchedEffect(currentTrack?.id) {
                    plainScroll.scrollTo(0)
                }
                val nestedConn = remember(plainScroll, lyricsDismissThresholdPx) {
                    createLyricsNestedScrollConnection(
                        isAtTop = { plainScroll.value == 0 },
                        dragOffsetY = lyricsDragOffsetY,
                        dismissThresholdPx = lyricsDismissThresholdPx,
                        scope = scope,
                        onDismissLyrics = onCloseLyrics
                    )
                }
                val isCentered = lyricsAlignment == LyricsAlignmentOption.CENTER
                val plainFontSizeSp = maxOf(14f, kotlin.math.round(lyricsFontSizeSp * 0.85f))
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(nestedConn)
                        .verticalScroll(plainScroll)
                        .padding(horizontal = 24.dp, vertical = 28.dp),
                    horizontalAlignment = if (isCentered) Alignment.CenterHorizontally else Alignment.Start
                ) {
                    Text(
                        text = s.text,
                        fontFamily = lyricsFontOption.toFontFamily(),
                        fontSize = plainFontSizeSp.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White.copy(alpha = 0.9f),
                        textAlign = if (isCentered) TextAlign.Center else TextAlign.Start,
                        lineHeight = (plainFontSizeSp * 1.35f).sp
                    )
                }
            }
            is LyricsState.NotFound -> EmptyLyricsView(
                message = LocalStrings.current.lyricsNotFound,
                hint = if (!onlineLyricsEnabled) LocalStrings.current.onlineLyricsDisabledHint else null,
                onRetrySearch = onRetrySearch,
                onOpenEditor = onOpenEditor
            )
        }
    }
}

private fun createLyricsNestedScrollConnection(
    isAtTop: () -> Boolean,
    dragOffsetY: Animatable<Float, *>,
    dismissThresholdPx: Float,
    scope: kotlinx.coroutines.CoroutineScope,
    onDismissLyrics: () -> Unit
): NestedScrollConnection = object : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && dragOffsetY.value > 0f && available.y < 0f) {
            val consumedY = available.y.coerceAtLeast(-dragOffsetY.value)
            scope.launch { dragOffsetY.snapTo((dragOffsetY.value + consumedY).coerceAtLeast(0f)) }
            return Offset(0f, consumedY)
        }
        return Offset.Zero
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && available.y > 0f && isAtTop()) {
            val next = (dragOffsetY.value + available.y).coerceAtLeast(0f)
            scope.launch { dragOffsetY.snapTo(next) }
            return Offset(0f, available.y)
        }
        return Offset.Zero
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (dragOffsetY.value > 0f) {
            if (dragOffsetY.value > dismissThresholdPx) {
                onDismissLyrics()
            } else {
                dragOffsetY.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
            }
            return available
        }
        return Velocity.Zero
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        if (dragOffsetY.value > 0f) {
            if (dragOffsetY.value > dismissThresholdPx) {
                onDismissLyrics()
            } else {
                dragOffsetY.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
            }
        }
        return Velocity.Zero
    }
}

/**
 * 120 FPS Apple Music-style centered synced lyrics view:
 * - Zero JNI polling per frame: tracks position via `withFrameNanos` from `PlaybackAnchor`
 * - Strictly centered (`TextAlign.Center`, `Alignment.CenterHorizontally`, `TransformOrigin(0.5f, 0.5f)`)
 * - Scale & alpha animated inside `graphicsLayer` without triggering text relayout/recomposition
 * - Auto-centers active line via `animateScrollToItem` using half-viewport offset
 */
@Composable
private fun SyncedLyricsList(
    trackId: String,
    lines: List<LyricLine>,
    playback: PlaybackController,
    lyricsManager: LyricsManager,
    lyricsFontOption: LyricsFontOption,
    lyricsFontSizeSp: Float,
    lyricsAlignment: LyricsAlignmentOption,
    lyricsDragOffsetY: Animatable<Float, *>,
    lyricsDismissThresholdPx: Float,
    onCloseLyrics: () -> Unit
) {
    val listState = rememberLazyListState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val anchor by playback.playbackAnchor.collectAsState()
    val offsetsMap by lyricsManager.lyricsOffsets.collectAsState()
    val offsetMs = if (trackId.isEmpty()) 0 else (offsetsMap[trackId] ?: 0)

    val nestedConn = remember(listState, lyricsDismissThresholdPx) {
        createLyricsNestedScrollConnection(
            isAtTop = { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 },
            dragOffsetY = lyricsDragOffsetY,
            dismissThresholdPx = lyricsDismissThresholdPx,
            scope = scope,
            onDismissLyrics = onCloseLyrics
        )
    }

    var activeLineIndex by remember(trackId, lines) { mutableIntStateOf(-1) }
    var userScrollPauseUntilMs by remember { mutableLongStateOf(0L) }
    var showJumpToCurrent by remember(trackId, lines) { mutableStateOf(false) }

    // Pause auto-scroll for 2.5s whenever user manually drags the lyrics list
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) {
                userScrollPauseUntilMs = System.currentTimeMillis() + 2500L
                if (activeLineIndex >= 0) {
                    showJumpToCurrent = true
                }
            } else if (interaction is DragInteraction.Stop || interaction is DragInteraction.Cancel) {
                userScrollPauseUntilMs = System.currentTimeMillis() + 2500L
            }
        }
    }

    // Event-driven one-shot lyric scheduler (completely stops when paused or on Lifecycle.Event.ON_STOP)
    var isLifecycleActive by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START,
                Lifecycle.Event.ON_RESUME -> isLifecycleActive = true
                Lifecycle.Event.ON_STOP -> isLifecycleActive = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(isLifecycleActive, anchor, lines, offsetMs) {
        if (!isLifecycleActive) return@LaunchedEffect

        while (isActive) {
            val varispeedRate = anchor.playbackRate.coerceIn(0.50f, 2.00f)
            val elapsedSourceMs = if (anchor.isPlaying) {
                (((System.nanoTime() - anchor.anchorNanos).coerceAtLeast(0L) / 1_000_000.0) * varispeedRate).toLong()
            } else {
                0L
            }
            val decoderPositionMs = anchor.positionMs + elapsedSourceMs
            val latencySourceMs = if (anchor.isPlaying) {
                (anchor.outputLatencyMs.coerceIn(0.0, 1500.0) * varispeedRate).toLong()
            } else {
                0L
            }
            val audibleMs = (decoderPositionMs - latencySourceMs + offsetMs).coerceAtLeast(0L)

            val nextIndex = findActiveLyricIndexBinary(lines, audibleMs)
            if (nextIndex != activeLineIndex) {
                activeLineIndex = nextIndex
            }

            if (!anchor.isPlaying) break

            var nextLineTimeMs: Long? = null
            val searchStart = (nextIndex + 1).coerceAtLeast(0)
            for (i in searchStart until lines.size) {
                val candidateMs = lines[i].timeMs
                if (candidateMs != null && candidateMs > audibleMs) {
                    nextLineTimeMs = candidateMs
                    break
                }
            }

            val nextTimeMs = nextLineTimeMs ?: break
            val delayWallClockMs = (((nextTimeMs - audibleMs).coerceAtLeast(16L)) / varispeedRate).toLong()
            delay(delayWallClockMs)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val topPad = (maxHeight * 0.34f).coerceAtLeast(100.dp)
        val bottomPad = (maxHeight * 0.58f).coerceAtLeast(160.dp)

        // Smooth auto-scroll placing active line comfortably around 38% from the top
        LaunchedEffect(activeLineIndex) {
            if (activeLineIndex < 0 || activeLineIndex >= lines.size) return@LaunchedEffect
            val now = System.currentTimeMillis()
            if (now < userScrollPauseUntilMs) return@LaunchedEffect

            var itemInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == activeLineIndex }
            if (itemInfo == null) {
                listState.scrollToItem(activeLineIndex)
                withFrameNanos { }
                itemInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == activeLineIndex }
            }
            if (itemInfo != null) {
                val layoutInfo = listState.layoutInfo
                val vpStart = layoutInfo.viewportStartOffset
                val vpHeight = (layoutInfo.viewportEndOffset - vpStart).coerceAtLeast(1)
                val targetCenter = vpStart + vpHeight * 0.38f
                val itemCenter = itemInfo.offset + itemInfo.size * 0.5f
                val delta = itemCenter - targetCenter
                if (abs(delta) > 2f) {
                    listState.animateScrollBy(
                        value = delta,
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 260f)
                    )
                }
            }
        }

        val isCentered = lyricsAlignment == LyricsAlignmentOption.CENTER
        LazyColumn(
            state = listState,
            horizontalAlignment = if (isCentered) Alignment.CenterHorizontally else Alignment.Start,
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(nestedConn),
            contentPadding = PaddingValues(top = topPad, bottom = bottomPad, start = 24.dp, end = 24.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            itemsIndexed(
                items = lines,
                key = { index, line -> "${index}_${line.timeMs ?: -1L}" },
                contentType = { _, _ -> "lyric_line" }
            ) { index, line ->
                val isActive = index == activeLineIndex
                val distance = if (activeLineIndex >= 0) abs(index - activeLineIndex) else 2
                val edgeAlphaProvider: () -> Float = remember(listState, index) {
                    {
                        val info = listState.layoutInfo
                        val item = info.visibleItemsInfo.firstOrNull { it.index == index }
                        if (item == null) {
                            1f
                        } else {
                            val vpStart = info.viewportStartOffset
                            val vpHeight = (info.viewportEndOffset - vpStart).coerceAtLeast(1).toFloat()
                            val centerNorm = ((item.offset + item.size * 0.5f) - vpStart) / vpHeight
                            val topFade = (centerNorm / 0.12f).coerceIn(0f, 1f)
                            val bottomFade = ((1f - centerNorm) / 0.14f).coerceIn(0f, 1f)
                            minOf(topFade, bottomFade)
                        }
                    }
                }
                CenteredLyricLine(
                    line = line,
                    isActive = isActive,
                    distance = distance,
                    playback = playback,
                    offsetMs = offsetMs,
                    lyricsFontOption = lyricsFontOption,
                    lyricsFontSizeSp = lyricsFontSizeSp,
                    lyricsAlignment = lyricsAlignment,
                    edgeAlpha = edgeAlphaProvider,
                    onClick = {
                        line.timeMs?.let { tappedMs ->
                            userScrollPauseUntilMs = 0L
                            showJumpToCurrent = false
                            val seekMs = (tappedMs - offsetMs).coerceAtLeast(0L)
                            playback.seekToSeconds(seekMs / 1000.0)
                        }
                    }
                )
            }
        }

        val isActiveLineBelow by remember(listState, lines) {
            derivedStateOf {
                if (!showJumpToCurrent || activeLineIndex !in lines.indices) return@derivedStateOf false
                val layoutInfo = listState.layoutInfo
                val visibleItems = layoutInfo.visibleItemsInfo
                if (visibleItems.isEmpty()) return@derivedStateOf false
                val activeItem = visibleItems.firstOrNull { it.index == activeLineIndex }
                if (activeItem != null) {
                    val vpStart = layoutInfo.viewportStartOffset
                    val vpHeight = (layoutInfo.viewportEndOffset - vpStart).coerceAtLeast(1)
                    val targetCenter = vpStart + vpHeight * 0.38f
                    val itemCenter = activeItem.offset + activeItem.size * 0.5f
                    itemCenter > targetCenter
                } else {
                    activeLineIndex > visibleItems.last().index
                }
            }
        }

        val s = LocalStrings.current
        AnimatedVisibility(
            visible = showJumpToCurrent && activeLineIndex in lines.indices,
            enter = fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.92f),
            exit = fadeOut(tween(150)) + scaleOut(tween(150), targetScale = 0.92f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 16.dp)
                .pointerInput(Unit) {
                    detectTapGestures { }
                }
        ) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.78f))
                    .clickable {
                        userScrollPauseUntilMs = 0L
                        showJumpToCurrent = false
                        val target = activeLineIndex
                        if (target in lines.indices) {
                            scope.launch {
                                listState.animateScrollToItem(target)
                            }
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = if (isActiveLineBelow) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = if (s.isEnglish) "Current line" else "К текущей строке",
                    color = Color.White,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun WordSyncedLyricLine(
    words: List<dev.shelt33r.pulsedsp.lyrics.LyricWord>,
    plainText: String,
    isActive: Boolean,
    distance: Int,
    playback: PlaybackController,
    offsetMs: Int,
    lyricsFontOption: LyricsFontOption,
    lyricsFontSizeSp: Float,
    lyricsAlignment: LyricsAlignmentOption,
    edgeAlpha: () -> Float = { 1f },
    onClick: () -> Unit
) {
    val anchor by playback.playbackAnchor.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    var activeWordIndex by remember(words) { mutableIntStateOf(-1) }
    var isLifecycleActive by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START,
                Lifecycle.Event.ON_RESUME -> isLifecycleActive = true
                Lifecycle.Event.ON_STOP -> isLifecycleActive = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(isActive, isLifecycleActive, anchor, words, offsetMs) {
        if (!isActive || !isLifecycleActive) return@LaunchedEffect
        while (isActive) {
            val rate = anchor.playbackRate.coerceIn(0.50f, 2.00f)
            val elapsedMs = if (anchor.isPlaying) {
                (((System.nanoTime() - anchor.anchorNanos).coerceAtLeast(0L) / 1_000_000.0) * rate).toLong()
            } else {
                0L
            }
            val latencySourceMs = if (anchor.isPlaying) {
                (anchor.outputLatencyMs.coerceIn(0.0, 1500.0) * rate).toLong()
            } else {
                0L
            }
            val effectiveMs = (anchor.positionMs + elapsedMs - latencySourceMs + offsetMs).coerceAtLeast(0L)
            var best = -1
            for (i in words.indices) {
                if (words[i].timeMs <= effectiveMs) best = i else break
            }
            if (best != activeWordIndex) activeWordIndex = best
            if (!anchor.isPlaying) break
            val nextIdx = best + 1
            if (nextIdx >= words.size) break
            val waitWallMs = (((words[nextIdx].timeMs - effectiveMs).coerceAtLeast(16L)) / rate).toLong()
            delay(waitWallMs)
        }
    }

    val targetScale = if (isActive) 1.0f else 0.90f
    val targetAlpha = when {
        isActive -> 1.0f
        distance == 1 -> 0.45f
        else -> 0.24f
    }
    val animScaleState = animateFloatAsState(
        targetValue = targetScale,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 320f),
        label = "wordLyricScale"
    )
    val animAlphaState = animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 320f),
        label = "wordLyricAlpha"
    )

    val annotated = remember(words, activeWordIndex, isActive, plainText) {
        if (!isActive) {
            null
        } else {
            buildAnnotatedString {
                words.forEachIndexed { idx, w ->
                    val alpha = if (idx <= activeWordIndex) 1.0f else 0.36f
                    pushStyle(SpanStyle(color = Color.White.copy(alpha = alpha)))
                    append(w.text)
                    pop()
                }
            }
        }
    }

    val isCentered = lyricsAlignment == LyricsAlignmentOption.CENTER
    Text(
        text = annotated ?: androidx.compose.ui.text.AnnotatedString(plainText),
        fontFamily = lyricsFontOption.toFontFamily(),
        fontSize = lyricsFontSizeSp.sp,
        lineHeight = (lyricsFontSizeSp * 1.24f).sp,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        textAlign = if (isCentered) TextAlign.Center else TextAlign.Start,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.ModulateAlpha
                val s = animScaleState.value
                scaleX = s
                scaleY = s
                alpha = animAlphaState.value * edgeAlpha()
                transformOrigin = TransformOrigin(if (isCentered) 0.5f else 0.0f, 0.5f)
            }
            .clickable(onClick = onClick)
    )
}

@Composable
private fun CenteredLyricLine(
    line: LyricLine,
    isActive: Boolean,
    distance: Int,
    playback: PlaybackController,
    offsetMs: Int,
    lyricsFontOption: LyricsFontOption,
    lyricsFontSizeSp: Float,
    lyricsAlignment: LyricsAlignmentOption,
    edgeAlpha: () -> Float = { 1f },
    onClick: () -> Unit
) {
    val words = line.words
    if (!words.isNullOrEmpty()) {
        WordSyncedLyricLine(
            words = words,
            plainText = line.text.ifBlank { "•••" },
            isActive = isActive,
            distance = distance,
            playback = playback,
            offsetMs = offsetMs,
            lyricsFontOption = lyricsFontOption,
            lyricsFontSizeSp = lyricsFontSizeSp,
            lyricsAlignment = lyricsAlignment,
            edgeAlpha = edgeAlpha,
            onClick = onClick
        )
        return
    }
    val targetScale = if (isActive) 1.0f else 0.90f
    val targetAlpha = when {
        isActive -> 1.0f
        distance == 1 -> 0.45f
        else -> 0.24f
    }

    val animScaleState = animateFloatAsState(
        targetValue = targetScale,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 320f),
        label = "lyricScale"
    )
    val animAlphaState = animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 320f),
        label = "lyricAlpha"
    )
    val isCentered = lyricsAlignment == LyricsAlignmentOption.CENTER

    Text(
        text = line.text.ifBlank { "•••" },
        fontFamily = lyricsFontOption.toFontFamily(),
        fontSize = lyricsFontSizeSp.sp,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        textAlign = if (isCentered) TextAlign.Center else TextAlign.Start,
        lineHeight = (lyricsFontSizeSp * 1.24f).sp,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.ModulateAlpha
                val s = animScaleState.value
                scaleX = s
                scaleY = s
                alpha = animAlphaState.value * edgeAlpha()
                transformOrigin = TransformOrigin(if (isCentered) 0.5f else 0.0f, 0.5f)
            }
            .clickable(onClick = onClick)
    )
}

private fun findActiveLyricIndexBinary(lines: List<LyricLine>, currentMs: Long): Int {
    if (lines.isEmpty()) return -1
    var low = 0
    var high = lines.lastIndex
    var best = -1
    while (low <= high) {
        val mid = (low + high) ushr 1
        val t = lines[mid].timeMs
        if (t == null) {
            low = mid + 1
            continue
        }
        if (t <= currentMs) {
            best = mid
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return best
}

@Composable
private fun EmptyLyricsView(
    message: String,
    hint: String? = null,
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
        Text(message, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.85f))
        if (!hint.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = hint,
                fontSize = 13.sp,
                color = Color.White.copy(alpha = 0.55f),
                textAlign = TextAlign.Center
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = onRetrySearch,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.16f))
            ) {
                Text(LocalStrings.current.retryLyricsSearch, color = Color.White, fontWeight = FontWeight.Bold)
            }
            Button(
                onClick = onOpenEditor,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = PulseTheme.Accent)
            ) {
                Text(LocalStrings.current.lrcEditor, color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun QueueModeContent(
    library: LibraryManager,
    playback: PlaybackController
) {
    val queue by playback.queue.collectAsStateWithLifecycle()
    val currentIndex by playback.currentIndex.collectAsStateWithLifecycle()
    val initialIndex = remember {
        currentIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
    }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = initialIndex
    )
    var lastScrolledIndex by remember { mutableIntStateOf(initialIndex) }

    LaunchedEffect(currentIndex) {
        if (currentIndex != lastScrolledIndex && currentIndex in queue.indices) {
            lastScrolledIndex = currentIndex
            listState.animateScrollToItem(currentIndex)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        itemsIndexed(
            items = queue,
            key = { idx, t -> "${idx}_${t.id}" },
            contentType = { _, _ -> "queue_track" }
        ) { index, item ->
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
                            fontWeight = FontWeight.Bold,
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
                            contentDescription = LocalStrings.current.moveItem,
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
                                text = { Text(LocalStrings.current.moveUp, color = Color.White) },
                                leadingIcon = { Icon(Icons.Rounded.ArrowUpward, null, tint = Color.White) },
                                onClick = {
                                    reorderMenu = false
                                    playback.moveQueueItem(index, index - 1)
                                }
                            )
                        }
                        if (index + 1 < queue.size) {
                            DropdownMenuItem(
                                text = { Text(LocalStrings.current.moveDown, color = Color.White) },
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
private fun PlayerProgressSection(
    playback: PlaybackController,
    accentColor: Color,
    totalDuration: Double,
    techLabel: String,
    modifier: Modifier = Modifier
) {
    // Held as State (not delegated) so PlayerProgressSection itself does not recompose
    // on every 250 ms position tick; only the draw-phase bar and 1-Hz time row read it.
    val currentTimeState = playback.currentTimeSec.collectAsStateWithLifecycle()
    val isDraggingState = remember { mutableStateOf(false) }
    val dragSecondsState = remember { mutableDoubleStateOf(0.0) }

    val safeDuration = totalDuration.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
    val shownTimeProvider = remember(currentTimeState, isDraggingState, dragSecondsState) {
        { if (isDraggingState.value) dragSecondsState.doubleValue else currentTimeState.value }
    }
    val progressProvider = remember(shownTimeProvider, safeDuration) {
        {
            val pct = (shownTimeProvider() / safeDuration).toFloat()
            if (pct.isFinite()) pct.coerceIn(0f, 1f) else 0f
        }
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
                .pointerInput(safeDuration) {
                    detectTapGestures { offset ->
                        val ratio = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        playback.seekToSeconds(ratio * safeDuration)
                    }
                }
                .pointerInput(safeDuration) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            isDraggingState.value = true
                            val ratio = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                            dragSecondsState.doubleValue = ratio * safeDuration
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val ratio = (change.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                            dragSecondsState.doubleValue = ratio * safeDuration
                        },
                        onDragEnd = {
                            playback.seekToSeconds(dragSecondsState.doubleValue)
                            isDraggingState.value = false
                        },
                        onDragCancel = { isDraggingState.value = false }
                    )
                },
            contentAlignment = Alignment.CenterStart
        ) {
            PlayerProgressBar(
                progress = progressProvider,
                isDragging = isDraggingState.value,
                accentColor = accentColor
            )
        }

        PlayerTimeRow(
            currentTimeProvider = shownTimeProvider,
            totalDuration = totalDuration,
            techLabel = techLabel
        )
    }
}

@Composable
private fun PlayerProgressBar(
    progress: () -> Float,
    isDragging: Boolean,
    accentColor: Color
) {
    val trackColor = remember { Color.White.copy(alpha = 0.22f) }
    val activeColor = remember(accentColor) { accentColor.copy(alpha = 0.95f) }
    val targetBarHeightDp = if (isDragging) 7.dp else 4.5.dp
    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                val barHeightPx = targetBarHeightDp.toPx()
                val top = (size.height - barHeightPx) * 0.5f
                val corner = androidx.compose.ui.geometry.CornerRadius(barHeightPx * 0.5f, barHeightPx * 0.5f)
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(0f, top),
                    size = androidx.compose.ui.geometry.Size(size.width, barHeightPx),
                    cornerRadius = corner
                )
                val fillWidth = (size.width * progress().coerceIn(0f, 1f))
                if (fillWidth > 0f) {
                    drawRoundRect(
                        color = activeColor,
                        topLeft = Offset(0f, top),
                        size = androidx.compose.ui.geometry.Size(fillWidth, barHeightPx),
                        cornerRadius = corner
                    )
                }
            }
    )
}

@Composable
private fun PlayerTimeRow(
    currentTimeProvider: () -> Double,
    totalDuration: Double,
    techLabel: String
) {
    val displayedSec by remember(currentTimeProvider) {
        derivedStateOf { currentTimeProvider().coerceAtLeast(0.0).toInt() }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = Track.formatDuration(displayedSec.toDouble()),
            style = PulseTheme.TechMonoStyle.copy(fontWeight = FontWeight.Bold),
            color = Color.White.copy(alpha = 0.75f)
        )
        Text(
            text = techLabel,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp),
            style = PulseTheme.TechMonoStyle.copy(fontWeight = FontWeight.Bold),
            color = Color.White.copy(alpha = 0.65f),
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = Track.formatRemaining(totalDuration - displayedSec.toDouble()),
            style = PulseTheme.TechMonoStyle.copy(fontWeight = FontWeight.Bold),
            color = Color.White.copy(alpha = 0.75f)
        )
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
    onToggleQueue: () -> Unit,
    onOpenSleepTimer: (() -> Unit)? = null,
    sleepTimerActive: Boolean = false,
    compactVertical: Boolean = false
) {
    val currentTrack by playback.currentTrack.collectAsStateWithLifecycle()
    val duration by playback.durationSec.collectAsStateWithLifecycle()
    val isPlaying by playback.isPlaying.collectAsStateWithLifecycle()
    val isShuffle by playback.isShuffleEnabled.collectAsStateWithLifecycle()
    val repeatMode by playback.repeatMode.collectAsStateWithLifecycle()

    val totalDuration = maxOf(0.1, if (duration > 0.0) duration else (currentTrack?.durationSec ?: 0.1))
    val techLabel = currentTrack?.technicalSummary ?: "PCM"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = 22.dp,
                end = 22.dp,
                top = if (compactVertical) 2.dp else 8.dp,
                bottom = if (compactVertical) 4.dp else 16.dp
            ),
        verticalArrangement = Arrangement.spacedBy(if (compactVertical) 4.dp else 12.dp)
    ) {
        PlayerProgressSection(
            playback = playback,
            accentColor = accentColor,
            totalDuration = totalDuration,
            techLabel = techLabel,
            modifier = if (compactVertical) Modifier.padding(bottom = 6.dp) else Modifier
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val sideBtnSize = if (compactVertical) 42.dp else 48.dp
            val sideIconSize = if (compactVertical) 24.dp else 26.dp
            val skipBtnSize = if (compactVertical) 50.dp else 62.dp
            val skipIconSize = if (compactVertical) 38.dp else 44.dp
            val playBtnSize = if (compactVertical) 60.dp else 76.dp
            val playIconSize = if (compactVertical) 48.dp else 58.dp

            IconButton(onClick = { playback.toggleShuffle() }, modifier = Modifier.size(sideBtnSize)) {
                Icon(
                    imageVector = Icons.Rounded.Shuffle,
                    contentDescription = LocalStrings.current.shuffle,
                    tint = if (isShuffle) PulseTheme.Accent else Color.White.copy(alpha = 0.75f),
                    modifier = Modifier.size(sideIconSize)
                )
            }

            IconButton(onClick = { playback.previousTrack() }, modifier = Modifier.size(skipBtnSize)) {
                Icon(
                    imageVector = Icons.Rounded.FastRewind,
                    contentDescription = LocalStrings.current.previous,
                    tint = Color.White,
                    modifier = Modifier.size(skipIconSize)
                )
            }

            IconButton(onClick = { playback.togglePlayPause() }, modifier = Modifier.size(playBtnSize)) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) LocalStrings.current.pause else LocalStrings.current.play,
                    tint = Color.White,
                    modifier = Modifier.size(playIconSize)
                )
            }

            IconButton(onClick = { playback.nextTrack() }, modifier = Modifier.size(skipBtnSize)) {
                Icon(
                    imageVector = Icons.Rounded.FastForward,
                    contentDescription = LocalStrings.current.next,
                    tint = Color.White,
                    modifier = Modifier.size(skipIconSize)
                )
            }

            IconButton(onClick = { playback.cycleRepeatMode() }, modifier = Modifier.size(sideBtnSize)) {
                Icon(
                    imageVector = if (repeatMode == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    contentDescription = LocalStrings.current.repeat,
                    tint = if (repeatMode != RepeatMode.OFF) PulseTheme.Accent else Color.White.copy(alpha = 0.75f),
                    modifier = Modifier.size(sideIconSize)
                )
            }
        }

        PlayerSecondaryActionsRow(
            displayMode = displayMode,
            onToggleLyrics = onToggleLyrics,
            onOpenOutputPicker = onOpenOutputPicker,
            onOpenDSP = onOpenDSP,
            onOpenSleepTimer = onOpenSleepTimer,
            sleepTimerActive = sleepTimerActive,
            onToggleQueue = onToggleQueue,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
        )
    }
}

@Composable
private fun PlayerSecondaryActionsRow(
    displayMode: PlayerDisplayMode,
    onToggleLyrics: () -> Unit,
    onOpenOutputPicker: () -> Unit,
    onOpenDSP: () -> Unit,
    onToggleQueue: () -> Unit,
    onOpenSleepTimer: (() -> Unit)? = null,
    sleepTimerActive: Boolean = false,
    modifier: Modifier = Modifier
) {
    val s = LocalStrings.current
    Row(
        modifier = modifier,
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
                contentDescription = s.lyricsLabel,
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
                contentDescription = s.audioOutput,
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

        if (onOpenSleepTimer != null) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (sleepTimerActive) PulseTheme.Accent.copy(alpha = 0.25f) else Color.Transparent)
                    .clickable(onClick = onOpenSleepTimer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Bedtime,
                    contentDescription = if (s.isEnglish) "Sleep Timer" else "Таймер сна",
                    tint = if (sleepTimerActive) PulseTheme.Accent else Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(21.dp)
                )
            }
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
                contentDescription = s.queueLabel,
                tint = if (queueActive) Color.Black else Color.White.copy(alpha = 0.85f),
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun SleepTimerDialog(
    playback: PlaybackController,
    isActive: Boolean,
    onDismiss: () -> Unit
) {
    val s = LocalStrings.current
    var customSleepText by remember { mutableStateOf("20") }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(PulseTheme.ElevatedSurface)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = if (s.isEnglish) "Sleep Timer" else "Таймер сна",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            val presets = listOf(5, 10, 15, 30, 45, 60)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                presets.take(3).forEach { mins ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.1f))
                            .clickable {
                                playback.startSleepTimer(mins)
                                onDismiss()
                            }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("$mins ${if (s.isEnglish) "m" else "м"}", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                presets.drop(3).forEach { mins ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.1f))
                            .clickable {
                                playback.startSleepTimer(mins)
                                onDismiss()
                            }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("$mins ${if (s.isEnglish) "m" else "м"}", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.1f))
                    .clickable {
                        playback.setSleepTimerEndOfTrack()
                        onDismiss()
                    }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (s.isEnglish) "End of track" else "До конца трека",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                androidx.compose.foundation.text.BasicTextField(
                    value = customSleepText,
                    onValueChange = { txt -> customSleepText = txt.filter { it.isDigit() }.take(3) },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 15.sp),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(PulseTheme.Accent)
                        .clickable {
                            customSleepText.toIntOrNull()?.takeIf { it > 0 }?.let { mins ->
                                playback.startSleepTimer(mins)
                                onDismiss()
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text(if (s.isEnglish) "Set" else "Задать", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
            if (isActive) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFFFF2D55).copy(alpha = 0.22f))
                        .clickable {
                            playback.cancelSleepTimer()
                            onDismiss()
                        }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (s.isEnglish) "Turn off" else "Выключить",
                        color = Color(0xFFFF2D55),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun AudioOutputRouteDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val mediaRouter = remember { context.getSystemService(Context.MEDIA_ROUTER_SERVICE) as MediaRouter }
    var selectedRoute by remember { mutableStateOf(mediaRouter.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO)) }
    val routes = remember(selectedRoute) {
        val count = mediaRouter.routeCount
        (0 until count)
            .map { mediaRouter.getRouteAt(it) }
            .filter { (it.supportedTypes and MediaRouter.ROUTE_TYPE_LIVE_AUDIO) != 0 }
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
                text = LocalStrings.current.selectAudioOutput,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )

            routes.forEach { route ->
                val isSelected = route == selectedRoute
                val name = route.name?.toString()?.takeIf { it.isNotBlank() } ?: LocalStrings.current.audioOutput
                val isBluetooth = route.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_BLUETOOTH
                val icon = when {
                    isBluetooth -> Icons.Rounded.BluetoothAudio
                    route == mediaRouter.defaultRoute -> Icons.Rounded.PhoneAndroid
                    else -> Icons.Rounded.Speaker
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isSelected) Color.White.copy(alpha = 0.88f) else Color.White.copy(alpha = 0.08f))
                        .clickable {
                            try {
                                mediaRouter.selectRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO, route)
                                selectedRoute = route
                            } catch (_: Throwable) {
                            }
                            onDismiss()
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (isSelected) Color.Black else Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = name,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isSelected) Color.Black else Color.White,
                        modifier = Modifier.weight(1f)
                    )
                    if (isSelected) {
                        Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    Button(
                        onClick = {
                            try {
                                context.startActivity(Intent(Settings.Panel.ACTION_VOLUME))
                            } catch (_: Throwable) {
                            }
                            onDismiss()
                        },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = PulseTheme.ElevatedSurface),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (LocalStrings.current.isEnglish) "Sound Panel" else "Панель звука", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                Button(
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                        onDismiss()
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = PulseTheme.ElevatedSurface),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Bluetooth", color = PulseTheme.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
