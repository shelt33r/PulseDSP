package dev.shelt33r.pulsedsp

import dev.shelt33r.pulsedsp.library.EmbeddedTagReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class EmbeddedTagReaderTest {

    private fun writeSynchsafe(value: Int): ByteArray = byteArrayOf(
        ((value ushr 21) and 0x7F).toByte(),
        ((value ushr 14) and 0x7F).toByte(),
        ((value ushr 7) and 0x7F).toByte(),
        (value and 0x7F).toByte()
    )

    private fun writeBigEndianInt(value: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(value).array()

    private fun writeLittleEndianInt(value: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

    private fun buildId3Frame(id: String, payload: ByteArray, majorVersion: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(id.toByteArray(Charsets.US_ASCII))
        if (majorVersion == 4) {
            out.write(writeSynchsafe(payload.size))
        } else {
            out.write(writeBigEndianInt(payload.size))
        }
        out.write(byteArrayOf(0, 0)) // flags
        out.write(payload)
        return out.toByteArray()
    }

    private fun buildId3Tag(
        majorVersion: Int,
        frames: List<ByteArray>,
        includeExtendedHeader: Boolean = false
    ): ByteArray {
        val body = ByteArrayOutputStream()
        if (includeExtendedHeader) {
            if (majorVersion == 4) {
                // ID3v2.4 extended header size includes the 4 size bytes
                body.write(writeSynchsafe(6))
                body.write(byteArrayOf(0x01, 0x00))
            } else {
                // ID3v2.3 extended header size excludes the 4 size bytes
                body.write(writeBigEndianInt(6))
                body.write(ByteArray(6))
            }
        }
        frames.forEach { body.write(it) }
        val bodyBytes = body.toByteArray()

        val tag = ByteArrayOutputStream()
        tag.write("ID3".toByteArray(Charsets.US_ASCII))
        tag.write(byteArrayOf(majorVersion.toByte(), 0))
        tag.write(if (includeExtendedHeader) 0x40 else 0x00)
        tag.write(writeSynchsafe(bodyBytes.size))
        tag.write(bodyBytes)
        return tag.toByteArray()
    }

    private fun buildTxxxPayload(desc: String, value: String, encByte: Int): ByteArray {
        val charset = when (encByte) {
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> Charsets.ISO_8859_1
        }
        val out = ByteArrayOutputStream()
        out.write(encByte)
        out.write(desc.toByteArray(charset))
        if (encByte == 1 || encByte == 2) {
            out.write(byteArrayOf(0, 0))
        } else {
            out.write(0)
        }
        out.write(value.toByteArray(charset))
        return out.toByteArray()
    }

    private fun buildUsltPayload(text: String, encByte: Int): ByteArray {
        val charset = when (encByte) {
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> Charsets.ISO_8859_1
        }
        val out = ByteArrayOutputStream()
        out.write(encByte)
        out.write("eng".toByteArray(Charsets.US_ASCII))
        if (encByte == 1 || encByte == 2) {
            out.write(byteArrayOf(0, 0)) // empty content descriptor terminator
        } else {
            out.write(0)
        }
        out.write(text.toByteArray(charset))
        return out.toByteArray()
    }

    private fun buildFlacBlockHeader(blockType: Int, length: Int, isLast: Boolean): ByteArray {
        val first = (if (isLast) 0x80 else 0x00) or (blockType and 0x7F)
        return byteArrayOf(
            first.toByte(),
            ((length ushr 16) and 0xFF).toByte(),
            ((length ushr 8) and 0xFF).toByte(),
            (length and 0xFF).toByte()
        )
    }

    private fun buildFlacStream(comments: List<String>, pictureSizeBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("fLaC".toByteArray(Charsets.US_ASCII))

        // STREAMINFO (type 0, 34 bytes)
        out.write(buildFlacBlockHeader(0, 34, isLast = false))
        out.write(ByteArray(34))

        // Optional large METADATA_BLOCK_PICTURE (type 6)
        if (pictureSizeBytes > 0) {
            out.write(buildFlacBlockHeader(6, pictureSizeBytes, isLast = false))
            out.write(ByteArray(pictureSizeBytes))
        }

        // VORBIS_COMMENT (type 4)
        val vorbis = ByteArrayOutputStream()
        val vendor = "PulseDSPTest".toByteArray(Charsets.UTF_8)
        vorbis.write(writeLittleEndianInt(vendor.size))
        vorbis.write(vendor)
        vorbis.write(writeLittleEndianInt(comments.size))
        for (c in comments) {
            val cb = c.toByteArray(Charsets.UTF_8)
            vorbis.write(writeLittleEndianInt(cb.size))
            vorbis.write(cb)
        }
        val vorbisBytes = vorbis.toByteArray()
        out.write(buildFlacBlockHeader(4, vorbisBytes.size, isLast = true))
        out.write(vorbisBytes)

        return out.toByteArray()
    }

    @Test
    fun id3v24ReadsReplayGainAfterLargeApicAndExtendedHeader() {
        val hugeCover = ByteArray(600 * 1024) { 0x5A } // > 512 KB
        val frames = listOf(
            buildId3Frame("APIC", hugeCover, majorVersion = 4),
            buildId3Frame("TXXX", buildTxxxPayload("REPLAYGAIN_TRACK_GAIN", "-6.45 dB", encByte = 3), majorVersion = 4),
            buildId3Frame("TXXX", buildTxxxPayload("REPLAYGAIN_TRACK_PEAK", "0.9876", encByte = 0), majorVersion = 4),
            buildId3Frame("TXXX", buildTxxxPayload("REPLAYGAIN_ALBUM_GAIN", "-4.10 dB", encByte = 1), majorVersion = 4),
            buildId3Frame("TXXX", buildTxxxPayload("REPLAYGAIN_ALBUM_PEAK", "1.0000", encByte = 3), majorVersion = 4)
        )
        val bytes = buildId3Tag(majorVersion = 4, frames = frames, includeExtendedHeader = true)
        val tags = EmbeddedTagReader.readId3v2ReplayGain(ByteArrayInputStream(bytes))
        assertTrue(tags.hasAnyGain)
        assertEquals(-6.45f, tags.trackGainDb!!, 0.001f)
        assertEquals(0.9876f, tags.trackPeak!!, 0.0001f)
        assertEquals(-4.10f, tags.albumGainDb!!, 0.001f)
        assertEquals(1.0f, tags.albumPeak!!, 0.0001f)
    }

    @Test
    fun id3v23ReadsUsltCyrillicLyricsAfterLargeApic() {
        val hugeCover = ByteArray(600 * 1024) { 0x11 }
        val expectedLyrics = "[00:01.00] Привет, мир!\n[00:05.50] Вторая строка"
        val frames = listOf(
            buildId3Frame("APIC", hugeCover, majorVersion = 3),
            buildId3Frame("USLT", buildUsltPayload(expectedLyrics, encByte = 3), majorVersion = 3)
        )
        val bytes = buildId3Tag(majorVersion = 3, frames = frames, includeExtendedHeader = true)
        val lyrics = EmbeddedTagReader.readId3v2Uslt(ByteArrayInputStream(bytes))
        assertEquals(expectedLyrics, lyrics)
    }

    @Test
    fun id3v24ReadsTxxxLyricsUtf16Fallback() {
        val expectedLyrics = "Line one\nLine two"
        val frames = listOf(
            buildId3Frame("TXXX", buildTxxxPayload("LYRICS", expectedLyrics, encByte = 1), majorVersion = 4)
        )
        val bytes = buildId3Tag(majorVersion = 4, frames = frames)
        val lyrics = EmbeddedTagReader.readId3v2Uslt(ByteArrayInputStream(bytes))
        assertEquals(expectedLyrics, lyrics)
    }

    @Test
    fun flacReadsVorbisTagsAndLyricsAfterLargePicture() {
        val stream = buildFlacStream(
            comments = listOf(
                "TRACKNUMBER=03/12",
                "DISCNUMBER=2/2",
                "LYRICS=[00:00.50] Русский текст"
            ),
            pictureSizeBytes = 300 * 1024 // > 128 KB
        )
        val tags = EmbeddedTagReader.readFlacVorbisTags(ByteArrayInputStream(stream))
        assertEquals(3, tags.trackNumber)
        assertEquals(2, tags.discNumber)
        assertEquals("[00:00.50] Русский текст", tags.lyrics)
    }

    @Test
    fun flacReadsReplayGainAndR128AfterLargePicture() {
        val stream = buildFlacStream(
            comments = listOf(
                "R128_TRACK_GAIN=-512", // -512/256 + 5.0 = +3.0 dB
                "REPLAYGAIN_ALBUM_GAIN=-3.25 dB",
                "REPLAYGAIN_TRACK_PEAK=0.95"
            ),
            pictureSizeBytes = 300 * 1024
        )
        val rg = EmbeddedTagReader.readFlacReplayGain(ByteArrayInputStream(stream))
        assertTrue(rg.hasAnyGain)
        assertEquals(3.0f, rg.trackGainDb!!, 0.01f)
        assertEquals(-3.25f, rg.albumGainDb!!, 0.01f)
        assertEquals(0.95f, rg.trackPeak!!, 0.001f)
    }

    @Test
    fun handlesMalformedAndTruncatedStreamsSafely() {
        assertNull(EmbeddedTagReader.readId3v2Uslt(ByteArrayInputStream(byteArrayOf())))
        assertNull(EmbeddedTagReader.readId3v2Uslt(ByteArrayInputStream("NOT_ID3_DATA".toByteArray())))
        val emptyRg = EmbeddedTagReader.readFlacReplayGain(ByteArrayInputStream("fLaC\u0000\u0000".toByteArray()))
        assertNull(emptyRg.trackGainDb)
        assertNull(emptyRg.albumGainDb)
        val emptyVorbis = EmbeddedTagReader.readFlacVorbisTags(ByteArrayInputStream(ByteArray(0)))
        assertEquals(0, emptyVorbis.trackNumber)
        assertNull(emptyVorbis.lyrics)
    }
}
