package dev.shelt33r.pulsedsp.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import dev.shelt33r.pulsedsp.ui.components.SwipeBackContainer
import dev.shelt33r.pulsedsp.ui.theme.LocalLayoutConfig
import dev.shelt33r.pulsedsp.ui.theme.rememberPulseLayoutConfig
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shelt33r.pulsedsp.audio.PlaybackController
import dev.shelt33r.pulsedsp.library.LibraryManager
import dev.shelt33r.pulsedsp.library.Track
import dev.shelt33r.pulsedsp.lyrics.LyricsManager
import dev.shelt33r.pulsedsp.ui.components.ArtworkImage
import dev.shelt33r.pulsedsp.ui.components.ScreenAmbientBackdrop
import dev.shelt33r.pulsedsp.ui.theme.LocalOledMode
import dev.shelt33r.pulsedsp.ui.theme.LocalScreenBackdropActive
import dev.shelt33r.pulsedsp.ui.theme.LocalStrings
import dev.shelt33r.pulsedsp.ui.theme.PulseTheme
import dev.shelt33r.pulsedsp.ui.theme.UiPreferencesManager

enum class AppTab(val icon: ImageVector) {
    HOME(Icons.Rounded.Home),
    LIBRARY(Icons.Rounded.LibraryMusic),
    SETTINGS(Icons.Rounded.Settings);

    @Composable
    fun localizedTitle(): String {
        val s = LocalStrings.current
        return when (this) {
            HOME -> s.tabHome
            LIBRARY -> s.tabLibrary
            SETTINGS -> s.tabSettings
        }
    }
}

enum class LibraryCollection {
    NONE,
    ON_DEVICE,
    FAVORITES,
    PLAYLISTS,
    ALBUMS,
    ARTIST,
    FOLDERS
}

private data class FolderSelection(
    val treeUri: String?,
    val displayName: String
)

private data class HomePlaylistTarget(
    val title: String,
    val tracks: List<Track>
)

private sealed interface RootRoute {
    val depth: Int

    data class Tab(val tab: AppTab) : RootRoute {
        override val depth: Int = 0
    }

    data object HomeSearch : RootRoute {
        override val depth: Int = 1
    }

    data class HomePlaylist(val target: HomePlaylistTarget) : RootRoute {
        override val depth: Int = 1
    }

    data class Collection(val collection: LibraryCollection) : RootRoute {
        override val depth: Int = 1
    }

    data class Artist(val artistName: String) : RootRoute {
        override val depth: Int = 1
    }

    data class FolderDetail(val folder: FolderSelection) : RootRoute {
        override val depth: Int = 2
    }

    data class AlbumDetail(val albumKey: String) : RootRoute {
        override val depth: Int = 2
    }

    data class PlaylistDetail(val playlistId: String) : RootRoute {
        override val depth: Int = 2
    }
}

