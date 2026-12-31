package com.lzl.musemulti.ui

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.WebView
import org.json.JSONObject
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Created on the UI thread, read by a single worker. Use one random handle for one document.
 * WebView callbacks never block. Navigation or detach closes the handle on the UI thread.
 */
internal class WebBlobStream(private val view: WebView, url: String) : InputStream() {
    class Failure(val code: String) : IOException()
    private val key = UUID.randomUUID().toString()
    private val main = Handler(Looper.getMainLooper())
    private val opened = CompletableFuture<Boolean>()
    @Volatile private var closed = false
    private var remaining = -1L
    private var bytes = ByteArray(0)
    private var offset = 0
    private var eof = false

    init {
        require(url.startsWith("blob:", true) && url.length <= 2048)
        view.evaluateJavascript(DownloadScript.open(key, url)) { opened.complete(it == "true") }
    }

    fun metadata(): Pair<Long, String> {
        if (!opened.get(20, TimeUnit.SECONDS)) throw Failure("fetch")
        val meta = next()
        if (meta.optString("state") != "meta") throw Failure("read")
        val size = meta.optLong("size", -1L)
        if (size == 0L) throw EOFException()
        if (size !in 1L..9007199254740991L) throw Failure("read")
        remaining = size
        return size to meta.optString("mime").take(128)
    }

    private fun next(): JSONObject {
        val until = SystemClock.elapsedRealtime() + 45_000
        while (!closed) {
            val response = CompletableFuture<String?>()
            main.post {
                if (closed) response.complete(null)
                else try {
                    view.evaluateJavascript(DownloadScript.read(key)) { response.complete(it) }
                } catch (_: RuntimeException) { response.complete(null) }
            }
            val wait = until - SystemClock.elapsedRealtime()
            if (wait <= 0) throw TimeoutException()
            val text = response.get(wait, TimeUnit.MILLISECONDS)
            if (text == null || text == "null") throw Failure("expired")
            if (text.length > 360_000) throw Failure("read")
            val value = JSONObject(text)
            when (value.optString("state")) {
                "wait" -> Thread.sleep(14)
                "error" -> throw Failure(value.optString("code"))
                else -> return value
            }
        }
        throw Failure("expired")
    }

    override fun read(): Int {
        val single = ByteArray(1)
        return if (read(single, 0, 1) == -1) -1 else single[0].toInt() and 255
    }

    override fun read(dest: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (closed) throw Failure("expired")
        if (eof) return -1
        if (offset == bytes.size) {
            val result = next()
            when (result.optString("state")) {
                "done" -> {
                    if (remaining != 0L) throw EOFException()
                    eof = true
                    return -1
                }
                "chunk" -> {
                    bytes = try { Base64.getDecoder().decode(result.getString("data")) }
                    catch (_: IllegalArgumentException) { throw Failure("read") }
                    if (bytes.isEmpty() || bytes.size > 256 * 1024 || bytes.size > remaining)
                        throw Failure("read")
                    remaining -= bytes.size
                    offset = 0
                }
                else -> throw Failure("read")
            }
        }
        val n = minOf(len, bytes.size - offset)
        bytes.copyInto(dest, off, offset, offset + n)
        offset += n
        return n
    }

    override fun close() {
        if (closed) return
        closed = true
        opened.complete(false)
        // Run synchronously when the host is about to destroy its WebView.
        check(Looper.myLooper() == Looper.getMainLooper())
        runCatching { view.evaluateJavascript(DownloadScript.close(key), null) }
    }
}
