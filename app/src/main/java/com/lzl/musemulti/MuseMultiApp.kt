package com.lzl.musemulti

import android.app.Application
import android.webkit.WebView
import com.lzl.musemulti.ui.Extras
import com.lzl.musemulti.ui.L
import com.lzl.musemulti.data.OpenLog

/**
 * 隔离核心：
 * Android 同一进程内所有 WebView 共享同一套 Cookie/Storage（CookieManager 是进程级单例），
 * 无法靠切换 Cookie 实现真隔离。因此每个账号跑在独立进程 :accN 中，
 * 并在该进程创建任何 WebView 之前调用 WebView.setDataDirectorySuffix("accN")，
 * 使该进程的 WebView 数据（Cookie、LocalStorage、IndexedDB、Cache、Service Worker 等）
 * 落入独立目录 app_webview_accN，与其他账号物理隔离。
 *
 * 约束处理：
 * - setDataDirectorySuffix 每个进程只能调用一次、且必须在首个 WebView 创建前，
 *   所以放在 Application.onCreate（进程启动最早时机）。
 * - 后缀与槽位绑定而非账号 id：Application 阶段拿不到 Intent，不知道是哪个账号，
 *   但槽位与进程一一对应；槽位复用前，旧账号数据已由 ClearAccountActivity 清除并验证，
 *   清除完成前元数据不删除、槽位不释放，不会串号。
 * - 主进程不设置后缀、也从不创建 WebView，不存在默认 Profile 被误用的问题。
 */
class MuseMultiApp : Application() {
    companion object {
        /**
         * setDataDirectorySuffix 失败标志（1.7.12）：非空时绝不许创建 WebView——
         * 后缀没设上就建 WebView 会落入默认目录，与其他账号串号。
         * MuseWebView.create 统一拦截，账号页弹明原因而不是进程闪退。
         */
        @Volatile var webViewInitError: String? = null
    }

    override fun onCreate() {
        super.onCreate()
        // setDataDirectorySuffix 必须在任何其他初始化之前（1.7.10）：
        // 语言/主题读取、AppCompat 静态初始化都排在它后面，杜绝任何
        // 提前触碰 WebView 引擎导致后缀设置抛异常、账号进程一启动就闪退
        // （表现为点账号窗口缩放一下又弹回主界面、无任何弹窗）。
        val processName = getProcessName() // API 28+
        OpenLog.log(this, "appCreate $processName")
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            OpenLog.log(this, "CRASH $processName\n" + e.stackTraceToString().take(3000))
            prev?.uncaughtException(t, e)
        }
        val suffix = processName.substringAfterLast(':', "")
        if (suffix.startsWith("acc")) {
            // 兜底（1.7.12，审查根因1）：后缀设置会真正加载 WebView provider 并启动
            // Chromium，provider 更新中/被禁用、数据目录被旧进程占用时抛异常。
            // 旧版无包裹，进程死在 Application 阶段、Activity 根本没创建，
            // 表现为点账号直接退出、无弹窗。现捕获后置标志，账号页弹明原因；
            // 绝不吞异常后按默认目录建 WebView（会串号，MuseWebView.create 拦截）。
            // 原 setWebContentsDebuggingEnabled(false) 已删：release 非 debuggable
            // 默认关调试，多这一步只多一个加载 provider 的崩溃点。
            OpenLog.log(this, "suffixBefore $suffix")
            runCatching { WebView.setDataDirectorySuffix(suffix) }
                .onSuccess { OpenLog.log(this, "suffixOk $suffix") }
                .onFailure { e ->
                    webViewInitError = "${e.javaClass.name}: ${e.message ?: ""}"
                    OpenLog.log(this, "suffixFail $suffix\n" + e.stackTraceToString().take(3000))
                }
        }
        // 语言/主题偏好读取失败绝不拖垮账号进程。
        runCatching { L.init(this) }
        runCatching { Extras.applyTheme(this) }
    }
}
