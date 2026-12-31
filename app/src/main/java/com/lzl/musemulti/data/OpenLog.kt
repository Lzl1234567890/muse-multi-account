package com.lzl.musemulti.data

import android.content.Context
import java.io.File

/**
 * 打开账号诊断日志（1.7.11，1.7.12 改每进程一文件）：
 * 只记进程/槽位/生命周期/异常，不记账号名与任何凭据。
 * 多进程共写同一文件会互相截断抹掉 CRASH 行，故按 pid 分文件，tail 合并排序。
 */
object OpenLog {
    fun log(context: Context, msg: String) {
        runCatching {
            val f = File(context.filesDir, "open_log_${android.os.Process.myPid()}.txt")
            if (f.length() > 64_000) {
                // 轮转保留尾部，不整文件清空（旧版会把刚写的 CRASH 行抹掉）
                val keep = f.readText().takeLast(16_000)
                f.writeText(keep.substringAfter('\n', keep))
            }
            f.appendText("${System.currentTimeMillis()} ${android.os.Process.myPid()} $msg\n")
        }
    }
    fun tail(context: Context, lines: Int = 14): String = runCatching {
        val files = context.filesDir.listFiles { f ->
            f.name.startsWith("open_log") && f.name.endsWith(".txt")
        }?.sortedByDescending { it.lastModified() }?.take(6) ?: emptyList()
        // 多行条目（CRASH 堆栈）必须整条保留：旧版逐行排序时堆栈行无时间戳被排到最前切掉，
        // 诊断日志只剩 CRASH 一行、看不到原因（1.7.14 修）。
        val entries = files.flatMap { f ->
            val out = mutableListOf<String>()
            runCatching { f.readLines() }.getOrDefault(emptyList()).forEach { line ->
                if (line.substringBefore(' ').toLongOrNull() != null) out.add(line)
                else if (out.isNotEmpty()) out[out.lastIndex] = out.last() + "\n" + line
            }
            out
        }
        entries.sortedBy { it.substringBefore(' ').toLongOrNull() ?: 0L }
            .takeLast(lines).joinToString("\n")
    }.getOrDefault("")
}
