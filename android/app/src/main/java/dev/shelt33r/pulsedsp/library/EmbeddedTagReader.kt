package dev.shelt33r.pulsedsp.library

import android.content.Context
import android.net.Uri
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

object EmbeddedTagReader {

    data class FlacVorbisTags(
        val trackNumber: Int = 0,
        val discNumber: Int = 0,
        val lyrics: String? = null
    )

    data class ReplayGainTags(
        val trackGainDb: Float? = null,
        val albumGainDb: Float? = null,
        val trackPeak: Float? = null,
        val albumPeak: Float? = null
    ) {
        val hasAnyGain: Boolean
            get() = trackGainDb != null || albumGainDb != null
    }

    private fun parseGainDbValue(raw: String): Float? {
        val cleaned = raw.trim().lowercase().removeSuffix("db").trim()
        return cleaned.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(-24f, 24f)
    }

    private fun parsePeakValue(raw: String): Float? =
        raw.trim().toFloatOrNull()?.takeIf { it.isFinite() && it >= 0f }?.coerceIn(0f, 4f)

    fun readReplayGainTags(context: Context, uri: Uri, extension: String): ReplayGainTags {
        return when {
            extension.equals("flac", ignoreCase = true) -> readFlacReplayGain(context, uri)
            extension.equals("mp3", ignoreCase = true) -> readId3v2ReplayGain(context, uri)
            else -> ReplayGainTags()
        }
    }

