package com.lzl.musemulti.data

import com.lzl.musemulti.ui.L
import java.net.URI
import java.util.Locale

/**
 * 自定义隔离站点（1.8.0）：账号建好后站点锁死，一槽一站，隔离方式不变。
 * 本文件全是纯逻辑（java.net.URI），可单元测试。
 */
object Site {
    const val DEFAULT_URL = "https://muse.ai"
    const val DEFAULT_NAME = "Muse"

    data class Preset(val name: String, val url: String)

    val PRESETS = listOf(
        Preset("Muse", "https://muse.ai"),
        Preset("ChatGPT", "https://chatgpt.com"),
        Preset("Claude", "https://claude.ai"),
        Preset("Gemini", "https://gemini.google.com")
    )

    fun hostOf(url: String?): String? =
        url?.let { runCatching { URI.create(it).host?.lowercase(Locale.ROOT) }.getOrNull() }

    /** 只显示主机和必要的协议、端口，不把路径、登录参数或用户信息带到顶栏。 */
    fun displayOrigin(url: String?): String? {
        val uri = url?.let { runCatching { URI.create(it) }.getOrNull() } ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "https" && scheme != "http") return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val prefix = if (scheme == "http") "http://" else ""
        val port = if (uri.port < 0 || (scheme == "https" && uri.port == 443)) "" else ":${uri.port}"
        return "$prefix$host$port"
    }

    fun isMuse(siteUrl: String): Boolean = hostOf(siteUrl) == "muse.ai"

    fun presetFor(siteUrl: String): Preset? {
        val host = hostOf(siteUrl) ?: return null
        return PRESETS.firstOrNull { hostOf(it.url) == host }
    }

    fun isCustom(siteUrl: String): Boolean = presetFor(siteUrl) == null

    /** 页面 host 是否属于该站点（站点 host 本身或其子域）。 */
    fun isSiteHost(siteUrl: String, pageHost: String?): Boolean {
        val siteHost = hostOf(siteUrl) ?: return false
        val host = pageHost?.lowercase(Locale.ROOT) ?: return false
        return host == siteHost || host.endsWith(".$siteHost")
    }
}

/** 自定义网址校验：只收 https，拒一切能把登录页带偏的写法。 */
object SiteValidator {
    const val MAX_LENGTH = 512

    sealed interface Result {
        data class Ok(val url: String, val host: String) : Result
        data class Error(val message: String) : Result
    }

    fun validate(raw: String?): Result {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return err("网址不能为空", "URL cannot be empty")
        if (text.length > MAX_LENGTH) return err("网址太长", "URL is too long")
        if (text.any { it.isWhitespace() || it.isISOControl() })
            return err("网址含有非法字符", "URL contains invalid characters")
        val uri = runCatching { URI.create(text) }.getOrNull()
            ?: return err("网址格式不对", "Bad URL format")
        if (!"https".equals(uri.scheme, true))
            return err("只支持 https 网址（登录页不能走明文）", "Only https URLs are supported")
        if (uri.rawUserInfo != null)
            return err("网址不能带账号密码", "URL must not contain credentials")
        if (uri.port != -1 && uri.port != 443)
            return err("只支持 443 端口", "Only port 443 is supported")
        val host = uri.host?.lowercase(Locale.ROOT)
            ?: return err("网址缺少域名", "URL has no host")
        if (isPrivateHost(host))
            return err("不能用本机/内网地址", "Local/private addresses are not allowed")
        if (!host.contains('.') || host.startsWith(".") || host.endsWith(".") ||
            host.contains("..") || host.any { it !in 'a'..'z' && it !in '0'..'9' && it != '-' && it != '.' }
        ) return err("域名格式不对", "Bad host name")
        val path = uri.rawPath?.takeIf { it.isNotEmpty() && it != "/" } ?: ""
        if (path.length > 512) return err("网址路径太长", "URL path is too long")
        // 规范化：小写 host、去尾斜杠、丢 query/片段（登录参数不落盘）
        val cleanPath = path.trimEnd('/')
        return Result.Ok("https://$host$cleanPath", host)
    }