@Composable
fun RootScreen(
    library: LibraryManager,
    playback: PlaybackController,
    lyricsManager: LyricsManager,
    uiPreferences: UiPreferencesManager,
    onHighFreqProgressChange: (Boolean) -> Unit = {}
) {
    val s = LocalStrings.current
    var selectedTab by rememberSaveable { mutableStateOf(AppTab.HOME) }
    var activeCollection by rememberSaveable { mutableStateOf(LibraryCollection.NONE) }
    var selectedFolder by remember { mutableStateOf<FolderSelection?>(null) }
    var selectedAlbumKey by rememberSaveable { mutableStateOf<String?>(null) }
    var albumOpenedFromPlayer by rememberSaveable { mutableStateOf(false) }
    var playerJumpReturnTab by rememberSaveable { mutableStateOf<AppTab?>(null) }
    var selectedArtistName by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedPlaylistId by rememberSaveable { mutableStateOf<String?>(null) }
    var activeHomePlaylist by remember { mutableStateOf<HomePlaylistTarget?>(null) }
    var isHomeSearchOpen by rememberSaveable { mutableStateOf(false) }
    var isPlayerOpen by rememberSaveable { mutableStateOf(false) }
    var suppressPlayerExitAnim by remember { mutableStateOf(false) }
    var isDspOpen by rememberSaveable { mutableStateOf(false) }
    var isSettingsOpen by rememberSaveable { mutableStateOf(false) }
    var lrcEditorTrack by remember { mutableStateOf<Track?>(null) }

    val tracks by library.tracks.collectAsStateWithLifecycle()
    val currentTrack by playback.currentTrack.collectAsStateWithLifecycle()
    val isPlaying by playback.isPlaying.collectAsStateWithLifecycle()
    // Held as State (not delegated) so only the MiniPlayer progress bar reads it, instead of
    // recomposing the entire RootScreen on every 250 ms / 1 s position tick.
    val currentTimeState = playback.currentTimeSec.collectAsStateWithLifecycle()
    val duration by playback.durationSec.collectAsStateWithLifecycle()
    val customHomeTitle by uiPreferences.customHomeTitle.collectAsStateWithLifecycle()
    val keepScreenOnPlayer by uiPreferences.keepScreenOnPlayer.collectAsStateWithLifecycle()
    val keepScreenOnLyrics by uiPreferences.keepScreenOnLyrics.collectAsStateWithLifecycle()
    val powerSavingMode by uiPreferences.powerSavingMode.collectAsStateWithLifecycle()
    val lyricsOnlineLrclib by uiPreferences.lyricsOnlineLrclib.collectAsStateWithLifecycle()
    val lyricsOnlineNetease by uiPreferences.lyricsOnlineNetease.collectAsStateWithLifecycle()
    val playerBlurEnabled by uiPreferences.playerBlurEnabled.collectAsStateWithLifecycle()
    val playlistOledMode by uiPreferences.playlistOledModeEnabled.collectAsStateWithLifecycle()
    val playerBackdropDarkness by uiPreferences.playerBackdropDarkness.collectAsStateWithLifecycle()
    val playerBlurIntensity by uiPreferences.playerBlurIntensity.collectAsStateWithLifecycle()
    val layoutMode by uiPreferences.layoutMode.collectAsStateWithLifecycle()
    val layoutConfig = rememberPulseLayoutConfig(layoutMode, uiPreferences.detectedIsTablet)
    val screenBlurEnabled by uiPreferences.screenBlurEnabled.collectAsStateWithLifecycle()
    val screenBlurStyle by uiPreferences.screenBlurStyle.collectAsStateWithLifecycle()
    val oledMode = LocalOledMode.current
    val artworkCornerRadiusDp by uiPreferences.artworkCornerRadiusDp.collectAsStateWithLifecycle()
    val lyricsFontOption by uiPreferences.lyricsFontOption.collectAsStateWithLifecycle()
    val lyricsFontSizeSp by uiPreferences.lyricsFontSizeSp.collectAsStateWithLifecycle()
    val lyricsAlignment by uiPreferences.lyricsAlignment.collectAsStateWithLifecycle()
    val importBannerMessage by library.importBannerMessage.collectAsStateWithLifecycle()

    LaunchedEffect(isPlayerOpen, lrcEditorTrack) {
        onHighFreqProgressChange(isPlayerOpen || lrcEditorTrack != null)
        if (isPlayerOpen) {
            suppressPlayerExitAnim = false
        }
    }

    LaunchedEffect(currentTrack?.id) {
        lyricsManager.loadLyrics(currentTrack)
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            library.addMusicFolder(uri)
        }
    }

    val fileImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            library.importFileToAppLibrary(uri)
        }
    }

    val lrcImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val target = lrcEditorTrack ?: currentTrack
        if (uri != null && target != null) {
            lyricsManager.importLrcFromUri(uri, target)
        }
    }

    val canHandleBack = isPlayerOpen ||
        isHomeSearchOpen ||
        (selectedTab == AppTab.LIBRARY && (selectedFolder != null || selectedPlaylistId != null || selectedAlbumKey != null || selectedArtistName != null || activeCollection != LibraryCollection.NONE)) ||
        (selectedTab == AppTab.HOME && activeHomePlaylist != null)

    BackHandler(enabled = canHandleBack) {
        when {
            isPlayerOpen -> {
                suppressPlayerExitAnim = false
                isPlayerOpen = false
            }
            selectedTab == AppTab.LIBRARY && selectedFolder != null -> selectedFolder = null
            selectedTab == AppTab.LIBRARY && activeCollection == LibraryCollection.ALBUMS && selectedAlbumKey != null -> {
                selectedAlbumKey = null
                if (albumOpenedFromPlayer) {
                    albumOpenedFromPlayer = false
                    activeCollection = LibraryCollection.NONE
                    playerJumpReturnTab?.let { ret ->
                        playerJumpReturnTab = null
                        selectedTab = ret
                    }
                }
            }
            selectedTab == AppTab.LIBRARY && activeCollection == LibraryCollection.PLAYLISTS && selectedPlaylistId != null -> selectedPlaylistId = null
            selectedTab == AppTab.LIBRARY && activeCollection == LibraryCollection.ARTIST -> {
                selectedArtistName = null
                activeCollection = LibraryCollection.NONE
                playerJumpReturnTab?.let { ret ->
                    playerJumpReturnTab = null
                    selectedTab = ret
                }
            }
            selectedTab == AppTab.LIBRARY && activeCollection != LibraryCollection.NONE -> {
                selectedAlbumKey = null
                albumOpenedFromPlayer = false
                playerJumpReturnTab = null
                selectedArtistName = null
                activeCollection = LibraryCollection.NONE
            }
            isHomeSearchOpen -> isHomeSearchOpen = false
            selectedTab == AppTab.HOME && activeHomePlaylist != null -> activeHomePlaylist = null
        }
    }

    val useSideNav = layoutConfig.isTabletLayout || layoutConfig.isLandscape
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomContentPadding = navBarBottom + if (useSideNav) {
        if (currentTrack != null) 88.dp else 20.dp
    } else {
        if (currentTrack != null) 154.dp else 84.dp
    }

    val selectTabAction: (AppTab) -> Unit = { tab ->
        if (tab == AppTab.SETTINGS) {
            isSettingsOpen = true
        } else {
            playerJumpReturnTab = null
            if (tab == AppTab.HOME) {
                activeHomePlaylist = null
                isHomeSearchOpen = false
            }
            if (tab == AppTab.LIBRARY) {
                isHomeSearchOpen = false
                selectedFolder = null
                selectedAlbumKey = null
                selectedArtistName = null
                if (selectedTab == AppTab.LIBRARY) {
                    activeCollection = LibraryCollection.NONE
                }
            } else {
                selectedFolder = null
                selectedAlbumKey = null
                selectedArtistName = null
                activeCollection = LibraryCollection.NONE
            }
            selectedTab = tab
        }
    }

    CompositionLocalProvider(LocalLayoutConfig provides layoutConfig) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PulseTheme.Background)
    ) {
      if (screenBlurEnabled) {
          ScreenAmbientBackdrop(
              library = library,
              track = currentTrack,
              style = screenBlurStyle,
              oledMode = oledMode,
              blurIntensity = playerBlurIntensity
          )
      }
      CompositionLocalProvider(LocalScreenBackdropActive provides screenBlurEnabled) {
      Row(modifier = Modifier.fillMaxSize()) {
        if (useSideNav) {
            val railBg = if (oledMode) Color.Black else Color(0xFF141418)
            NavigationRail(
                containerColor = railBg,
                contentColor = Color.White,
                modifier = Modifier
                    .background(railBg)
                    .statusBarsPadding()
                    .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Start))
            ) {
                Spacer(Modifier.height(12.dp))
                val railColors = NavigationRailItemDefaults.colors(
                    selectedIconColor = PulseTheme.Accent,
                    selectedTextColor = PulseTheme.Accent,
                    unselectedIconColor = Color.White.copy(alpha = 0.65f),
                    unselectedTextColor = Color.White.copy(alpha = 0.65f),
                    indicatorColor = PulseTheme.Accent.copy(alpha = 0.16f)
                )
                val activeTab = if (isSettingsOpen) AppTab.SETTINGS else selectedTab
                NavigationRailItem(
                    selected = activeTab == AppTab.HOME,
                    onClick = { selectTabAction(AppTab.HOME) },
                    icon = { Icon(Icons.Rounded.Home, contentDescription = s.tabHome) },
                    label = { Text(s.tabHome, maxLines = 1) },
                    colors = railColors
                )
                NavigationRailItem(
                    selected = activeTab == AppTab.LIBRARY,
                    onClick = { selectTabAction(AppTab.LIBRARY) },
                    icon = { Icon(Icons.Rounded.LibraryMusic, contentDescription = s.tabLibrary) },
                    label = { Text(s.tabLibrary, maxLines = 1) },
                    colors = railColors
                )
                NavigationRailItem(
                    selected = activeTab == AppTab.SETTINGS,
                    onClick = { selectTabAction(AppTab.SETTINGS) },
                    icon = { Icon(Icons.Rounded.Settings, contentDescription = s.tabSettings) },
                    label = { Text(s.tabSettings, maxLines = 1) },
                    colors = railColors
                )
            }
        }
      Box(modifier = Modifier.weight(1f).fillMaxSize()) {
        // Main Tab / Collection Content (smooth iOS-style push/pop transitions)
        val currentRoute: RootRoute = when {
            selectedTab == AppTab.LIBRARY && activeCollection != LibraryCollection.NONE -> {
                when (activeCollection) {
                    LibraryCollection.FOLDERS -> selectedFolder?.let { RootRoute.FolderDetail(it) }
                        ?: RootRoute.Collection(LibraryCollection.FOLDERS)
                    LibraryCollection.PLAYLISTS -> selectedPlaylistId?.let { RootRoute.PlaylistDetail(it) }
                        ?: RootRoute.Collection(LibraryCollection.PLAYLISTS)
                    LibraryCollection.ALBUMS -> selectedAlbumKey?.let { RootRoute.AlbumDetail(it) }
                        ?: RootRoute.Collection(LibraryCollection.ALBUMS)
                    LibraryCollection.ARTIST -> RootRoute.Artist(selectedArtistName.orEmpty())
                    LibraryCollection.ON_DEVICE, LibraryCollection.FAVORITES -> RootRoute.Collection(activeCollection)
                    LibraryCollection.NONE -> RootRoute.Tab(selectedTab)
                }
            }
            isHomeSearchOpen -> RootRoute.HomeSearch
            selectedTab == AppTab.HOME && activeHomePlaylist != null -> RootRoute.HomePlaylist(activeHomePlaylist!!)
            else -> RootRoute.Tab(selectedTab)
        }
        AnimatedContent(
            targetState = currentRoute,
            transitionSpec = {
                val fromDepth = initialState.depth
                val toDepth = targetState.depth
                val slideSpec = tween<androidx.compose.ui.unit.IntOffset>(durationMillis = 240, easing = FastOutSlowInEasing)
                when {
                    toDepth > fromDepth -> {
                        if (screenBlurEnabled) {
                            // Full side-by-side slide so transparent screens over the shared backdrop never overlap
                            (slideInHorizontally(slideSpec) { it } togetherWith
                                slideOutHorizontally(slideSpec) { -it })
                                .using(null)
                                .apply { targetContentZIndex = toDepth.toFloat() }
                        } else {
                            // Crisp opaque iOS-style push (no alpha blending between screens)
                            (slideInHorizontally(slideSpec) { it } togetherWith
                                slideOutHorizontally(slideSpec) { -it / 4 })
                                .using(null)
                                .apply { targetContentZIndex = toDepth.toFloat() }
                        }
                    }
                    toDepth < fromDepth -> {
                        if (screenBlurEnabled) {
                            // Full side-by-side slide so transparent screens over the shared backdrop never overlap
                            (slideInHorizontally(slideSpec) { -it } togetherWith
                                slideOutHorizontally(slideSpec) { it })
                                .using(null)
                                .apply { targetContentZIndex = toDepth.toFloat() }
                        } else {
                            // Crisp opaque iOS-style pop (no alpha blending between screens)
                            (slideInHorizontally(slideSpec) { -it / 4 } togetherWith
                                slideOutHorizontally(slideSpec) { it })
                                .using(null)
                                .apply { targetContentZIndex = toDepth.toFloat() }
                        }
                    }
                    else -> {
                        // Non-overlapping quick crossfade for tab switches so text doesn't double
                        (fadeIn(tween(110, delayMillis = 55, easing = FastOutSlowInEasing)) togetherWith
                            fadeOut(tween(65, easing = FastOutSlowInEasing)))
                            .using(null)
                            .apply { targetContentZIndex = toDepth.toFloat() }
                    }
                }
            },
            label = "rootNavTransition"
        ) { route ->
        val swipeBackEnabled = (route == currentRoute) && !isPlayerOpen && !isDspOpen && !isSettingsOpen
        when (route) {
            is RootRoute.FolderDetail -> {
                SwipeBackContainer(
                    enabled = swipeBackEnabled,
                    onBack = { selectedFolder = null }
                ) {
                    val folderTracks = remember(tracks, route.folder.treeUri) {
                        library.tracksForFolder(route.folder.treeUri, tracks)
                    }
                    TrackCollectionScreen(
                        title = route.folder.displayName,
                        tracks = folderTracks,
                        showSortPicker = true,
                        library = library,
                        playback = playback,
                        bottomContentPadding = bottomContentPadding,
                        onBack = { selectedFolder = null },
                        onOpenLrcEditor = { lrcEditorTrack = it },
                        onOpenDSP = { isDspOpen = true },
                        oledMode = playlistOledMode
                    )
                }
            }
            is RootRoute.PlaylistDetail -> {
                SwipeBackContainer(
                    enabled = swipeBackEnabled,
                    onBack = { selectedPlaylistId = null }
                ) {
                    PlaylistDetailScreen(
                        playlistId = route.playlistId,
                        library = library,
                        playback = playback,
                        playlistManager = library.playlistManager,
                        bottomContentPadding = bottomContentPadding,
                        onBack = { selectedPlaylistId = null },
                        onOpenLrcEditor = { lrcEditorTrack = it },
                        onOpenDSP = { isDspOpen = true }
                    )
                }
            }
            is RootRoute.AlbumDetail -> {
                val closeAlbum: () -> Unit = {
                    selectedAlbumKey = null
                    if (albumOpenedFromPlayer) {
                        albumOpenedFromPlayer = false
                        activeCollection = LibraryCollection.NONE
                        playerJumpReturnTab?.let { ret ->
                            playerJumpReturnTab = null
                            selectedTab = ret
                        }
                    }
                }
                SwipeBackContainer(
                    enabled = swipeBackEnabled,
                    onBack = closeAlbum
                ) {
                    val albumsVersion by library.albumsVersion.collectAsStateWithLifecycle()
                    val album = remember(route.albumKey, albumsVersion) {
                        library.albumGroup(route.albumKey, tracks)
                    }
                    val syncedAlbumTracks = remember(tracks, album) {
                        val list = album?.tracks ?: emptyList()
                        if (list.isEmpty()) emptyList()
                        else {
                            val byId = tracks.associateBy { it.id }
                            list.map { byId[it.id] ?: it }
                        }
                    }
                    TrackCollectionScreen(
                        title = album?.title ?: route.albumKey,
                        tracks = syncedAlbumTracks,
                        showSortPicker = false,
                        library = library,
                        playback = playback,
                        bottomContentPadding = bottomContentPadding,
                        onBack = closeAlbum,
                        onOpenLrcEditor = { lrcEditorTrack = it },
                        onOpenDSP = { isDspOpen = true },
                        oledMode = playlistOledMode,
                        artworkTrack = album?.coverTrack
                    )
                }
            }
            is RootRoute.Artist -> {
                val closeArtist: () -> Unit = {
                    selectedArtistName = null
                    activeCollection = LibraryCollection.NONE
                    playerJumpReturnTab?.let { ret ->
                        playerJumpReturnTab = null
                        selectedTab = ret
                    }
                }
                SwipeBackContainer(
                    enabled = swipeBackEnabled,
                    onBack = closeArtist
                ) {
                    val artistTracks = remember(tracks, route.artistName) {
                        library.tracksForArtist(route.artistName, tracks)
                    }
                    val displayArtist = remember(artistTracks, route.artistName) {
                        artistTracks.firstNotNullOfOrNull { LibraryManager.validArtistName(it.artist) } ?: route.artistName
                    }
                    val coverTrack = remember(artistTracks) {
                        artistTracks.firstOrNull { it.artworkFileName != null } ?: artistTracks.firstOrNull()
                    }
                    TrackCollectionScreen(
                        title = displayArtist,
                        tracks = artistTracks,
                        showSortPicker = true,
                        library = library,
                        playback = playback,
                        bottomContentPadding = bottomContentPadding,
                        onBack = closeArtist,
                        onOpenLrcEditor = { lrcEditorTrack = it },
                        onOpenDSP = { isDspOpen = true },
                        oledMode = playlistOledMode,
                        artworkTrack = coverTrack
                    )
                }
            }
            is RootRoute.Collection -> {
                SwipeBackContainer(
                    enabled = swipeBackEnabled,
                    onBack = { activeCollection = LibraryCollection.NONE }
                ) {
                    when (route.collection) {
                        LibraryCollection.FOLDERS -> {
                            LibraryFoldersScreen(
                                library = library,
                                bottomContentPadding = bottomContentPadding,
                                onBack = { activeCollection = LibraryCollection.NONE },
                                onOpenFolder = { treeUri, displayName ->
                                    selectedFolder = FolderSelection(treeUri, displayName)
                                },
                                onOpenFolderPicker = { folderPickerLauncher.launch(null) }
                            )
                        }
                        LibraryCollection.PLAYLISTS -> {
                            LibraryPlaylistsScreen(
                                library = library,
                                playlistManager = library.playlistManager,
                                bottomContentPadding = bottomContentPadding,
                                onBack = { activeCollection = LibraryCollection.NONE },
                                onOpenPlaylist = { id -> selectedPlaylistId = id }
                            )
                        }
                        LibraryCollection.ALBUMS -> {
                            LibraryAlbumsScreen(
                                library = library,
                                bottomContentPadding = bottomContentPadding,
                                onBack = { activeCollection = LibraryCollection.NONE },
                                onOpenAlbum = { key ->
                                albumOpenedFromPlayer = false
                                selectedAlbumKey = key
                            }
                            )
                        }
                        LibraryCollection.ON_DEVICE, LibraryCollection.FAVORITES -> {
                            val collectionTitle = if (route.collection == LibraryCollection.ON_DEVICE) s.onThisDevice else s.favorites
                            val collectionTracks = remember(tracks, route.collection) {
                                if (route.collection == LibraryCollection.ON_DEVICE) tracks else library.favoriteTracks(tracks)
                            }
                            TrackCollectionScreen(
                                title = collectionTitle,
                                tracks = collectionTracks,
                                showSortPicker = route.collection == LibraryCollection.ON_DEVICE,
                                library = library,
                                playback = playback,
                                bottomContentPadding = bottomContentPadding,
                                onBack = { activeCollection = LibraryCollection.NONE },
                                onOpenLrcEditor = { lrcEditorTrack = it },
                                onOpenDSP = { isDspOpen = true },
                                oledMode = playlistOledMode
                            )
                        }
                        LibraryCollection.ARTIST, LibraryCollection.NONE -> Unit
                    }
                }
            }
            RootRoute.HomeSearch -> {
                SearchScreen(
                    library = library,
                    playback = playback,
                    bottomContentPadding = bottomContentPadding,
                    onBack = { isHomeSearchOpen = false },
                    onOpenLrcEditor = { lrcEditorTrack = it },
                    onOpenDSP = { isDspOpen = true }
                )
            }
            is RootRoute.HomePlaylist -> {
                SwipeBackContainer(
                    enabled = swipeBackEnabled,
                    onBack = { activeHomePlaylist = null }
                ) {
                    val syncedTracks = remember(tracks, route.target) {
                        val byId = tracks.associateBy { it.id }
                        route.target.tracks.mapNotNull { byId[it.id] ?: it }
                    }
                    TrackCollectionScreen(
                        title = route.target.title,
                        tracks = syncedTracks,
                        showSortPicker = false,
                        library = library,
                        playback = playback,
                        bottomContentPadding = bottomContentPadding,
                        onBack = { activeHomePlaylist = null },
                        onOpenLrcEditor = { lrcEditorTrack = it },
                        onOpenDSP = { isDspOpen = true },
                        oledMode = playlistOledMode
                    )
                }
            }
            is RootRoute.Tab -> {
                when (route.tab) {
                    AppTab.HOME, AppTab.SETTINGS -> HomeScreen(
                        library = library,
                        playback = playback,
                        customHomeTitle = customHomeTitle,
                        bottomContentPadding = bottomContentPadding,
                        onOpenSearch = { isHomeSearchOpen = true },
                        onOpenFolderPicker = { folderPickerLauncher.launch(null) },
                        onOpenImportFile = { fileImportLauncher.launch(arrayOf("audio/*")) },
                        onOpenAllTracks = {
                            selectedTab = AppTab.LIBRARY
                            selectedFolder = null
                            activeCollection = LibraryCollection.ON_DEVICE
                        },
                        onOpenPlaylist = { title, list ->
                            activeHomePlaylist = HomePlaylistTarget(title, list)
                        }
                    )
                    AppTab.LIBRARY -> LibraryScreen(
                        library = library,
                        playback = playback,
                        bottomContentPadding = bottomContentPadding,
                        onOpenOnDevice = {
                            selectedFolder = null
                            activeCollection = LibraryCollection.ON_DEVICE
                        },
                        onOpenFavorites = {
                            selectedFolder = null
                            selectedAlbumKey = null
                            selectedArtistName = null
                            selectedPlaylistId = null
                            activeCollection = LibraryCollection.FAVORITES
                        },
                        onOpenPlaylists = {
                            selectedFolder = null
                            selectedAlbumKey = null
                            selectedArtistName = null
                            selectedPlaylistId = null
                            activeCollection = LibraryCollection.PLAYLISTS
                        },
                        onOpenAlbums = {
                            selectedFolder = null
                            selectedAlbumKey = null
                            selectedArtistName = null
                            activeCollection = LibraryCollection.ALBUMS
                        },
                        onOpenFolders = {
                            selectedFolder = null
                            selectedAlbumKey = null
                            selectedArtistName = null
                            activeCollection = LibraryCollection.FOLDERS
                        },
                        onOpenFolderPicker = { folderPickerLauncher.launch(null) },
                        onOpenImportFile = { fileImportLauncher.launch(arrayOf("audio/*")) },
                        onOpenSettings = { isSettingsOpen = true },
                        onOpenSearch = { isHomeSearchOpen = true },
                        onOpenLrcEditor = { lrcEditorTrack = it },
                        onOpenDSP = { isDspOpen = true }
                    )
                }
            }
        }
        }

        // Floating MiniPlayer + Capsule Tab Bar (OLED, matched to iOS proportions)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(
                    if (useSideNav) WindowInsets.navigationBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.End)
                    else WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
                )
                .padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            currentTrack?.let { track ->
                val totalDur = maxOf(0.1, if (duration > 0.0) duration else track.durationSec)
                val progress: () -> Float = remember(currentTimeState, totalDur) {
                    { (currentTimeState.value / totalDur).toFloat().coerceIn(0f, 1f) }
                }
                MiniPlayerCapsule(
                    library = library,
                    track = track,
                    isPlaying = isPlaying,
                    progress = progress,
                    onClick = { isPlayerOpen = true },
                    onPrevious = { playback.previousTrack() },
                    onTogglePlayPause = { playback.togglePlayPause() },
                    onNext = { playback.nextTrack() }
                )
            }

            if (!useSideNav) {
                CapsuleTabBar(
                    selectedTab = if (isSettingsOpen) AppTab.SETTINGS else selectedTab,
                    onSelectTab = selectTabAction
                )
            }
        }

      }
      }
      }
        AnimatedVisibility(
            visible = importBannerMessage != null,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 10.dp, start = 16.dp, end = 16.dp)
        ) {
            val msg = importBannerMessage.orEmpty()
            Row(
                modifier = Modifier
                    .shadow(12.dp, CircleShape)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.88f))
                    .border(0.5.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = PulseTheme.Accent,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = msg,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Full-Screen Player Modal
        AnimatedVisibility(
            visible = isPlayerOpen,
            enter = slideInVertically(
                animationSpec = tween(durationMillis = 250, easing = FastOutSlowInEasing),
                initialOffsetY = { it }
            ),
            exit = if (suppressPlayerExitAnim) {
                ExitTransition.None
            } else {
                slideOutVertically(
                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                    targetOffsetY = { it }
                )
            }
        ) {
            FullPlayerScreen(
                library = library,
                playback = playback,
                lyricsManager = lyricsManager,
                hasOpenModal = isDspOpen || isSettingsOpen || lrcEditorTrack != null,
                keepScreenOnPlayer = keepScreenOnPlayer,
                keepScreenOnLyrics = keepScreenOnLyrics,
                powerSavingMode = powerSavingMode,
                playerBlurEnabled = playerBlurEnabled,
                backdropDarkness = playerBackdropDarkness,
                blurIntensity = playerBlurIntensity,
                artworkCornerRadiusDp = artworkCornerRadiusDp,
                lyricsFontOption = lyricsFontOption,
                lyricsFontSizeSp = lyricsFontSizeSp,
                lyricsAlignment = lyricsAlignment,
                onlineLyricsEnabled = lyricsOnlineLrclib || lyricsOnlineNetease,
                onDismiss = {
                    suppressPlayerExitAnim = false
                    isPlayerOpen = false
                },
                onSwipeDismissComplete = {
                    suppressPlayerExitAnim = true
                    isPlayerOpen = false
                },
                onOpenDSP = { isDspOpen = true },
                onOpenLrcEditor = { lrcEditorTrack = it },
                onImportLrc = { lrcImportLauncher.launch(arrayOf("text/plain", "*/*")) },
                onOpenAlbum = { albumKey ->
                    suppressPlayerExitAnim = false
                    isPlayerOpen = false
                    if (selectedTab != AppTab.LIBRARY) {
                        playerJumpReturnTab = selectedTab
                    }
                    selectedTab = AppTab.LIBRARY
                    selectedFolder = null
                    selectedArtistName = null
                    selectedAlbumKey = albumKey
                    albumOpenedFromPlayer = true
                    activeCollection = LibraryCollection.ALBUMS
                },
                onOpenArtist = { artistName ->
                    suppressPlayerExitAnim = false
                    isPlayerOpen = false
                    if (selectedTab != AppTab.LIBRARY) {
                        playerJumpReturnTab = selectedTab
                    }
                    selectedTab = AppTab.LIBRARY
                    selectedFolder = null
                    selectedAlbumKey = null
                    albumOpenedFromPlayer = false
                    selectedArtistName = artistName
                    activeCollection = LibraryCollection.ARTIST
                }
            )
        }
    }

    if (isDspOpen) {
        DSPSheet(playback = playback, onDismiss = { isDspOpen = false })
    }

    if (isSettingsOpen) {
        SettingsSheet(
            library = library,
            playback = playback,
            lyricsManager = lyricsManager,
            uiPreferences = uiPreferences,
            onOpenFolderPicker = { folderPickerLauncher.launch(null) },
            onDismiss = { isSettingsOpen = false }
        )
    }

    lrcEditorTrack?.let { target ->
        LrcEditorSheet(
            track = target,
            playback = playback,
            lyricsManager = lyricsManager,
            onImportLrc = { lrcImportLauncher.launch(arrayOf("text/plain", "*/*")) },
            onDismiss = { lrcEditorTrack = null }
        )
    }
    }
}

