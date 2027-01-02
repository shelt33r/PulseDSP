package dev.shelt33r.pulsedsp.library

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

@Immutable
data class ResolvedPlaylistItem(
    val position: Int,
    val trackId: String,
    val track: Track?,          // null when track was deleted/reindexed -> show as unavailable, never delete silently
    val fallbackTitle: String?,
    val fallbackPath: String?
) {
    val isAvailable: Boolean get() = track != null
}

@Immutable
data class PlaylistModel(
    val entity: PlaylistEntity,
    val items: List<ResolvedPlaylistItem>
) {
    val availableTracks: List<Track> get() = items.mapNotNull { it.track }
}

@Stable
class PlaylistManager(
    private val dao: PlaylistDao
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _playlists = MutableStateFlow<List<PlaylistEntity>>(emptyList())
    val playlists: StateFlow<List<PlaylistEntity>> = _playlists.asStateFlow()

    private val _itemsByPlaylist = MutableStateFlow<Map<String, List<PlaylistItemEntity>>>(emptyMap())
    val itemsByPlaylist: StateFlow<Map<String, List<PlaylistItemEntity>>> = _itemsByPlaylist.asStateFlow()

    init {
        scope.launch { reload() }
    }

    suspend fun reload() {
        val allPlaylists = dao.getAllPlaylists()
        val allItems = dao.getAllItems().groupBy { it.playlistId }
        _playlists.value = allPlaylists
        _itemsByPlaylist.value = allItems
    }

    fun resolvePlaylists(libraryTracks: List<Track>): List<PlaylistModel> {
        val byId = libraryTracks.associateBy { it.id }
        val itemsMap = _itemsByPlaylist.value
        return _playlists.value.map { entity ->
            val rawItems = itemsMap[entity.id].orEmpty()
            val resolved = rawItems.map { item ->
                ResolvedPlaylistItem(
                    position = item.position,
                    trackId = item.trackId,
                    track = byId[item.trackId],
                    fallbackTitle = item.fallbackTitle,
                    fallbackPath = item.fallbackPath
                )
            }
            PlaylistModel(entity, resolved)
        }
    }

    fun createPlaylist(name: String, initialTracks: List<Track> = emptyList(), onCreated: ((String) -> Unit)? = null) {
        val clean = name.trim().ifEmpty { "Playlist" }
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val entity = PlaylistEntity(id = id, name = clean, createdAtMs = now, updatedAtMs = now)
        val items = initialTracks.mapIndexed { idx, t ->
            PlaylistItemEntity(
                playlistId = id,
                position = idx,
                trackId = t.id,
                fallbackTitle = "${t.artist} - ${t.title}",
                fallbackPath = t.fileName
            )
        }
        scope.launch {
            dao.upsertPlaylist(entity)
            if (items.isNotEmpty()) dao.upsertItems(items)
            reload()
            onCreated?.invoke(id)
        }
    }

    fun renamePlaylist(playlistId: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        val existing = _playlists.value.firstOrNull { it.id == playlistId } ?: return
        val updated = existing.copy(name = clean, updatedAtMs = System.currentTimeMillis())
        scope.launch {
            dao.upsertPlaylist(updated)
            reload()
        }
    }

    fun deletePlaylist(playlistId: String) {
        scope.launch {
            dao.deletePlaylistWithItems(playlistId)
            reload()
        }
    }

    fun addTrack(playlistId: String, track: Track) {
        addTracks(playlistId, listOf(track))
    }

    fun addTracks(playlistId: String, tracksToAdd: List<Track>) {
        if (tracksToAdd.isEmpty()) return
        val existing = _playlists.value.firstOrNull { it.id == playlistId } ?: return
        val curItems = _itemsByPlaylist.value[playlistId].orEmpty()
        val startPos = (curItems.maxOfOrNull { it.position } ?: -1) + 1
        val newItems = tracksToAdd.mapIndexed { offset, track ->
            PlaylistItemEntity(
                playlistId = playlistId,
                position = startPos + offset,
                trackId = track.id,
                fallbackTitle = "${track.artist} - ${track.title}",
                fallbackPath = track.fileName
            )
        }
        scope.launch {
            dao.addItemsAndTouchPlaylist(
                newItems,
                existing.copy(updatedAtMs = System.currentTimeMillis())
            )
            reload()
        }
    }

    fun removeItem(playlistId: String, position: Int) {
        val existing = _playlists.value.firstOrNull { it.id == playlistId } ?: return
        val remaining = _itemsByPlaylist.value[playlistId].orEmpty()
            .filter { it.position != position }
            .mapIndexed { idx, item -> item.copy(position = idx) }
        scope.launch {
            dao.replacePlaylistItems(
                playlistId,
                remaining,
                existing.copy(updatedAtMs = System.currentTimeMillis())
            )
            reload()
        }
    }

    fun moveItem(playlistId: String, fromIndex: Int, toIndex: Int) {
        val existing = _playlists.value.firstOrNull { it.id == playlistId } ?: return
        val list = _itemsByPlaylist.value[playlistId].orEmpty().toMutableList()
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return
        val moved = list.removeAt(fromIndex)
        list.add(toIndex, moved)
        val reindexed = list.mapIndexed { idx, item -> item.copy(position = idx) }
        scope.launch {
            dao.replacePlaylistItems(
                playlistId,
                reindexed,
                existing.copy(updatedAtMs = System.currentTimeMillis())
            )
            reload()
        }
    }
}
