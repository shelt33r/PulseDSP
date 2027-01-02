package dev.shelt33r.pulsedsp.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.shelt33r.pulsedsp.audio.PlaybackController
import dev.shelt33r.pulsedsp.library.LibraryManager
import dev.shelt33r.pulsedsp.library.M3uCodec
import dev.shelt33r.pulsedsp.library.M3uEntry
import dev.shelt33r.pulsedsp.library.PlaylistEntity
import dev.shelt33r.pulsedsp.library.PlaylistManager
import dev.shelt33r.pulsedsp.library.Track
import dev.shelt33r.pulsedsp.ui.components.TrackRow
import dev.shelt33r.pulsedsp.ui.theme.LocalStrings
import dev.shelt33r.pulsedsp.ui.theme.LocalScreenBackdropActive
import dev.shelt33r.pulsedsp.ui.theme.PulseTheme
import kotlin.math.roundToInt

@Composable
fun LibraryPlaylistsScreen(
    library: LibraryManager,
    playlistManager: PlaylistManager,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    onOpenPlaylist: (String) -> Unit
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val tracks by library.tracks.collectAsStateWithLifecycle()
    val playlists by playlistManager.playlists.collectAsStateWithLifecycle()
    val itemsMap by playlistManager.itemsByPlaylist.collectAsStateWithLifecycle()
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    var showCreateDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<PlaylistEntity?>(null) }
    var nameInput by remember { mutableStateOf("") }
    var menuExpanded by remember { mutableStateOf(false) }
    var importSummary by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val m3uImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val tracksSnapshot = tracks
        val isEnglish = s.isEnglish
        scope.launch {
            try {
                val (rawName, result) = withContext(Dispatchers.IO) {
                    val content = context.contentResolver.openInputStream(uri)
                        ?.bufferedReader(Charsets.UTF_8)
                        ?.use { it.readText() } ?: return@withContext null
                    val entries = M3uCodec.parse(content)
                    val matched = M3uCodec.matchEntries(
                        entries = entries,
                        library = tracksSnapshot,
                        relativePathOf = { it.fileName },
                        fileNameOf = { it.fileName }
                    )
                    val name = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')?.ifBlank { "M3U" } ?: "M3U"
                    name to matched
                } ?: return@launch
                playlistManager.createPlaylist(rawName, result.matched)
                importSummary = if (isEnglish) {
                    "Imported «$rawName»: added ${result.matched.size}, not found ${result.unmatched.size}"
                } else {
                    "Импортировано «$rawName»: добавлено ${result.matched.size}, не найдено ${result.unmatched.size}"
                }
            } catch (_: Throwable) {
            }
        }
    }

    val screenBg = if (LocalScreenBackdropActive.current) Color.Transparent else PulseTheme.Background
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(screenBg)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(screenBg)
                .padding(start = 16.dp, end = 16.dp, top = statusBarTop + 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(36.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, s.back, tint = Color.White)
            }
            Spacer(modifier = Modifier.weight(1f))
            Text(if (s.isEnglish) "Playlists" else "Плейлисты", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(modifier = Modifier.weight(1f))
            Box {
                Box(
                    modifier = Modifier.size(36.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable { menuExpanded = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Add, null, tint = PulseTheme.Accent)
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = PulseTheme.ElevatedSurface
                ) {
                    DropdownMenuItem(
                        text = { Text(if (s.isEnglish) "New Playlist" else "Новый плейлист", color = Color.White) },
                        onClick = { menuExpanded = false; nameInput = ""; showCreateDialog = true }
                    )
                    DropdownMenuItem(
                        text = { Text(if (s.isEnglish) "Import M3U / M3U8" else "Импорт M3U / M3U8", color = Color.White) },
                        onClick = { menuExpanded = false; m3uImportLauncher.launch(arrayOf("*/*")) }
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomContentPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (importSummary != null) {
                item(key = "import_summary", contentType = "banner") {
                    Text(
                        text = importSummary!!,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(PulseTheme.CardSurface).padding(12.dp)
                    )
                }
            }

            if (playlists.isEmpty()) {
                item(key = "empty_playlists", contentType = "empty") {
                    Column(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(PulseTheme.CardSurface).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.QueueMusic, null, tint = PulseTheme.Accent, modifier = Modifier.size(40.dp))
                        Text(if (s.isEnglish) "No playlists yet" else "Плейлистов пока нет", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Text(
                            text = if (s.isEnglish) "Create a playlist or import an .m3u / .m3u8 file." else "Создайте плейлист или импортируйте .m3u / .m3u8.",
                            fontSize = 13.5.sp,
                            color = PulseTheme.SecondaryText
                        )
                    }
                }
            } else {
                item(key = "playlists_card", contentType = "playlists_card") {
                    Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(PulseTheme.CardSurface)) {
                        playlists.forEachIndexed { idx, pl ->
                            if (idx > 0) HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 52.dp))
                            var rowMenu by remember { mutableStateOf(false) }
                            val count = itemsMap[pl.id]?.size ?: 0
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { onOpenPlaylist(pl.id) }.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.QueueMusic, null, tint = PulseTheme.Accent, modifier = Modifier.size(22.dp))
                                Spacer(modifier = Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(pl.name, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(s.tracksCountShort(count), fontSize = 13.sp, color = PulseTheme.SecondaryText)
                                }
                                Box {
                                    Icon(
                                        Icons.Rounded.MoreVert,
                                        null,
                                        tint = PulseTheme.SecondaryText,
                                        modifier = Modifier.size(24.dp).clickable { rowMenu = true }
                                    )
                                    DropdownMenu(expanded = rowMenu, onDismissRequest = { rowMenu = false }, containerColor = PulseTheme.ElevatedSurface) {
                                        DropdownMenuItem(
                                            text = { Text(if (s.isEnglish) "Rename" else "Переименовать", color = Color.White) },
                                            onClick = { rowMenu = false; nameInput = pl.name; renameTarget = pl }
                                        )
                                        DropdownMenuItem(
                                            text = { Text(s.delete, color = Color(0xFFFF453A)) },
                                            onClick = { rowMenu = false; playlistManager.deletePlaylist(pl.id) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog || renameTarget != null) {
        Dialog(onDismissRequest = { showCreateDialog = false; renameTarget = null }) {
            Column(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(PulseTheme.ElevatedSurface).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = if (renameTarget != null) (if (s.isEnglish) "Rename Playlist" else "Переименовать") else (if (s.isEnglish) "New Playlist" else "Новый плейлист"),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                BasicTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                    cursorBrush = SolidColor(PulseTheme.Accent),
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.08f)).padding(12.dp)
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.1f))
                            .clickable { showCreateDialog = false; renameTarget = null }.padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) { Text(if (s.isEnglish) "Cancel" else "Отмена", color = Color.White) }
                    Box(
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(PulseTheme.Accent)
                            .clickable {
                                val target = renameTarget
                                if (target != null) playlistManager.renamePlaylist(target.id, nameInput)
                                else playlistManager.createPlaylist(nameInput)
                                showCreateDialog = false
                                renameTarget = null
                            }.padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) { Text(s.done, color = Color.White, fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

@Composable
fun PlaylistDetailScreen(
    playlistId: String,
    library: LibraryManager,
    playback: PlaybackController,
    playlistManager: PlaylistManager,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    onOpenLrcEditor: (Track) -> Unit,
    onOpenDSP: () -> Unit
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val tracks by library.tracks.collectAsStateWithLifecycle()
    val playlists by playlistManager.playlists.collectAsStateWithLifecycle()
    val itemsMap by playlistManager.itemsByPlaylist.collectAsStateWithLifecycle()
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    val playlist = playlists.firstOrNull { it.id == playlistId }
    val byId = remember(tracks) { tracks.associateBy { it.id } }
    val rawItems = itemsMap[playlistId].orEmpty()
    val playableTracks = remember(rawItems, byId) { rawItems.mapNotNull { byId[it.trackId] } }

    var headerMenuExpanded by remember { mutableStateOf(false) }
    var isEditing by remember { mutableStateOf(false) }
    var showAddTracksDialog by remember { mutableStateOf(false) }
    var addSearchQuery by remember { mutableStateOf("") }
    var selectedTrackIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("audio/x-mpegurl")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val m3uEntries = playableTracks.map { t ->
                M3uEntry(path = t.fileName, title = "${t.artist} - ${t.title}", durationSec = t.durationSec.roundToInt())
            }
            val text = M3uCodec.write(m3uEntries)
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
            }
        } catch (_: Throwable) {
        }
    }

    val screenBg = if (LocalScreenBackdropActive.current) Color.Transparent else PulseTheme.Background
    Column(modifier = Modifier.fillMaxSize().background(screenBg)) {
        Row(
            modifier = Modifier.fillMaxWidth().background(screenBg)
                .padding(start = 16.dp, end = 16.dp, top = statusBarTop + 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(36.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, s.back, tint = Color.White) }
            Spacer(modifier = Modifier.weight(1f))
            Text(playlist?.name ?: "", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(modifier = Modifier.weight(1f))
            if (isEditing) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(PulseTheme.Accent)
                        .clickable { isEditing = false }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(s.done, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            } else {
                Box {
                    Box(
                        modifier = Modifier.size(36.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f))
                            .clickable { headerMenuExpanded = true },
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Rounded.MoreHoriz, null, tint = Color.White, modifier = Modifier.size(20.dp)) }
                    DropdownMenu(
                        expanded = headerMenuExpanded,
                        onDismissRequest = { headerMenuExpanded = false },
                        containerColor = PulseTheme.ElevatedSurface
                    ) {
                        DropdownMenuItem(
                            text = { Text(if (s.isEnglish) "Add Tracks" else "Добавить треки", color = Color.White) },
                            leadingIcon = { Icon(Icons.Rounded.Add, null, tint = Color.White) },
                            onClick = {
                                headerMenuExpanded = false
                                addSearchQuery = ""
                                selectedTrackIds = emptySet()
                                showAddTracksDialog = true
                            }
                        )
                        if (rawItems.isNotEmpty()) {
                            DropdownMenuItem(
                                text = { Text(if (s.isEnglish) "Edit Order & Remove" else "Порядок и удаление", color = Color.White) },
                                onClick = {
                                    headerMenuExpanded = false
                                    isEditing = true
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(if (s.isEnglish) "Export M3U8" else "Экспорт M3U8", color = Color.White) },
                            leadingIcon = { Icon(Icons.Rounded.UploadFile, null, tint = Color.White) },
                            onClick = {
                                headerMenuExpanded = false
                                exportLauncher.launch("${playlist?.name ?: "playlist"}.m3u8")
                            }
                        )
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomContentPadding)
        ) {
            item {
                Row(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.weight(1f).clip(CircleShape).background(PulseTheme.CardSurface)
                            .clickable { playableTracks.firstOrNull()?.let { playback.playTrack(it, playableTracks, false) } }
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null, tint = PulseTheme.Accent, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(s.play, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = PulseTheme.Accent)
                    }
                    Row(
                        modifier = Modifier.weight(1f).clip(CircleShape).background(PulseTheme.CardSurface)
                            .clickable { playableTracks.randomOrNull()?.let { playback.playTrack(it, playableTracks, true) } }
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Shuffle, null, tint = PulseTheme.Accent, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(s.shuffle, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = PulseTheme.Accent)
                    }
                }
            }

            itemsIndexed(
                items = rawItems,
                key = { idx, it -> "${it.trackId}_$idx" },
                contentType = { _, _ -> "playlist_track" }
            ) { idx, item ->
                val resolved = byId[item.trackId]
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (resolved != null) {
                            PlaylistTrackRowItem(
                                library = library,
                                playback = playback,
                                track = resolved,
                                playableTracks = playableTracks,
                                isEditing = isEditing,
                                onEditLyrics = { onOpenLrcEditor(resolved) },
                                onOpenDSP = onOpenDSP
                            )
                        } else {
                            Column(modifier = Modifier.padding(vertical = 10.dp)) {
                                Text(item.fallbackTitle ?: item.fallbackPath ?: item.trackId, fontSize = 15.sp, color = PulseTheme.TertiaryText, maxLines = 1)
                                Text(if (s.isEnglish) "Unavailable" else "Недоступен", fontSize = 12.sp, color = PulseTheme.Accent.copy(alpha = 0.8f))
                            }
                        }
                    }
                    if (isEditing) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowUp,
                                contentDescription = null,
                                tint = if (idx > 0) Color.White else Color.White.copy(alpha = 0.25f),
                                modifier = Modifier.size(28.dp).clickable(enabled = idx > 0) {
                                    playlistManager.moveItem(playlistId, idx, idx - 1)
                                }.padding(2.dp)
                            )
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = null,
                                tint = if (idx < rawItems.lastIndex) Color.White else Color.White.copy(alpha = 0.25f),
                                modifier = Modifier.size(28.dp).clickable(enabled = idx < rawItems.lastIndex) {
                                    playlistManager.moveItem(playlistId, idx, idx + 1)
                                }.padding(2.dp)
                            )
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = s.delete,
                                tint = Color(0xFFFF453A),
                                modifier = Modifier.size(28.dp).clickable {
                                    playlistManager.removeItem(playlistId, item.position)
                                }.padding(4.dp)
                            )
                        }
                    }
                }
                HorizontalDivider(color = PulseTheme.DividerColor)
            }
        }
    }

    if (showAddTracksDialog) {
        val filtered = remember(tracks, addSearchQuery) {
            val q = addSearchQuery.trim()
            if (q.isEmpty()) tracks
            else tracks.filter {
                it.title.contains(q, ignoreCase = true) ||
                    it.artist.contains(q, ignoreCase = true) ||
                    it.fileName.contains(q, ignoreCase = true)
            }
        }
        Dialog(onDismissRequest = { showAddTracksDialog = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(PulseTheme.ElevatedSurface)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = if (s.isEnglish) "Add Tracks" else "Добавить треки",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Search, null, tint = PulseTheme.SecondaryText, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    BasicTextField(
                        value = addSearchQuery,
                        onValueChange = { addSearchQuery = it },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                        cursorBrush = SolidColor(PulseTheme.Accent),
                        modifier = Modifier.weight(1f),
                        decorationBox = { inner ->
                            if (addSearchQuery.isEmpty()) {
                                Text(s.searchPlaceholder, color = PulseTheme.SecondaryText, fontSize = 13.5.sp)
                            }
                            inner()
                        }
                    )
                }
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    contentPadding = PaddingValues(vertical = 2.dp)
                ) {
                    itemsIndexed(
                        items = filtered.take(200),
                        key = { _, t -> t.id },
                        contentType = { _, _ -> "picker_track" }
                    ) { _, t ->
                        val picked = t.id in selectedTrackIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    selectedTrackIds = if (picked) selectedTrackIds - t.id else selectedTrackIds + t.id
                                }
                                .padding(vertical = 8.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(t.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(t.artist, fontSize = 12.sp, color = PulseTheme.SecondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (picked) {
                                Icon(Icons.Rounded.Check, null, tint = PulseTheme.Accent, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.1f))
                            .clickable { showAddTracksDialog = false }.padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) { Text(if (s.isEnglish) "Cancel" else "Отмена", color = Color.White) }
                    Box(
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(PulseTheme.Accent)
                            .clickable {
                                val toAdd = tracks.filter { it.id in selectedTrackIds }
                                playlistManager.addTracks(playlistId, toAdd)
                                showAddTracksDialog = false
                            }.padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val label = if (selectedTrackIds.isNotEmpty()) "${if (s.isEnglish) "Add" else "Добавить"} (${selectedTrackIds.size})" else (if (s.isEnglish) "Add" else "Добавить")
                        Text(label, color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistTrackRowItem(
    library: LibraryManager,
    playback: PlaybackController,
    track: Track,
    playableTracks: List<Track>,
    isEditing: Boolean,
    onEditLyrics: () -> Unit,
    onOpenDSP: () -> Unit
) {
    val currentTrack by playback.currentTrack.collectAsStateWithLifecycle()
    val isActive = currentTrack?.id == track.id
    val isPlaying by playback.isPlaying.collectAsStateWithLifecycle()

    TrackRow(
        library = library,
        track = track,
        isActive = isActive,
        isPlaying = isActive && isPlaying,
        onTap = {
            if (!isEditing) playback.playTrack(track, playableTracks)
        },
        onToggleFavorite = { library.toggleFavorite(track) },
        onEditLyrics = onEditLyrics,
        onOpenDSP = onOpenDSP,
        onPlayNext = { playback.playNext(track) },
        onAddToQueue = { playback.addToQueue(track) }
    )
}