@Composable
private fun MiniPlayerCapsule(
    library: LibraryManager,
    track: Track,
    isPlaying: Boolean,
    progress: () -> Float,
    onClick: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit
) {
    val s = LocalStrings.current
    val centeredTrim = remember {
        LineHeightStyle(
            alignment = LineHeightStyle.Alignment.Center,
            trim = LineHeightStyle.Trim.Both
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black)
            .border(0.5.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val miniArtSizePx = with(androidx.compose.ui.platform.LocalDensity.current) { 42.dp.roundToPx() }
            ArtworkImage(
                library = library,
                track = track,
                cornerRadius = 8.dp,
                targetSizePx = miniArtSizePx,
                modifier = Modifier.size(42.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)
            ) {
                Text(
                    text = track.title,
                    style = LocalTextStyle.current.copy(
                        fontSize = 15.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeightStyle = centeredTrim
                    ),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = track.artist,
                    style = LocalTextStyle.current.copy(
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Normal,
                        lineHeightStyle = centeredTrim
                    ),
                    color = PulseTheme.SecondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            IconButton(onClick = onPrevious, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = Icons.Rounded.FastRewind,
                    contentDescription = s.previous,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(onClick = onTogglePlayPause, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) s.pause else s.play,
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
            IconButton(onClick = onNext, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = Icons.Rounded.FastForward,
                    contentDescription = s.next,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.5.dp)
                .background(Color.White.copy(alpha = 0.12f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .graphicsLayer {
                        scaleX = progress().coerceIn(0.01f, 1f)
                        transformOrigin = TransformOrigin(0f, 0.5f)
                    }
                    .background(PulseTheme.Accent)
            )
        }
    }
}

@Composable
private fun CapsuleTabBar(
    selectedTab: AppTab,
    onSelectTab: (AppTab) -> Unit
) {
    val s = LocalStrings.current
    val centeredTrim = remember {
        LineHeightStyle(
            alignment = LineHeightStyle.Alignment.Center,
            trim = LineHeightStyle.Trim.Both
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(Color.Black)
            .border(0.5.dp, Color.White.copy(alpha = 0.10f), CircleShape)
            .padding(5.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppTab.entries.forEach { tab ->
            val selected = selectedTab == tab
            val tabTitle = tab.localizedTitle()
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(if (selected) PulseTheme.Accent.copy(alpha = 0.18f) else Color.Transparent)
                    .clickable { onSelectTab(tab) }
                    .padding(vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)
            ) {
                Icon(
                    imageVector = tab.icon,
                    contentDescription = tabTitle,
                    tint = if (selected) PulseTheme.Accent else Color.White.copy(alpha = 0.75f),
                    modifier = Modifier.size(21.dp)
                )
                Text(
                    text = tabTitle,
                    style = LocalTextStyle.current.copy(
                        fontSize = 10.5.sp,
                        lineHeight = 13.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        lineHeightStyle = centeredTrim
                    ),
                    maxLines = 1,
                    softWrap = false,
                    color = if (selected) PulseTheme.Accent else Color.White.copy(alpha = 0.75f)
                )
            }
        }
    }
}
