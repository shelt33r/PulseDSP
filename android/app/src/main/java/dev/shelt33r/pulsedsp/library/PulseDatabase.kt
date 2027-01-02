package dev.shelt33r.pulsedsp.library

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "tracks")
data class TrackEntity(
    @PrimaryKey val id: String,
    val uriString: String,
    val parentTreeUri: String?,
    val fileName: String,
    val title: String,
    val artist: String,
    val album: String,
    val discNumber: Int,
    val trackNumber: Int,
    val durationSec: Double,
    val formatLabel: String,
    val sampleRateHz: Int,
    val bitrateKbps: Int = 0,
    val fileSize: Long,
    val dateAddedMs: Long,
    val modifiedMs: Long,
    val artworkFileName: String?,
    val lrcUriString: String? = null,
    val isFavorite: Boolean,
    val playCount: Int
) {
    fun toDomain(): Track = Track(
        id = id,
        uriString = uriString,
        parentTreeUri = parentTreeUri,
        fileName = fileName,
        title = title,
        artist = artist,
        album = album,
        discNumber = discNumber,
        trackNumber = trackNumber,
        durationSec = durationSec,
        formatLabel = formatLabel,
        sampleRateHz = sampleRateHz,
        bitrateKbps = bitrateKbps,
        fileSize = fileSize,
        dateAddedMs = dateAddedMs,
        modifiedMs = modifiedMs,
        artworkFileName = artworkFileName,
        lrcUriString = lrcUriString,
        isFavorite = isFavorite,
        playCount = playCount
    )

    companion object {
        fun fromDomain(t: Track): TrackEntity = TrackEntity(
            id = t.id,
            uriString = t.uriString,
            parentTreeUri = t.parentTreeUri,
            fileName = t.fileName,
            title = t.title,
            artist = t.artist,
            album = t.album,
            discNumber = t.discNumber,
            trackNumber = t.trackNumber,
            durationSec = t.durationSec,
            formatLabel = t.formatLabel,
            sampleRateHz = t.sampleRateHz,
            bitrateKbps = t.bitrateKbps,
            fileSize = t.fileSize,
            dateAddedMs = t.dateAddedMs,
            modifiedMs = t.modifiedMs,
            artworkFileName = t.artworkFileName,
            lrcUriString = t.lrcUriString,
            isFavorite = t.isFavorite,
            playCount = t.playCount
        )
    }
}

@Immutable
@Entity(tableName = "music_folders")
data class MusicFolderEntity(
    @PrimaryKey val treeUri: String,
    val displayName: String,
    val addedAtMs: Long
)