    private fun readFlacReplayGain(context: Context, uri: Uri): ReplayGainTags {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                readFlacReplayGain(input)
            } ?: ReplayGainTags()
        } catch (_: Throwable) {
            ReplayGainTags()
        }
    }

    fun readFlacReplayGain(input: InputStream): ReplayGainTags {
        return try {
            val magic = ByteArray(4)
            if (!readFully(input, magic)) return ReplayGainTags()
            if (magic[0] != 'f'.code.toByte() || magic[1] != 'L'.code.toByte() ||
                magic[2] != 'a'.code.toByte() || magic[3] != 'C'.code.toByte()
            ) {
                return ReplayGainTags()
            }
            var trackGain: Float? = null
            var albumGain: Float? = null
            var trackPeak: Float? = null
            var albumPeak: Float? = null
            val blockHeader = ByteArray(4)

            // Stream through metadata blocks so large METADATA_BLOCK_PICTURE (>128 KB) never hides VORBIS_COMMENT
            while (readFully(input, blockHeader)) {
                val b0 = blockHeader[0].toInt() and 0xFF
                val isLast = (b0 and 0x80) != 0
                val blockType = b0 and 0x7F
                val blockLen = ((blockHeader[1].toInt() and 0xFF) shl 16) or
                    ((blockHeader[2].toInt() and 0xFF) shl 8) or
                    (blockHeader[3].toInt() and 0xFF)

                if (blockType == 4 && blockLen in 4..(2 * 1024 * 1024)) {
                    val data = ByteArray(blockLen)
                    if (!readFully(input, data)) break
                    var pos = 0
                    val end = blockLen
                    if (pos + 4 <= end) {
                        val vendorLen = ByteBuffer.wrap(data, pos, 4).order(ByteOrder.LITTLE_ENDIAN).int
                        if (vendorLen < 0 || vendorLen > end - pos - 4) break
                        pos += 4 + vendorLen
                    }
                    if (pos + 4 <= end) {
                        val commentCount = ByteBuffer.wrap(data, pos, 4).order(ByteOrder.LITTLE_ENDIAN).int
                        pos += 4
                        for (i in 0 until commentCount.coerceIn(0, 512)) {
                            if (pos + 4 > end) break
                            val len = ByteBuffer.wrap(data, pos, 4).order(ByteOrder.LITTLE_ENDIAN).int
                            pos += 4
                            if (len < 0 || pos + len > end) break
                            val comment = String(data, pos, len, Charsets.UTF_8)
                            pos += len
                            val eq = comment.indexOf('=')
                            if (eq > 0) {
                                val key = comment.substring(0, eq).trim().uppercase()
                                val value = comment.substring(eq + 1)
                                when (key) {
                                    "REPLAYGAIN_TRACK_GAIN" -> trackGain = parseGainDbValue(value)
                                    "REPLAYGAIN_ALBUM_GAIN" -> albumGain = parseGainDbValue(value)
                                    "REPLAYGAIN_TRACK_PEAK" -> trackPeak = parsePeakValue(value)
                                    "REPLAYGAIN_ALBUM_PEAK" -> albumPeak = parsePeakValue(value)
                                    "R128_TRACK_GAIN" -> {
                                        // Q7.8 dB relative to -23 LUFS -> shift +5 dB for -18 LUFS target
                                        value.trim().toIntOrNull()?.let { q ->
                                            if (trackGain == null) trackGain = (q / 256.0f + 5.0f).coerceIn(-24f, 24f)
                                        }
                                    }
                                    "R128_ALBUM_GAIN" -> {
                                        value.trim().toIntOrNull()?.let { q ->
                                            if (albumGain == null) albumGain = (q / 256.0f + 5.0f).coerceIn(-24f, 24f)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    break
                } else {
                    if (!skipFully(input, blockLen.toLong())) break
                }
                if (isLast) break
            }
            ReplayGainTags(trackGain, albumGain, trackPeak, albumPeak)
        } catch (_: Throwable) {
            ReplayGainTags()
        }
    }

    private fun readId3v2ReplayGain(context: Context, uri: Uri): ReplayGainTags {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                readId3v2ReplayGain(input)
            } ?: ReplayGainTags()
        } catch (_: Throwable) {
            ReplayGainTags()
        }
    }

    fun readId3v2ReplayGain(input: InputStream): ReplayGainTags {
        return try {
            val header = ByteArray(10)
            if (!readFully(input, header)) return ReplayGainTags()
            if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) {
                return ReplayGainTags()
            }
            val majorVersion = header[3].toInt() and 0xFF
            if (majorVersion < 3 || majorVersion > 4) return ReplayGainTags()
            val tagSize = ((header[6].toInt() and 0x7F) shl 21) or
                ((header[7].toInt() and 0x7F) shl 14) or
                ((header[8].toInt() and 0x7F) shl 7) or
                (header[9].toInt() and 0x7F)
            val flags = header[5].toInt() and 0xFF
            var remaining = tagSize.toLong()

            // Skip ID3v2 extended header if present
            if ((flags and 0x40) != 0 && remaining >= 4L) {
                val extHdr = ByteArray(4)
                if (!readFully(input, extHdr)) return ReplayGainTags()
                val extSize = if (majorVersion == 4) {
                    ((extHdr[0].toInt() and 0x7F) shl 21) or
                        ((extHdr[1].toInt() and 0x7F) shl 14) or
                        ((extHdr[2].toInt() and 0x7F) shl 7) or
                        (extHdr[3].toInt() and 0x7F)
                } else {
                    ByteBuffer.wrap(extHdr).order(ByteOrder.BIG_ENDIAN).int
                }
                val toSkip = if (majorVersion == 4) (extSize - 4).coerceAtLeast(0) else extSize.coerceAtLeast(0)
                remaining -= 4L
                if (!skipFully(input, toSkip.toLong())) return ReplayGainTags()
                remaining -= toSkip.toLong()
            }

            var trackGain: Float? = null
            var albumGain: Float? = null
            var trackPeak: Float? = null
            var albumPeak: Float? = null

            // Stream frames so large APIC cover art (>512 KB) never hides TXXX ReplayGain frames
            val frameHdr = ByteArray(10)
            while (remaining >= 10L && readFully(input, frameHdr)) {
                remaining -= 10L
                val frameId = String(frameHdr, 0, 4, Charsets.US_ASCII)
                if (frameId.all { it == '\u0000' }) break
                val frameSize = if (majorVersion == 4) {
                    ((frameHdr[4].toInt() and 0x7F) shl 21) or
                        ((frameHdr[5].toInt() and 0x7F) shl 14) or
                        ((frameHdr[6].toInt() and 0x7F) shl 7) or
                        (frameHdr[7].toInt() and 0x7F)
                } else {
                    ByteBuffer.wrap(frameHdr, 4, 4).order(ByteOrder.BIG_ENDIAN).int
                }
                if (frameSize <= 0 || frameSize.toLong() > remaining) break
                remaining -= frameSize.toLong()

                if (frameId == "TXXX" && frameSize > 2 && frameSize <= 1024 * 1024) {
                    val payload = ByteArray(frameSize)
                    if (!readFully(input, payload)) break
                    val encByte = payload[0].toInt() and 0xFF
                    val charset: Charset = when (encByte) {
                        1 -> Charsets.UTF_16
                        2 -> Charsets.UTF_16BE
                        3 -> Charsets.UTF_8
                        else -> Charsets.ISO_8859_1
                    }
                    var sepStart = 1
                    var sepEnd = sepStart
                    if (encByte == 1 || encByte == 2) {
                        while (sepStart + 1 < frameSize) {
                            if (payload[sepStart].toInt() == 0 && payload[sepStart + 1].toInt() == 0) {
                                sepEnd = sepStart + 2
                                break
                            }
                            sepStart += 2
                        }
                    } else {
                        while (sepStart < frameSize) {
                            if (payload[sepStart].toInt() == 0) {
                                sepEnd = sepStart + 1
                                break
                            }
                            sepStart++
                        }
                    }
                    if (sepEnd > sepStart && sepEnd < frameSize) {
                        val desc = String(payload, 1, sepStart - 1, charset).trim('\uFEFF', '\u0000', ' ').uppercase()
                        val value = String(payload, sepEnd, frameSize - sepEnd, charset).trim('\uFEFF', '\u0000', ' ')
                        when (desc) {
                            "REPLAYGAIN_TRACK_GAIN" -> trackGain = parseGainDbValue(value)
                            "REPLAYGAIN_ALBUM_GAIN" -> albumGain = parseGainDbValue(value)
                            "REPLAYGAIN_TRACK_PEAK" -> trackPeak = parsePeakValue(value)
                            "REPLAYGAIN_ALBUM_PEAK" -> albumPeak = parsePeakValue(value)
                        }
                    }
                } else {
                    if (!skipFully(input, frameSize.toLong())) break
                }
            }
            ReplayGainTags(trackGain, albumGain, trackPeak, albumPeak)
        } catch (_: Throwable) {
            ReplayGainTags()
        }
    }

    private fun readFully(input: InputStream, buf: ByteArray, length: Int = buf.size): Boolean {
        var offset = 0
        while (offset < length) {
            val r = input.read(buf, offset, length - offset)
            if (r <= 0) return false
            offset += r
        }
        return true
    }

    private fun skipFully(input: InputStream, bytes: Long): Boolean {
        var remaining = bytes
        val scratch = ByteArray(8192)
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val toRead = remaining.coerceAtMost(scratch.size.toLong()).toInt()
                val r = input.read(scratch, 0, toRead)
                if (r <= 0) return false
                remaining -= r.toLong()
            }
        }
        return true
    }

    fun readFlacVorbisTags(context: Context, uri: Uri): FlacVorbisTags {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                readFlacVorbisTags(input)
            } ?: FlacVorbisTags()
        } catch (_: Throwable) {
            FlacVorbisTags()
        }
    }

    fun readFlacVorbisTags(input: InputStream): FlacVorbisTags {
        return try {
            val magic = ByteArray(4)
            if (!readFully(input, magic)) return FlacVorbisTags()
            if (magic[0] != 'f'.code.toByte() || magic[1] != 'L'.code.toByte() ||
                magic[2] != 'a'.code.toByte() || magic[3] != 'C'.code.toByte()
            ) {
                return FlacVorbisTags()
            }

            var track = 0
            var disc = 0
            var lyrics: String? = null
            val blockHeader = ByteArray(4)

            // Stream through metadata blocks so large METADATA_BLOCK_PICTURE (>128 KB) never hides VORBIS_COMMENT
            while (readFully(input, blockHeader)) {
                val b0 = blockHeader[0].toInt() and 0xFF
                val isLast = (b0 and 0x80) != 0
                val blockType = b0 and 0x7F
                val blockLen = ((blockHeader[1].toInt() and 0xFF) shl 16) or
                    ((blockHeader[2].toInt() and 0xFF) shl 8) or
                    (blockHeader[3].toInt() and 0xFF)

                if (blockType == 4 && blockLen in 4..(2 * 1024 * 1024)) { // VORBIS_COMMENT
                    val data = ByteArray(blockLen)
                    if (!readFully(input, data)) break
                    var pos = 0
                    val end = blockLen
                    if (pos + 4 <= end) {
                        val vendorLen = ByteBuffer.wrap(data, pos, 4)
                            .order(ByteOrder.LITTLE_ENDIAN).int
                        if (vendorLen < 0 || vendorLen > end - pos - 4) break
                        pos += 4 + vendorLen
                    }
                    if (pos + 4 <= end) {
                        val commentCount = ByteBuffer.wrap(data, pos, 4)
                            .order(ByteOrder.LITTLE_ENDIAN).int
                        pos += 4
                        for (i in 0 until commentCount.coerceIn(0, 512)) {
                            if (pos + 4 > end) break
                            val len = ByteBuffer.wrap(data, pos, 4)
                                .order(ByteOrder.LITTLE_ENDIAN).int
                            pos += 4
                            if (len < 0 || pos + len > end) break
                            val comment = String(data, pos, len, Charsets.UTF_8)
                            pos += len

                            val eq = comment.indexOf('=')
                            if (eq > 0) {
                                val key = comment.substring(0, eq).trim().uppercase()
                                val value = comment.substring(eq + 1)
                                when (key) {
                                    "TRACKNUMBER" -> {
                                        val n = value.substringBefore('/').filter { it.isDigit() }.toIntOrNull()
                                        if (n != null && n > 0) track = n
                                    }
                                    "DISCNUMBER" -> {
                                        val n = value.substringBefore('/').filter { it.isDigit() }.toIntOrNull()
                                        if (n != null && n > 0) disc = n
                                    }
                                    "LYRICS", "UNSYNCEDLYRICS", "UNSYNCED LYRICS", "SYNCEDLYRICS" -> {
                                        if (value.isNotBlank()) lyrics = value.trim()
                                    }
                                }
                            }
                        }
                    }
                    break
                } else {
                    if (!skipFully(input, blockLen.toLong())) break
                }
                if (isLast) break
            }

            FlacVorbisTags(track, disc, lyrics)
        } catch (_: Throwable) {
            FlacVorbisTags()
        }
    }

    fun readEmbeddedLyrics(context: Context, uri: Uri, extension: String): String? {
        if (extension.equals("flac", ignoreCase = true)) {
            return readFlacVorbisTags(context, uri).lyrics
        }
        if (extension.equals("mp3", ignoreCase = true)) {
            return readId3v2Uslt(context, uri)
        }
        if (extension.equals("m4a", ignoreCase = true) || extension.equals("mp4", ignoreCase = true) || extension.equals("aac", ignoreCase = true)) {
            return readMp4LyricsAtom(context, uri)
        }
        return null
    }

    private fun readMp4LyricsAtom(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                readMp4LyricsAtom(input)
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun readMp4LyricsAtom(input: InputStream): String? {
        return try {
            val chunk = ByteArray(64 * 1024)
            val overlap = 32
            var carry = 0
            while (true) {
                val read = input.read(chunk, carry, chunk.size - carry)
                if (read <= 0) break
                val total = carry + read
                if (total > 24) {
                    // Search for ©lyr (0xA9 'l' 'y' 'r') atom followed by 'data' sub-atom
                    for (i in 0 until total - 24) {
                        if (chunk[i] == 0xA9.toByte() &&
                            chunk[i + 1] == 'l'.code.toByte() &&
                            chunk[i + 2] == 'y'.code.toByte() &&
                            chunk[i + 3] == 'r'.code.toByte()
                        ) {
                            val dataIdx = i + 8
                            if (dataIdx + 12 < total &&
                                chunk[dataIdx] == 'd'.code.toByte() &&
                                chunk[dataIdx + 1] == 'a'.code.toByte() &&
                                chunk[dataIdx + 2] == 't'.code.toByte() &&
                                chunk[dataIdx + 3] == 'a'.code.toByte()
                            ) {
                                val dataSize = ByteBuffer.wrap(chunk, i + 4, 4).order(ByteOrder.BIG_ENDIAN).int
                                if (dataSize >= 16) {
                                    val textStart = dataIdx + 12
                                    val textLen = (dataSize - 16).coerceIn(0, total - textStart)
                                    if (textLen > 0) {
                                        val text = String(chunk, textStart, textLen, Charsets.UTF_8).trim()
                                        if (text.isNotEmpty()) return text
                                    }
                                }
                            }
                        }
                    }
                }
                carry = minOf(overlap, total)
                System.arraycopy(chunk, total - carry, chunk, 0, carry)
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun readId3v2Uslt(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                readId3v2Uslt(input)
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun readId3v2Uslt(input: InputStream): String? {
        return try {
            val header = ByteArray(10)
            if (!readFully(input, header)) return null
            if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) {
                return null
            }
            val majorVersion = header[3].toInt() and 0xFF
            if (majorVersion < 3 || majorVersion > 4) return null

            val tagSize = ((header[6].toInt() and 0x7F) shl 21) or
                ((header[7].toInt() and 0x7F) shl 14) or
                ((header[8].toInt() and 0x7F) shl 7) or
                (header[9].toInt() and 0x7F)
            val flags = header[5].toInt() and 0xFF
            var remaining = tagSize.toLong()

            // Skip ID3v2 extended header if present
            if ((flags and 0x40) != 0 && remaining >= 4L) {
                val extHdr = ByteArray(4)
                if (!readFully(input, extHdr)) return null
                val extSize = if (majorVersion == 4) {
                    ((extHdr[0].toInt() and 0x7F) shl 21) or
                        ((extHdr[1].toInt() and 0x7F) shl 14) or
                        ((extHdr[2].toInt() and 0x7F) shl 7) or
                        (extHdr[3].toInt() and 0x7F)
                } else {
                    ByteBuffer.wrap(extHdr).order(ByteOrder.BIG_ENDIAN).int
                }
                val toSkip = if (majorVersion == 4) (extSize - 4).coerceAtLeast(0) else extSize.coerceAtLeast(0)
                remaining -= 4L
                if (!skipFully(input, toSkip.toLong())) return null
                remaining -= toSkip.toLong()
            }

            // Stream frames so large APIC cover art (>512 KB) never hides USLT / TXXX lyrics frames
            val frameHdr = ByteArray(10)
            while (remaining >= 10L && readFully(input, frameHdr)) {
                remaining -= 10L
                val frameId = String(frameHdr, 0, 4, Charsets.US_ASCII)
                if (frameId.all { it == '\u0000' }) break
                val frameSize = if (majorVersion == 4) {
                    ((frameHdr[4].toInt() and 0x7F) shl 21) or
                        ((frameHdr[5].toInt() and 0x7F) shl 14) or
                        ((frameHdr[6].toInt() and 0x7F) shl 7) or
                        (frameHdr[7].toInt() and 0x7F)
                } else {
                    ByteBuffer.wrap(frameHdr, 4, 4).order(ByteOrder.BIG_ENDIAN).int
                }
                if (frameSize <= 0 || frameSize.toLong() > remaining) break
                remaining -= frameSize.toLong()

                if ((frameId == "USLT" && frameSize > 4) || (frameId == "TXXX" && frameSize > 2)) {
                    if (frameSize > 1024 * 1024) {
                        if (!skipFully(input, frameSize.toLong())) break
                        continue
                    }
                    val payload = ByteArray(frameSize)
                    if (!readFully(input, payload)) break
                    val encByte = payload[0].toInt() and 0xFF
                    val charset: Charset = when (encByte) {
                        1 -> Charsets.UTF_16
                        2 -> Charsets.UTF_16BE
                        3 -> Charsets.UTF_8
                        else -> Charsets.ISO_8859_1
                    }
                    if (frameId == "USLT") {
                        var textStart = 4
                        if (encByte == 1 || encByte == 2) {
                            while (textStart + 1 < frameSize) {
                                if (payload[textStart].toInt() == 0 && payload[textStart + 1].toInt() == 0) {
                                    textStart += 2
                                    break
                                }
                                textStart += 2
                            }
                        } else {
                            while (textStart < frameSize) {
                                if (payload[textStart].toInt() == 0) {
                                    textStart += 1
                                    break
                                }
                                textStart += 1
                            }
                        }
                        if (textStart < frameSize) {
                            val raw = String(payload, textStart, frameSize - textStart, charset)
                            val trimmed = raw.trim('\uFEFF', '\u0000', ' ', '\n', '\r')
                            if (trimmed.isNotEmpty()) return trimmed
                        }
                    } else {
                        // TXXX fallback for LYRICS / UNSYNCEDLYRICS / SYNCEDLYRICS
                        var sepStart = 1
                        var sepEnd = sepStart
                        if (encByte == 1 || encByte == 2) {
                            while (sepStart + 1 < frameSize) {
                                if (payload[sepStart].toInt() == 0 && payload[sepStart + 1].toInt() == 0) {
                                    sepEnd = sepStart + 2
                                    break
                                }
                                sepStart += 2
                            }
                        } else {
                            while (sepStart < frameSize) {
                                if (payload[sepStart].toInt() == 0) {
                                    sepEnd = sepStart + 1
                                    break
                                }
                                sepStart += 1
                            }
                        }
                        if (sepEnd > sepStart && sepEnd < frameSize) {
                            val desc = String(payload, 1, sepStart - 1, charset).trim('\uFEFF', '\u0000', ' ').uppercase()
                            if (desc == "LYRICS" || desc == "UNSYNCEDLYRICS" || desc == "UNSYNCED LYRICS" || desc == "SYNCEDLYRICS") {
                                val value = String(payload, sepEnd, frameSize - sepEnd, charset).trim('\uFEFF', '\u0000', ' ', '\n', '\r')
                                if (value.isNotEmpty()) return value
                            }
                        }
                    }
                } else {
                    if (!skipFully(input, frameSize.toLong())) break
                }
            }
            null
        } catch (_: Throwable) {
            null
        }
    }
}
