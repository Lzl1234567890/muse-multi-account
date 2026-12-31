package com.lzl.musemulti.web

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import com.lzl.musemulti.MuseMultiApp

object MuseWebView {
    const val HOME_URL = "https://muse.ai"

    /**
     * 创建配置安全的 WebView。必须在账号独立进程中调用
     * （Application 已按槽位设置 dataDirectorySuffix），否则隔离不成立。
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun create(context: Context): WebView {
        // 后缀没设上绝不建 WebView：会落入默认目录与其他账号串号（1.7.12）。
        MuseMultiApp.webViewInitError?.let {
            throw IllegalStateException("WebView 独立目录初始化失败，已阻止打开以防串号：$it")
        }
        val webView = WebView(context)
        with(webView.settings) {
            // muse.ai 是重 JS 的 Web 应用，必须开启；不注入任何 JS 接口。
            javaScriptEnabled = true
            domStorageEnabled = true
            // 登录态持久化依赖 Cookie + DOM Storage；数据库存储保持开启兼容旧页面。
            @Suppress("DEPRECATION")
            databaseEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            // 安全默认：禁止文件/内容访问、禁止混合内容、开启安全浏览。
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            // safeBrowsing 关闭（1.7.14）：部分 OEM WebView 在其初始化线程崩溃带走进程。
            safeBrowsingEnabled = false
            // 弹窗（如 OAuth）由 WebChromeClient 在同进程内处理，保证同一 Profile。
            setSupportMultipleWindows(true)
            // 脚本自动开窗关闭：只有用户手势触发的 window.open 才走
            // onCreateWindow，回调里再核对 isUserGesture（GPT 审查 04）。
            javaScriptCanOpenWindowsAutomatically = false
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            mediaPlaybackRequiresUserGesture = true
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            // 第三方 Cookie 仅在本账号 Profile 内生效，Google 登录跳转需要。
            setAcceptThirdPartyCookies(webView, true)
        }
        webView.isVerticalScrollBarEnabled = true
        return webView
    }
}
