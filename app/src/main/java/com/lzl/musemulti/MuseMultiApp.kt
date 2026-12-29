package com.lzl.musemulti

import android.app.Application
import android.webkit.WebView
import com.lzl.musemulti.ui.Extras
import com.lzl.musemulti.ui.L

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
    override fun onCreate() {
        super.onCreate()
        L.init(this)
        Extras.applyTheme(this)
        // setDataDirectorySuffix 必须在任何 WebView 相关调用之前（包括
        // setWebContentsDebuggingEnabled），否则 WebView 内部可能已按默认目录
        // 初始化，之后再设后缀会抛异常导致账号进程闪退。顺序不可调换。
        val processName = getProcessName() // API 28+
        val suffix = processName.substringAfterLast(':', "")
        if (suffix.startsWith("acc")) {
            WebView.setDataDirectorySuffix(suffix)
            // 正式版关闭 WebView 调试：debuggable 构建默认开启网页调试，
            // 有设备调试权限的一方能查看/修改页面。登录态应用不需要它。
            // 只在账号进程、设好独立目录之后调用；主进程不碰 WebView，
            // 避免主进程先按默认目录初始化 WebView 引擎。
            WebView.setWebContentsDebuggingEnabled(false)
        }
    }
}
