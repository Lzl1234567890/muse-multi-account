package com.lzl.musemulti.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeoutException
import javax.net.ssl.SSLException

/** One active transfer per account. No global receiver, shared cookie jar or JavaScript interface. */
internal class AccountDownloads(private val activity: AppCompatActivity) {
    private val main = Handler(Looper.getMainLooper())
    private var active: Job? = null
    private var waitingForPermission = false
    private val permission = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        waitingForPermission = false
        val job = active ?: return@registerForActivityResult
        if (granted) start(job) else finish(job, L.t("未授予存储权限，文件未保存", "Storage permission denied. Nothing saved."))
    }

    private class Job(
        val view: WebView, val url: String, val hint: String?, val disposition: String?,
        val imageOnly: Boolean, val userAgent: String?, val origin: String?, val cookie: String?,
        val blob: WebBlobStream?
    ) {
        var worker: Thread? = null
    }

    fun attach(view: WebView) {
        view.setDownloadListener { url, agent, disposition, mime, _ ->
            request(view, url.orEmpty(), mime, disposition, agent, false)
        }
        view.setOnLongClickListener {
            val hit = view.hitTestResult ?: return@setOnLongClickListener false
            if (hit.type != WebView.HitTestResult.IMAGE_TYPE &&
                hit.type != WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) return@setOnLongClickListener false
            val url = hit.extra?.takeIf { it.isNotBlank() } ?: return@setOnLongClickListener false
            val document = view.url
            AppleDialog.show(activity, title = L.t("保存图片", "Save image"),
                message = L.t("将原图保存到相册的 Muse 文件夹", "Save the image to the Muse album"),
                buttons = listOf(
                    AppleDialog.Button(L.t("取消", "Cancel")),
                    AppleDialog.Button(L.t("保存", "Save"), bold = true) {
                        if (!view.isAttachedToWindow || document != view.url) {
                            toast(L.t("页面已切换，请重新长按图片", "Page changed. Long-press the image again."))
                        } else request(view, url, null, null, view.settings.userAgentString, true)
                    }
                ))
            true
        }
    }

    fun prepare(view: WebView) {
        runCatching { view.evaluateJavascript(DownloadScript.install, null) }
    }

    fun pageChanged(view: WebView) {
        val job = active ?: return
        if (job.view === view && (job.blob != null || waitingForPermission)) {
            cancel(job)
            toast(L.t("页面已切换，下载中断，请重试", "Page changed. Download interrupted. Please retry."))
        }
    }

    fun detach(view: WebView) {
        active?.takeIf { it.view === view }?.let { cancel(it) }
    }

    private fun cancel(job: Job) {
        active = null
        job.worker?.interrupt()
        job.blob?.close()
    }

    private fun request(view: WebView, url: String, hint: String?, disposition: String?, agent: String?, imageOnly: Boolean) {
        if (activity.isDestroyed || activity.isFinishing || !view.isShown) return
        if (active != null || waitingForPermission) {
            toast(L.t("正在保存上一个文件，请稍后再试", "A file is being saved. Please try again shortly."))
            return
        }
        val scheme = url.take(8).substringBefore(':').lowercase()
        if (scheme !in setOf("blob", "data", "https", "http") || url.indexOf(':') !in 4..5) {
            toast(L.t("不支持此下载地址，请尝试长按原图", "Unsupported link. Try long-pressing the original image."))
            return
        }
        try {
            val origin = if (scheme == "https") DownloadPayload.sameSecureOrigin(view.url, url) else null
            val cookie = if (origin != null) CookieManager.getInstance().getCookie(url) else null
            // Acquire the blob while the object URL is still live, even before the Android 9 prompt.
            val blob = if (scheme == "blob") WebBlobStream(view, url) else null
            val job = Job(view, url, hint, disposition, imageOnly, agent, origin, cookie, blob)
            active = job
            if (Build.VERSION.SDK_INT == 28 &&
                activity.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                waitingForPermission = true
                permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else start(job)
        } catch (e: Exception) {
            waitingForPermission = false
            active?.let { cancel(it) }
            toast(reason(e))
        }
    }

    private fun start(job: Job) {
        val store = DownloadStore(activity)
        val worker = Thread({
            val result = try {
                val path = transfer(job, store)
                L.t("已保存到 $path", "Saved to $path")
            } catch (e: Exception) {
                reason(e)
            }
            main.post { finish(job, result) }
        }, "MuseSave")
        job.worker = worker
        worker.start()
        main.postDelayed({
            if (active === job) toast(L.t("正在保存，请保持此页面打开", "Saving. Keep this page open."))
        }, 1000)
    }

    private fun transfer(job: Job, store: DownloadStore): String {
        fun save(input: InputStream, mime: String?, disposition: String?, size: Long): String {
            val source = input.buffered()
            val head = ByteArray(128)
            source.mark(head.size)
            var count = 0
            while (count < head.size) {
                val n = source.read(head, count, head.size - count)
                if (n < 0) break
                count += n
            }
            source.reset()
            val type = mime?.takeIf { it.isNotBlank() } ?: job.hint
            val web = job.url.startsWith("https:", true) || job.url.startsWith("http:", true)
            val filename = if (web) runCatching {
                URLUtil.guessFileName(job.url, disposition ?: job.disposition, type)
            }.getOrNull() else null
            val fallback = "Muse_${System.currentTimeMillis()}"
            val info = DownloadPayload.inspect(head, count, filename ?: fallback, mime, job.hint, job.imageOnly)
            return store.save(info.name, info.mime) { DownloadPayload.copy(source, it, size) }
        }
        job.blob?.let {
            val (size, mime) = it.metadata()
            return save(it, mime, null, size)
        }
        if (job.url.startsWith("data:", true)) {
            val (input, mime) = DownloadPayload.inline(job.url)
            return input.use { save(it, mime, null, -1) }
        }
        return HttpDownload.fetch(job.url, job.userAgent, job.cookie, job.origin, ::save)
    }

    private fun finish(job: Job, message: String) {
        if (active !== job) return
        active = null
        job.blob?.close()
        toast(message)
    }

    private fun toast(message: String) {
        if (!activity.isDestroyed && !activity.isFinishing)
            Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
    }

    // Never expose URL query parameters, private headers or raw exception text in a toast or log.
    private fun reason(e: Exception): String {
        val incomplete = L.t("文件为空或不完整，请重新下载", "Empty or incomplete file. Retry the download.")
        val login = L.t("链接失效或需要登录，请刷新后重试", "Link expired or sign-in required. Refresh and retry.")
        return when (e) {
            is WebBlobStream.Failure -> if (e.code == "read")
                L.t("网页文件读取失败，请重新打开原图或视频", "Could not read the file. Reopen the image or video.")
                else L.t("临时链接已失效，请重新打开或长按原图", "Temporary link expired. Reopen or long-press the image.")
            is HttpDownload.Failure -> when (e.reason) {
                HttpDownload.Reason.BAD_URL -> L.t("下载链接格式错误", "Invalid download link.")
                HttpDownload.Reason.REDIRECT -> L.t("下载跳转无效，请刷新后重试", "Invalid redirect. Refresh and retry.")
                HttpDownload.Reason.NOT_FILE -> login
                HttpDownload.Reason.INCOMPLETE -> incomplete
                HttpDownload.Reason.ENCODING -> L.t("服务器返回了不支持的编码", "Unsupported response encoding.")
                HttpDownload.Reason.HTTP -> if (e.status in listOf(401, 403, 410)) login
                    else L.t("下载失败，服务器返回 HTTP ${e.status}", "Download failed (HTTP ${e.status}).")
            }
            is DownloadPayload.Playlist -> L.t("这是播放列表，请选择下载原视频", "Playlist link. Choose the original video.")
            is DownloadPayload.InvalidMedia -> L.t("未收到可识别的图片或视频，请打开原文件重试", "Unrecognized media. Open the original and retry.")
            is DownloadPayload.InvalidData -> L.t("网页提供的文件数据无效", "Invalid file data from the page.")
            is DownloadPayload.TooLarge -> L.t("内嵌文件过大，请下载原文件", "Embedded file too large. Download the original.")
            is SocketTimeoutException, is TimeoutException -> L.t("下载超时，请检查网络后重试", "Download timed out. Check your connection.")
            is UnknownHostException -> L.t("无法连接下载服务器，请检查网络", "Cannot reach the server. Check your connection.")
            is SSLException -> L.t("下载连接校验失败", "Could not verify the secure connection.")
            is SecurityException -> L.t("系统拒绝写入，请检查存储权限", "Storage access denied. Check permissions.")
            is EOFException -> incomplete
            is IOException -> when {
                e.message.orEmpty().contains("ENOSPC") -> L.t("可用空间不足，文件未保存", "Not enough storage space.")
                e.message.orEmpty().contains("cleartext", true) -> L.t("此链接非加密，请改用 HTTPS", "Use an HTTPS link.")
                else -> L.t("文件读写中断，请检查网络和存储空间", "File transfer failed. Check network and free space.")
            }
            else -> L.t("保存失败，请重新打开文件后重试", "Could not save. Reopen the file and retry.")
        }
    }
}