@Entity(tableName = "replay_gain")
data class ReplayGainEntity(
    @PrimaryKey val trackId: String,
    val fileSize: Long,
    val modifiedMs: Long,
    val trackLufs: Float? = null,
    val trackPeak: Float? = null,
    val trackGainTagDb: Float? = null,
    val albumGainTagDb: Float? = null,
    val albumKey: String? = null,
    val albumLufs: Float? = null,
    val albumPeak: Float? = null
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey val id: String,
    val name: String,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Entity(
    tableName = "playlist_items",
    primaryKeys = ["playlistId", "position"]
)
data class PlaylistItemEntity(
    val playlistId: String,
    val position: Int,
    val trackId: String,
    val fallbackTitle: String? = null,
    val fallbackPath: String? = null
)

data class TrackLibrarySummary(
    val count: Int,
    val maxModifiedMs: Long?,
    val unparsedCount: Int
)

@Dao
interface TrackDao {
    @Query("SELECT * FROM tracks")
    suspend fun getAll(): List<TrackEntity>

    @Query("SELECT COUNT(*) AS count, MAX(modifiedMs) AS maxModifiedMs, SUM(CASE WHEN modifiedMs < 0 THEN 1 ELSE 0 END) AS unparsedCount FROM tracks")
    suspend fun getLibrarySummary(): TrackLibrarySummary

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(tracks: List<TrackEntity>)

    @Query("DELETE FROM tracks WHERE id NOT IN (:activeIds)")
    suspend fun deleteNotIn(activeIds: List<String>)

    @Query("DELETE FROM tracks WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM tracks")
    suspend fun deleteAll()

    @Query("UPDATE tracks SET isFavorite = :favorite WHERE id = :trackId")
    suspend fun setFavorite(trackId: String, favorite: Boolean)

    @Query("UPDATE tracks SET playCount = playCount + 1 WHERE id = :trackId")
    suspend fun incrementPlayCount(trackId: String)
}

@Dao
interface MusicFolderDao {
    @Query("SELECT * FROM music_folders ORDER BY addedAtMs ASC")
    suspend fun getAll(): List<MusicFolderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(folder: MusicFolderEntity)

    @Query("DELETE FROM music_folders WHERE treeUri = :treeUri")
    suspend fun delete(treeUri: String)
}

@Dao
interface ReplayGainDao {
    @Query("SELECT * FROM replay_gain")
    suspend fun getAll(): List<ReplayGainEntity>

    @Query("SELECT * FROM replay_gain WHERE trackId = :trackId LIMIT 1")
    suspend fun getByTrackId(trackId: String): ReplayGainEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: ReplayGainEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<ReplayGainEntity>)

    @Query("DELETE FROM replay_gain WHERE trackId NOT IN (:activeIds)")
    suspend fun deleteNotIn(activeIds: List<String>)

    @Query("DELETE FROM replay_gain WHERE trackGainTagDb IS NULL AND albumGainTagDb IS NULL")
    suspend fun deleteMeasuredOnly()
}

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY updatedAtMs DESC")
    suspend fun getAllPlaylists(): List<PlaylistEntity>

    @Query("SELECT * FROM playlist_items ORDER BY playlistId ASC, position ASC")
    suspend fun getAllItems(): List<PlaylistItemEntity>

    @Query("SELECT * FROM playlist_items WHERE playlistId = :playlistId ORDER BY position ASC")
    suspend fun getItemsForPlaylist(playlistId: String): List<PlaylistItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylist(playlist: PlaylistEntity)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: String)

    @Query("DELETE FROM playlist_items WHERE playlistId = :playlistId")
    suspend fun deleteItemsForPlaylist(playlistId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertItems(items: List<PlaylistItemEntity>)

    @Transaction
    suspend fun deletePlaylistWithItems(playlistId: String) {
        deleteItemsForPlaylist(playlistId)
        deletePlaylist(playlistId)
    }

    @Transaction
    suspend fun addItemsAndTouchPlaylist(items: List<PlaylistItemEntity>, playlist: PlaylistEntity) {
        if (items.isNotEmpty()) upsertItems(items)
        upsertPlaylist(playlist)
    }

    @Transaction
    suspend fun replacePlaylistItems(
        playlistId: String,
        items: List<PlaylistItemEntity>,
        playlist: PlaylistEntity
    ) {
        deleteItemsForPlaylist(playlistId)
        if (items.isNotEmpty()) upsertItems(items)
        upsertPlaylist(playlist)
    }
}

@Database(
    entities = [
        TrackEntity::class,
        MusicFolderEntity::class,
        ReplayGainEntity::class,
        PlaylistEntity::class,
        PlaylistItemEntity::class
    ],
    version = 5,
    exportSchema = false
)
abstract class PulseDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao
    abstract fun folderDao(): MusicFolderDao
    abstract fun replayGainDao(): ReplayGainDao
    abstract fun playlistDao(): PlaylistDao

    companion object {
        @Volatile
        private var instance: PulseDatabase? = null

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN bitrateKbps INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS replay_gain (
                        trackId TEXT NOT NULL PRIMARY KEY,
                        fileSize INTEGER NOT NULL,
                        modifiedMs INTEGER NOT NULL,
                        trackLufs REAL,
                        trackPeak REAL,
                        trackGainTagDb REAL,
                        albumGainTagDb REAL,
                        albumKey TEXT,
                        albumLufs REAL,
                        albumPeak REAL
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS playlists (
                        id TEXT NOT NULL PRIMARY KEY,
                        name TEXT NOT NULL,
                        createdAtMs INTEGER NOT NULL,
                        updatedAtMs INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS playlist_items (
                        playlistId TEXT NOT NULL,
                        position INTEGER NOT NULL,
                        trackId TEXT NOT NULL,
                        fallbackTitle TEXT,
                        fallbackPath TEXT,
                        PRIMARY KEY (playlistId, position)
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): PulseDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    PulseDatabase::class.java,
                    "pulsedsp_library.db"
                )
                    .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                    .build()
                    .also { instance = it }
            }
    }
}
