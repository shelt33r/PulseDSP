package dev.shelt33r.pulsedsp.library

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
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

@Entity(tableName = "music_folders")
data class MusicFolderEntity(
    @PrimaryKey val treeUri: String,
    val displayName: String,
    val addedAtMs: Long
)

@Dao
interface TrackDao {
    @Query("SELECT * FROM tracks")
    suspend fun getAll(): List<TrackEntity>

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

@Database(
    entities = [TrackEntity::class, MusicFolderEntity::class],
    version = 3,
    exportSchema = false
)
abstract class PulseDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao
    abstract fun folderDao(): MusicFolderDao

    companion object {
        @Volatile
        private var instance: PulseDatabase? = null

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN bitrateKbps INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getInstance(context: Context): PulseDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    PulseDatabase::class.java,
                    "pulsedsp_library.db"
                )
                    .addMigrations(MIGRATION_2_3)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
    }
}