    private fun err(zh: String, en: String) = Result.Error(L.t(zh, en))

    fun isPrivateHost(host: String): Boolean {
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".lan") ||
            host.endsWith(".internal") || host.endsWith(".home")
        ) return true
        // IPv4 字面量：只拒私网/回环/链路本地，公网 IP 域名形也要求含点已在上层查
        val parts = host.split(".")
        if (parts.size == 4 && parts.all { it.toIntOrNull() != null }) {
            val a = parts[0].toInt(); val b = parts[1].toInt()
            if (parts.any { it.toInt() !in 0..255 }) return true
            return a == 10 || a == 127 || a == 0 ||
                (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
                (a == 169 && b == 254) || (a == 100 && b in 64..127)
        }
        if (host.contains(':')) return true // IPv6 字面量一律拒，防绕过
        return false
    }
}

/**
 * 登录判定分站点（1.8.0）：宁可未知，不说假话。
 * - 落在站点明确登录路径 → LOGGED_OUT（标回未登录）
 * - 预置站落在非登录页且有会话类 Cookie → LOGGED_IN
 * - 自定义站不自动标已登录（UNKNOWN），靠长按手动标记
 * - 异域页面（OAuth 跳转中）→ UNKNOWN，不误伤
 */
object SiteRules {
    enum class Verdict { LOGGED_IN, LOGGED_OUT, UNKNOWN }

    /** 通用登录路径特征（Muse 沿用 1.7.17 同一套判断）。 */
    fun isLoginPath(path: String?): Boolean {
        val p = (path ?: "").lowercase(Locale.ROOT)
        return p.contains("login") || p.contains("signin") ||
            p.contains("sign-in") || p.contains("auth")
    }

    private fun presetLoginPath(presetName: String, path: String): Boolean {
        val p = path.lowercase(Locale.ROOT)
        return when (presetName) {
            "Claude" -> p.startsWith("/login") || isLoginPath(p)
            "ChatGPT" -> p.startsWith("/auth") || isLoginPath(p)
            "Gemini" -> p.contains("signin") || p.contains("sign-in")
            else -> isLoginPath(p) // Muse
        }
    }

    /** 预置站会话 Cookie 名特征（只看名字，不碰值）。Muse 沿用旧行为：任意 Cookie。 */
    private fun hasSessionCookie(presetName: String, cookieNames: Set<String>): Boolean {
        if (cookieNames.isEmpty()) return false
        return when (presetName) {
            "ChatGPT" -> cookieNames.any { "session-token" in it }
            "Claude" -> cookieNames.any { "sessionkey" in it.replace("-", "").replace("_", "") }
            "Gemini" -> cookieNames.any { it == "sid" || "__secure-1psid" in it || "__secure-3psid" in it }
            else -> true // Muse：非登录页+任意 Cookie（1.7.17 行为不变）
        }
    }

    /**
     * @param cookieNames 当前站点 Cookie 名集合（小写），只用于判定有无会话
     */
    fun verdict(siteUrl: String, pageUrl: String?, cookieNames: Set<String>): Verdict {
        val uri = pageUrl?.let { runCatching { URI.create(it) }.getOrNull() }
            ?: return Verdict.UNKNOWN
        if (!"https".equals(uri.scheme, true)) return Verdict.UNKNOWN
        if (!Site.isSiteHost(siteUrl, uri.host)) return Verdict.UNKNOWN
        val path = uri.rawPath ?: "/"
        val preset = Site.presetFor(siteUrl)
        if (preset == null) {
            // 自定义站：只在明确登录路径标未登录，绝不自动标已登录
            return if (isLoginPath(path)) Verdict.LOGGED_OUT else Verdict.UNKNOWN
        }
        if (presetLoginPath(preset.name, path)) return Verdict.LOGGED_OUT
        if (preset.name == "Gemini" && !path.startsWith("/app")) return Verdict.UNKNOWN
        return if (hasSessionCookie(preset.name, cookieNames)) Verdict.LOGGED_IN
        else Verdict.UNKNOWN
    }
}
