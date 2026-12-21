package dev.shelt33r.pulsedsp

import dev.shelt33r.pulsedsp.library.M3uCodec
import dev.shelt33r.pulsedsp.library.M3uEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class M3uCodecTest {
    @Test
    fun parsesBomRelativeUnicodeAndEmptyLines() {
        val content = "\uFEFF#EXTM3U\r\n\r\n#EXTINF:215,Артист - Песня\r\nМузыка/Альбом/Песня.flac\r\n\r\n#EXTINF:-1,Track 2\n../Other/Track 2.mp3\n\nNoExtInf.wav\n"
        val parsed = M3uCodec.parse(content)
        assertEquals(3, parsed.size)
        assertEquals("Музыка/Альбом/Песня.flac", parsed[0].path)
        assertEquals("Артист - Песня", parsed[0].title)
        assertEquals(215, parsed[0].durationSec)
        assertEquals("../Other/Track 2.mp3", parsed[1].path)
        assertEquals("NoExtInf.wav", parsed[2].path)
        assertEquals(null, parsed[2].title)
    }

    @Test
    fun writesValidM3u8() {
        val out = M3uCodec.write(
            listOf(
                M3uEntry(path = "Rock/Track.mp3", title = "Artist - Track", durationSec = 180),
                M3uEntry(path = "Raw.flac")
            )
        )
        assertEquals("#EXTM3U\n#EXTINF:180,Artist - Track\nRock/Track.mp3\nRaw.flac\n", out)
    }

    @Test
    fun matchesByRelativePathThenFileNameCaseInsensitive() {
        data class Fake(val id: String, val rel: String, val name: String)
        val lib = listOf(
            Fake("1", "AlbumA/song.flac", "song.flac"),
            Fake("2", "AlbumB/song.flac", "song.flac")
        )
        val entries = listOf(
            M3uEntry("C:\\Music\\AlbumB\\SONG.FLAC"),
            M3uEntry("missing.mp3")
        )
        val res = M3uCodec.matchEntries(entries, lib, { it.rel }, { it.name })
        assertEquals(listOf("2"), res.matched.map { it.id })
        assertEquals(1, res.unmatched.size)
    }
}
