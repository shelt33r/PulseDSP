package dev.shelt33r.pulsedsp

import dev.shelt33r.pulsedsp.library.M3uCodec
import dev.shelt33r.pulsedsp.library.M3uEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
    fun ignoresCommentsAndParsesFloatExtInfDuration() {
        val content = """
            #EXTM3U
            #EXT-X-VERSION:3
            # Some comment line
            #EXTINF:183.75,Кино - Группа крови
            ./Русский Рок/01 Группа крови.flac
            #EXTINF:90
            Instrumental.wav
        """.trimIndent()
        val parsed = M3uCodec.parse(content)
        assertEquals(2, parsed.size)
        assertEquals(183, parsed[0].durationSec)
        assertEquals("Кино - Группа крови", parsed[0].title)
        assertEquals("./Русский Рок/01 Группа крови.flac", parsed[0].path)
        assertEquals(90, parsed[1].durationSec)
        assertEquals(null, parsed[1].title)
    }

    @Test
    fun writesAndRoundTripsValidM3u8WithCyrillic() {
        val original = listOf(
            M3uEntry(path = "Рок/Альбом/Трек.flac", title = "Артист - Трек", durationSec = 240),
            M3uEntry(path = "Raw.wav")
        )
        val out = M3uCodec.write(original)
        assertEquals("#EXTM3U\n#EXTINF:240,Артист - Трек\nРок/Альбом/Трек.flac\nRaw.wav\n", out)
        val reparsed = M3uCodec.parse(out)
        assertEquals(original, reparsed)
    }

    @Test
    fun matchesByRelativePathWindowsUnixAndFilenameCaseInsensitive() {
        data class Fake(val id: String, val rel: String, val name: String)
        val lib = listOf(
            Fake("1", "AlbumA/song.flac", "song.flac"),
            Fake("2", "AlbumB/song.flac", "song.flac"),
            Fake("3", "Музыка/Джаз/Трек 1.mp3", "Трек 1.mp3")
        )
        val entries = listOf(
            M3uEntry("C:\\Music\\AlbumB\\SONG.FLAC"),
            M3uEntry("/storage/emulated/0/Music/Музыка/Джаз/трек 1.mp3"),
            M3uEntry("other/dir/song.flac"), // filename fallback
            M3uEntry("missing.mp3")
        )
        val res = M3uCodec.matchEntries(entries, lib, { it.rel }, { it.name })
        assertEquals(listOf("2", "3", "1"), res.matched.map { it.id })
        assertEquals(1, res.unmatched.size)
        assertEquals("missing.mp3", res.unmatched[0].path)
    }

    @Test
    fun handlesEmptyAndBomOnlyContent() {
        assertTrue(M3uCodec.parse("").isEmpty())
        assertTrue(M3uCodec.parse("\uFEFF\r\n   \n#EXTM3U\n").isEmpty())
    }
}
