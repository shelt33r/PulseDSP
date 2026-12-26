package dev.shelt33r.pulsedsp

import dev.shelt33r.pulsedsp.library.LibraryManager
import dev.shelt33r.pulsedsp.library.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumGroupingTest {

    private fun fakeTrack(
        id: String,
        title: String,
        album: String,
        artist: String = "Artist",
        discNumber: Int = 1,
        trackNumber: Int = 0,
        fileName: String = "$id.flac",
        artworkFileName: String? = null
    ) = Track(
        id = id,
        uriString = "content://media/$id",
        parentTreeUri = null,
        fileName = fileName,
        title = title,
        artist = artist,
        album = album,
        discNumber = discNumber,
        trackNumber = trackNumber,
        durationSec = 180.0,
        formatLabel = "FLAC",
        sampleRateHz = 44100,
        bitrateKbps = 900,
        fileSize = 20_000_000L,
        dateAddedMs = 1_700_000_000_000L,
        modifiedMs = 1_700_000_000_000L,
        artworkFileName = artworkFileName
    )

    @Test
    fun excludesIgnoredFolderAndPlaceholderAlbumNamesCaseInsensitive() {
        val ignored = listOf(
            "Telegram", "telegram audio", "TELEGRAM FILES",
            "Download", "Downloads", "WhatsApp", "WhatsApp Audio",
            "Music", "Recordings", "Voice Recorder", "PulseDSP",
            "Неизвестный альбом", "Unknown Album", "<unknown>", "", "   "
        )
        for (name in ignored) {
            assertNull("Expected '$name' to be ignored", LibraryManager.validAlbumName(name))
        }

        // Even when multiple tracks share an ignored folder/album name, no AlbumGroup is created
        val tracks = ignored.flatMapIndexed { idx, name ->
            listOf(
                fakeTrack("a$idx", "Track A $idx", album = name),
                fakeTrack("b$idx", "Track B $idx", album = name)
            )
        }
        assertTrue(LibraryManager.buildAlbumGroups(tracks).isEmpty())
    }

    @Test
    fun excludesSinglesWithOnlyOneTrack() {
        val tracks = listOf(
            fakeTrack("1", "Solo Song", album = "Single Release 1"),
            fakeTrack("2", "Another Solo", album = "Single Release 2")
        )
        assertTrue(LibraryManager.buildAlbumGroups(tracks).isEmpty())
    }

    @Test
    fun groupsCaseInsensitivelyAndSortsByDiscTrackNaturalTitleAndCover() {
        val tracks = listOf(
            fakeTrack("d2t1", "Track 1", album = "dark side", artist = "Pink Floyd", discNumber = 2, trackNumber = 1),
            fakeTrack("d1t0b", "Song 10", album = "Dark Side", artist = LibraryManager.UNKNOWN_ARTIST, discNumber = 1, trackNumber = 0),
            fakeTrack("d1t0a", "Song 2", album = "DARK SIDE", artist = "Pink Floyd", discNumber = 1, trackNumber = 0),
            fakeTrack("d1t2", "Time", album = "Dark Side", artist = "Pink Floyd", discNumber = 1, trackNumber = 2, artworkFileName = "cover.jpg"),
            fakeTrack("d1t1", "Speak to Me", album = "Dark Side", artist = "Guest", discNumber = 1, trackNumber = 1),
            fakeTrack("single", "Lonely", album = "Only One Track")
        )

        val groups = LibraryManager.buildAlbumGroups(tracks)
        assertEquals(1, groups.size)
        val group = groups[0]
        assertEquals("dark side", group.id)
        assertEquals(listOf("d1t1", "d1t2", "d1t0a", "d1t0b", "d2t1"), group.tracks.map { it.id })
        assertEquals("cover.jpg", group.coverTrack?.artworkFileName)
        assertEquals("Pink Floyd, Guest", group.artistDisplay)
    }

    @Test
    fun ordersMultipleAlbumsNaturallyByTitle() {
        val tracks = listOf(
            fakeTrack("1", "A", album = "Volume 10", trackNumber = 1),
            fakeTrack("2", "B", album = "Volume 10", trackNumber = 2),
            fakeTrack("3", "A", album = "Volume 2", trackNumber = 1),
            fakeTrack("4", "B", album = "Volume 2", trackNumber = 2)
        )
        val groups = LibraryManager.buildAlbumGroups(tracks)
        assertEquals(listOf("Volume 2", "Volume 10"), groups.map { it.title })
    }

    @Test
    fun fallsBackToFirstTrackForCoverAndNullArtistWhenAllUnknown() {
        val tracks = listOf(
            fakeTrack("1", "First", album = "Mystery LP", artist = "Unknown Artist", trackNumber = 1),
            fakeTrack("2", "Second", album = "Mystery LP", artist = "Неизвестный исполнитель", trackNumber = 2)
        )
        val group = LibraryManager.buildAlbumGroups(tracks).single()
        assertEquals("1", group.coverTrack?.id)
        assertNull(group.artistDisplay)
    }
}
