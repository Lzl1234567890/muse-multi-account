package com.lzl.musemulti.ui

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale
import java.util.zip.GZIPInputStream

/** 在当前账号进程的工作线程中下载。只在 consume 期间持有流，禁止把带签名的 URL 或请求头写入日志。 */
internal object HttpDownload {
    enum class Reason { BAD_URL, REDIRECT, HTTP, NOT_FILE, INCOMPLETE, ENCODING }
    class Failure(val reason: Reason, val status: Int = 0) : IOException(reason.name)

    private const val MAX_REDIRECTS = 5
    private val fullRange = Regex("bytes 0-([0-9]+)/([0-9]+)", RegexOption.IGNORE_CASE)
    private val html = Regex(
        """^(?:<\?xml[^>]*>\s*|<!--.*?-->\s*)*<(?:!doctype\s+html|html|head|body|title|form|script|meta)\b""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    fun <T> fetch(
        url: String, userAgent: String?, cookie: String?, referer: String?,
        consume: (InputStream, String?, String?, Long) -> T
    ): T {
        var target = address(url)
        for (hop in 0..MAX_REDIRECTS) {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
            val connection = target.toURL().openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.connectTimeout = 15_000
                connection.readTimeout = 45_000
                connection.setRequestProperty("Accept-Encoding", "identity")
                userAgent.cleanHeader()?.let { connection.setRequestProperty("User-Agent", it) }
                // 每次跳转都新建请求，即使同域也不转发 Cookie 或 Referer。
                if (hop == 0 && target.scheme.equals("https", true)) {
                    cookie.cleanHeader()?.let { connection.setRequestProperty("Cookie", it) }
                    sameOrigin(target, referer)?.let { connection.setRequestProperty("Referer", it) }
                }
                val status = connection.responseCode
                when (status) {
                    301, 302, 303, 307, 308 -> {
                        val location = connection.getHeaderField("Location")
                        if (location.isNullOrBlank() || hop == MAX_REDIRECTS) throw Failure(Reason.REDIRECT)
                        target = address(location, target)
                        continue
                    }
                    204, 205 -> throw Failure(Reason.INCOMPLETE)
                    200, 206 -> Unit
                    else -> {
                        runCatching { connection.errorStream?.close() }
                        throw Failure(Reason.HTTP, status)
                    }
                }
                val mime = connection.getHeaderField("Content-Type")?.substringBefore(';')
                    ?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
                val disposition = connection.getHeaderField("Content-Disposition")
                if (mime == "text/html" || mime == "application/xhtml+xml" || mime == "application/problem+json")
                    throw Failure(Reason.NOT_FILE)
                val length = expectedLength(connection, status)
                val stream = when (connection.contentEncoding?.trim()?.lowercase(Locale.ROOT)) {
                    null, "", "identity" -> connection.inputStream
                    "gzip", "x-gzip" -> GZIPInputStream(connection.inputStream)
                    else -> throw Failure(Reason.ENCODING)
                }
                stream.buffered().use { input ->
                    rejectLoginPage(input)
                    return consume(input, mime, disposition, if (stream is GZIPInputStream) -1L else length)
                }
            } finally {
                connection.disconnect()
            }
        }
        throw Failure(Reason.REDIRECT)
    }

    private fun address(raw: String, previous: URI? = null): URI {
        val reason = if (previous == null) Reason.BAD_URL else Reason.REDIRECT
        val uri = try {
            previous?.resolve(raw) ?: URI.create(raw)
        } catch (_: IllegalArgumentException) {
            throw Failure(reason)
        }
        if ((!uri.scheme.equals("https", true) && !uri.scheme.equals("http", true)) ||
            uri.host.isNullOrEmpty() || uri.rawUserInfo != null ||
            (uri.port != -1 && uri.port !in 1..65535) ||
            (previous?.scheme.equals("https", true) && uri.scheme.equals("http", true))
        ) throw Failure(reason)
        return uri
    }

    private fun String?.cleanHeader(): String? =
        this?.takeIf { it.isNotBlank() && it.all { c -> c in ' '..'~' } }

    private fun sameOrigin(target: URI, referer: String?): String? {
        val ref = referer?.let { runCatching { address(it) }.getOrNull() } ?: return null
        fun URI.httpsPort() = if (port == -1) 443 else port
        if (!ref.scheme.equals("https", true) || !target.host.equals(ref.host, true) ||
            target.httpsPort() != ref.httpsPort()
        ) return null
        return "https://${target.rawAuthority}/"
    }

    // 部分视频服务器会返回 206。只接受包含整个文件的范围，以免把片段当成完整视频。
    private fun expectedLength(connection: HttpURLConnection, status: Int): Long {
        val length = connection.contentLengthLong
        if (length == 0L) throw Failure(Reason.INCOMPLETE)
        val range = connection.getHeaderField("Content-Range")
        if (status != 206 && range == null) return length
        val parts = fullRange.matchEntire(range.orEmpty())?.groupValues ?: throw Failure(Reason.INCOMPLETE)
        val total = parts[2].toLongOrNull() ?: throw Failure(Reason.INCOMPLETE)
        if (total <= 0 || parts[1].toLongOrNull() != total - 1 || (length >= 0 && length != total))
            throw Failure(Reason.INCOMPLETE)
        return total
    }

    // 部分站点会把登录页以 200 或错误的图片类型返回，先看小段内容再原样交给写入层。
    private fun rejectLoginPage(input: BufferedInputStream) {
        val prefix = ByteArray(1024)
        input.mark(prefix.size)
        var count = 0
        while (count < prefix.size) {
            val n = input.read(prefix, count, prefix.size - count)
            if (n < 0) break
            count += n
        }
        input.reset()
        if (count == 0) throw Failure(Reason.INCOMPLETE)
        val text = String(prefix, 0, count, Charsets.UTF_8).trimStart { it.isWhitespace() || it == '\uFEFF' }
        if (html.containsMatchIn(text)) throw Failure(Reason.NOT_FILE)
    }
}
