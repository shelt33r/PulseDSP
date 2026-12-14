package dev.shelt33r.pulsedsp.library

import android.content.Context
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

object EmbeddedTagReader {

    data class FlacVorbisTags(
        val trackNumber: Int = 0,
        val discNumber: Int = 0,
        val lyrics: String? = null
    )

    fun readFlacVorbisTags(context: Context, uri: Uri): FlacVorbisTags {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val header = ByteArray(131072)
                val read = input.read(header)
                if (read < 8) return FlacVorbisTags()
                if (header[0] != 'f'.code.toByte() || header[1] != 'L'.code.toByte() ||
                    header[2] != 'a'.code.toByte() || header[3] != 'C'.code.toByte()
                ) {
                    return FlacVorbisTags()
                }

                var track = 0
                var disc = 0
                var lyrics: String? = null
                var offset = 4

                while (offset + 4 <= read) {
                    val b0 = header[offset].toInt() and 0xFF
                    val isLast = (b0 and 0x80) != 0
                    val blockType = b0 and 0x7F
                    val blockLen = ((header[offset + 1].toInt() and 0xFF) shl 16) or
                        ((header[offset + 2].toInt() and 0xFF) shl 8) or
                        (header[offset + 3].toInt() and 0xFF)
                    offset += 4
                    if (offset + blockLen > read) break

                    if (blockType == 4) { // VORBIS_COMMENT
                        var pos = offset
                        val end = offset + blockLen
                        if (pos + 4 <= end) {
                            val vendorLen = ByteBuffer.wrap(header, pos, 4)
                                .order(ByteOrder.LITTLE_ENDIAN).int
                            pos += 4 + vendorLen.coerceAtLeast(0)
                        }
                        if (pos + 4 <= end) {
                            val commentCount = ByteBuffer.wrap(header, pos, 4)
                                .order(ByteOrder.LITTLE_ENDIAN).int
                            pos += 4
                            for (i in 0 until commentCount.coerceIn(0, 256)) {
                                if (pos + 4 > end) break
                                val len = ByteBuffer.wrap(header, pos, 4)
                                    .order(ByteOrder.LITTLE_ENDIAN).int
                                pos += 4
                                if (len < 0 || pos + len > end) break
                                val comment = String(header, pos, len, Charsets.UTF_8)
                                pos += len

                                val eq = comment.indexOf('=')
                                if (eq > 0) {
                                    val key = comment.substring(0, eq).uppercase()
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
                                        "LYRICS", "UNSYNCEDLYRICS" -> {
                                            if (value.isNotBlank()) lyrics = value.trim()
                                        }
                                    }
                                }
                            }
                        }
                        break
                    }
                    offset += blockLen
                    if (isLast) break
                }

                FlacVorbisTags(track, disc, lyrics)
            } ?: FlacVorbisTags()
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
                val buf = ByteArray(512 * 1024)
                val total = input.read(buf)
                if (total <= 16) return null

                // Search for ©lyr (0xA9 'l' 'y' 'r') atom followed by 'data' sub-atom
                for (i in 0 until total - 24) {
                    if (buf[i] == 0xA9.toByte() &&
                        buf[i + 1] == 'l'.code.toByte() &&
                        buf[i + 2] == 'y'.code.toByte() &&
                        buf[i + 3] == 'r'.code.toByte()
                    ) {
                        val dataIdx = i + 8
                        if (dataIdx + 12 < total &&
                            buf[dataIdx] == 'd'.code.toByte() &&
                            buf[dataIdx + 1] == 'a'.code.toByte() &&
                            buf[dataIdx + 2] == 't'.code.toByte() &&
                            buf[dataIdx + 3] == 'a'.code.toByte()
                        ) {
                            val dataSize = ByteBuffer.wrap(buf, i + 4, 4).order(ByteOrder.BIG_ENDIAN).int
                            val textStart = dataIdx + 12
                            val textLen = (dataSize - 16).coerceIn(0, total - textStart)
                            if (textLen > 0) {
                                val text = String(buf, textStart, textLen, Charsets.UTF_8).trim()
                                if (text.isNotEmpty()) return text
                            }
                        }
                    }
                }
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun readId3v2Uslt(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val header = ByteArray(10)
                if (input.read(header) != 10) return null
                if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) {
                    return null
                }
                val majorVersion = header[3].toInt() and 0xFF
                if (majorVersion < 3 || majorVersion > 4) return null

                val tagSize = ((header[6].toInt() and 0x7F) shl 21) or
                    ((header[7].toInt() and 0x7F) shl 14) or
                    ((header[8].toInt() and 0x7F) shl 7) or
                    (header[9].toInt() and 0x7F)
                val readLen = tagSize.coerceAtMost(512 * 1024)
                val body = ByteArray(readLen)
                var totalRead = 0
                while (totalRead < readLen) {
                    val r = input.read(body, totalRead, readLen - totalRead)
                    if (r <= 0) break
                    totalRead += r
                }

                var pos = 0
                while (pos + 10 <= totalRead) {
                    val frameId = String(body, pos, 4, Charsets.US_ASCII)
                    if (frameId.all { it == '\u0000' }) break
                    val frameSize = if (majorVersion == 4) {
                        ((body[pos + 4].toInt() and 0x7F) shl 21) or
                            ((body[pos + 5].toInt() and 0x7F) shl 14) or
                            ((body[pos + 6].toInt() and 0x7F) shl 7) or
                            (body[pos + 7].toInt() and 0x7F)
                    } else {
                        ByteBuffer.wrap(body, pos + 4, 4).order(ByteOrder.BIG_ENDIAN).int
                    }
                    pos += 10
                    if (frameSize <= 0 || pos + frameSize > totalRead) break

                    if (frameId == "USLT" && frameSize > 4) {
                        val encByte = body[pos].toInt() and 0xFF
                        val charset: Charset = when (encByte) {
                            1 -> Charsets.UTF_16
                            2 -> Charsets.UTF_16BE
                            3 -> Charsets.UTF_8
                            else -> Charsets.ISO_8859_1
                        }
                        // Skip encoding (1) + language (3)
                        var textStart = pos + 4
                        // Skip content descriptor (null-terminated)
                        if (encByte == 1 || encByte == 2) {
                            while (textStart + 1 < pos + frameSize) {
                                if (body[textStart].toInt() == 0 && body[textStart + 1].toInt() == 0) {
                                    textStart += 2
                                    break
                                }
                                textStart += 2
                            }
                        } else {
                            while (textStart < pos + frameSize) {
                                if (body[textStart].toInt() == 0) {
                                    textStart += 1
                                    break
                                }
                                textStart += 1
                            }
                        }
                        if (textStart < pos + frameSize) {
                            val raw = String(body, textStart, (pos + frameSize) - textStart, charset)
                            val trimmed = raw.trim('\u0000', ' ', '\n', '\r')
                            if (trimmed.isNotEmpty()) return trimmed
                        }
                    }
                    pos += frameSize
                }
                null
            }
        } catch (_: Throwable) {
            null
        }
    }
}
