package com.lzl.musemulti.ui

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.net.URI
import java.util.Base64
import java.util.Locale

/** Shared by long-press, HTTP responses, data URLs and the WebView blob reader. */
internal object DownloadPayload {
    class InvalidMedia : IOException()
    class InvalidData : IOException()
    class Playlist : IOException()
    class TooLarge : IOException()
    data class FileInfo(val name: String, val mime: String)

    // Never forward cookies to a CDN, a different port or a page reached by a redirect.
    fun sameSecureOrigin(page: String?, url: String): String? = runCatching {
        val from = URI(page ?: return null)
        val to = URI(url)
        fun URI.portOrDefault() = if (port == -1) 443 else port
        if (from.scheme.equals("https", true) && to.scheme.equals("https", true) &&
            from.rawUserInfo == null && to.rawUserInfo == null && to.host != null &&
            to.host.equals(from.host, true) && to.portOrDefault() == from.portOrDefault()
        ) "https://${to.rawAuthority}/" else null
    }.getOrNull()

    /** Decode in place on the worker. Large data URLs never go back through evaluateJavascript. */
    fun inline(url: String): Pair<InputStream, String> {
        if (url.length > 96 * 1024 * 1024) throw TooLarge()
        val comma = url.indexOf(',')
        if (!url.startsWith("data:", true) || comma !in 5..2048) throw InvalidData()
        val header = url.substring(5, comma)
        val encoded = header.endsWith(";base64", true)
        val raw = object : InputStream() {
            var pos = comma + 1
            // InputStream's default bulk read swallows an IOException after the first
            // byte. Do not publish a prefix if the final percent escape is damaged.
            override fun read(dest: ByteArray, off: Int, len: Int): Int {
                var count = 0
                while (count < len) {
                    val byte = read()
                    if (byte < 0) return if (count == 0) -1 else count
                    dest[off + count++] = byte.toByte()
                }
                return count
            }

            override fun read(): Int {
                while (pos < url.length) {
                    var byte = url[pos++].code
                    if (byte == '%'.code) {
                        if (pos + 2 > url.length) throw InvalidData()
                        val hi = url[pos++].digitToIntOrNull(16) ?: throw InvalidData()
                        val lo = url[pos++].digitToIntOrNull(16) ?: throw InvalidData()
                        byte = (hi shl 4) or lo
                    } else if (byte > 127) throw InvalidData()
                    if (encoded && (byte == 32 || byte in 9..13)) continue
                    return byte
                }
                return -1
            }
        }
        val stream = if (!encoded) raw else object : InputStream() {
            private val decoder = Base64.getDecoder().wrap(raw)
            override fun read(): Int = checked { decoder.read() }
            override fun read(bytes: ByteArray, off: Int, len: Int): Int =
                checked { decoder.read(bytes, off, len) }
            private inline fun checked(read: () -> Int): Int = try {
                read().also { if (it == -1 && raw.read() != -1) throw InvalidData() }
            } catch (_: IOException) { throw InvalidData() }
        }
        return stream to header.substringBefore(';')
    }

    private fun detect(bytes: ByteArray, length: Int): String? {
        val h = String(bytes, 0, length, Charsets.ISO_8859_1)
        val brand = h.drop(8).take(4)
        return when {
            h.startsWith("\u0089PNG\r\n\u001a\n") -> "image/png"
            h.startsWith("\u00ff\u00d8\u00ff") -> "image/jpeg"
            h.startsWith("GIF87a") || h.startsWith("GIF89a") -> "image/gif"
            h.startsWith("RIFF") && brand == "WEBP" -> "image/webp"
            h.startsWith("BM") -> "image/bmp"
            h.startsWith("II*\u0000") || h.startsWith("MM\u0000*") -> "image/tiff"
            h.startsWith("ftyp", 4) -> when (brand) {
                "avif", "avis" -> "image/avif"
                "heic", "heix", "hevc", "hevx" -> "image/heic"
                "mif1", "msf1" -> "image/heif"
                "qt  " -> "video/quicktime"
                "M4A ", "M4B ", "M4P " -> "audio/mp4"
                else -> if (brand.startsWith("3g")) "video/3gpp" else "video/mp4"
            }
            h.startsWith("\u001aE\u00df\u00a3") -> if (h.contains("matroska")) "video/x-matroska" else "video/webm"
            h.startsWith("RIFF") && brand == "AVI " -> "video/x-msvideo"
            h.startsWith("OggS") && h.contains("theora") -> "video/ogg"
            h.trimStart().startsWith("#EXTM3U") -> throw Playlist()
            else -> null
        }
    }

    private val extensions = mapOf(
        "image/png" to "png", "image/jpeg" to "jpg", "image/webp" to "webp", "image/gif" to "gif",
        "image/bmp" to "bmp", "image/avif" to "avif", "image/heic" to "heic", "image/heif" to "heif",
        "image/tiff" to "tiff", "video/mp4" to "mp4", "video/webm" to "webm", "video/quicktime" to "mov",
        "video/3gpp" to "3gp", "video/x-matroska" to "mkv", "video/x-msvideo" to "avi", "video/ogg" to "ogv"
    )

    fun inspect(prefix: ByteArray, length: Int, name: String, declared: String?, hint: String?, imageOnly: Boolean): FileInfo {
        if (length == 0) throw EOFException()
        val types = listOfNotNull(declared, hint).map { it.substringBefore(';').trim().lowercase(Locale.ROOT) }
        if (types.any { "mpegurl" in it || it == "application/dash+xml" }) throw Playlist()
        val detected = detect(prefix, length)
        val requestedMedia = types.any { it.startsWith("image/") || it.startsWith("video/") } ||
            name.substringAfterLast('.', "").lowercase(Locale.ROOT) in extensions.values
        if ((imageOnly && detected?.startsWith("image/") != true) || (requestedMedia && detected == null))
            throw InvalidMedia()
        val type = detected ?: types.firstOrNull {
            it != "application/octet-stream" && it.matches(Regex("[a-z0-9.+-]+/[a-z0-9.+-]+"))
        } ?: "application/octet-stream"
        val ext = extensions[type] ?: return FileInfo(name, type)
        val stem = name.substringBeforeLast('.').ifBlank { "Muse" }
        return FileInfo("$stem.$ext", type)
    }

    /** Validate declared lengths before the store publishes the file, including the initial peek. */
    fun copy(input: InputStream, output: OutputStream, expected: Long) {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (expected >= 0 && total > expected) throw EOFException()
            output.write(buffer, 0, n)
        }
        if (total == 0L || (expected >= 0 && expected != total)) throw EOFException()
    }
}
