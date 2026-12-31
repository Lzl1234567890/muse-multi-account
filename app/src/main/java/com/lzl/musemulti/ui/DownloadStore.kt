package com.lzl.musemulti.ui

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import androidx.annotation.RequiresApi
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 在工作线程调用。writer 只负责写入，流由此类关闭，成功后返回实际保存路径。 */
internal class DownloadStore(context: Context) {
    private val app = context.applicationContext

    fun save(name: String, mime: String, writer: (OutputStream) -> Unit): String {
        checkCancellation()
        val type = mime.substringBefore(';').trim().lowercase().ifBlank { "application/octet-stream" }
        val folder = when {
            type.startsWith("image/") -> Environment.DIRECTORY_PICTURES
            type.startsWith("video/") -> Environment.DIRECTORY_MOVIES
            else -> Environment.DIRECTORY_DOWNLOADS
        }
        val leaf = safeName(name)
        return if (Build.VERSION.SDK_INT >= 29) {
            savePending(folder, leaf, type, writer)
        } else {
            saveLegacy(folder, leaf, type, writer)
        }
    }

    @RequiresApi(29)
    private fun savePending(folder: String, name: String, mime: String, writer: (OutputStream) -> Unit): String {
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val collection = when (folder) {
            Environment.DIRECTORY_PICTURES -> MediaStore.Images.Media.getContentUri(volume)
            Environment.DIRECTORY_MOVIES -> MediaStore.Video.Media.getContentUri(volume)
            else -> MediaStore.Downloads.getContentUri(volume)
        }
        val resolver = app.contentResolver
        val values = ContentValues().apply {
            put(MediaColumns.RELATIVE_PATH, "$folder/Muse/")
            put(MediaColumns.DISPLAY_NAME, name)
            put(MediaColumns.MIME_TYPE, mime)
            put(MediaColumns.IS_PENDING, 1)
        }
        // 每次插入新记录，由 MediaStore 分配唯一文件名，不复用同名文件。
        val uri = resolver.insert(collection, values) ?: throw IOException("MediaStore insert failed")
        try {
            val fd = resolver.openFileDescriptor(uri, "rw") ?: throw IOException("MediaStore open failed")
            writeAndSync(ParcelFileDescriptor.AutoCloseOutputStream(fd), writer)
            val publish = ContentValues().apply { put(MediaColumns.IS_PENDING, 0) }
            if (resolver.update(uri, publish, null, null) != 1) throw IOException("MediaStore publish failed")
        } catch (failure: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw failure
        }
        // 已提交的文件不因厂商系统无法回读文件名而误报失败。
        val actual = runCatching {
            resolver.query(uri, arrayOf(MediaColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
        return "$folder/Muse/${actual ?: name}"
    }

    @Suppress("DEPRECATION")
    private fun saveLegacy(folder: String, name: String, mime: String, writer: (OutputStream) -> Unit): String {
        val parent = Environment.getExternalStoragePublicDirectory(folder)
        val dir = File(parent, "Muse")
        if (dir.canonicalFile != File(Environment.getExternalStorageDirectory().canonicalFile, "$folder/Muse") ||
            (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory)
        ) throw IOException("Cannot create download directory")

        // Android 9 无 IS_PENDING。先在同目录写隐藏临时文件，成功后再原子替换自己的占位文件。
        val temp = File.createTempFile(".muse-", ".part", dir)
        try {
            writeAndSync(FileOutputStream(temp), writer)
            val stem = name.substringBeforeLast('.')
            val ext = name.removePrefix(stem)
            for (index in 0..999) {
                checkCancellation()
                val file = File(dir, if (index == 0) name else "$stem ($index)$ext")
                if (!file.createNewFile()) continue
                try {
                    Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (failure: Throwable) {
                    runCatching { file.delete() }
                    throw failure
                }
                runCatching { MediaScannerConnection.scanFile(app, arrayOf(file.path), arrayOf(mime), null) }
                return "$folder/Muse/${file.name}"
            }
            throw IOException("Too many files with the same name")
        } finally {
            temp.delete()
        }
    }

    private fun writeAndSync(stream: FileOutputStream, writer: (OutputStream) -> Unit) {
        stream.use {
            writer(it)
            checkCancellation()
            it.flush()
            if (it.channel.size() <= 0) throw EOFException("Empty download")
            it.fd.sync()
        }
        checkCancellation()
    }

    private fun checkCancellation() {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Download cancelled")
    }

    private fun safeName(name: String): String {
        val leaf = name.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("""[\p{Cc}\p{Cf}:*?"<>|]"""), "_")
            .trim { it == '.' || it.isWhitespace() }
            .ifBlank { "download" }
        // 最多 64 个 UTF-16 单元，给扩展名、系统重名后缀和临时文件前缀留足空间。
        val suffix = leaf.substringAfterLast('.', "").takeIf { it.length in 1..12 }?.let { ".$it" }.orEmpty()
        val stem = leaf.removeSuffix(suffix).take(64).trimEnd { it.isHighSurrogate() || it == '.' || it.isWhitespace() }
        return stem.ifBlank { "download" } + suffix
    }
}
