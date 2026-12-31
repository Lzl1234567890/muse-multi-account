package com.lzl.musemulti.data

import android.content.Context
import android.content.SharedPreferences

/**
 * 本地状态存储，按进程拆分文件。
 *
 * SharedPreferences 不支持多进程：以前主进程和 12 个账号进程共写同一个
 * account_state 文件，整文件重写会互相覆盖（lastUrl 丢失/恢复错乱、
 * intro_seen 被冲掉）。现在：
 * - 主进程只写 account_state_main（intro_seen）；
 * - 每个槽位进程只写 account_state_acc<slot>（本槽位 last_url）；
 * 同一文件永远只有一个进程写，互不干扰。
 *
 * 旧版 account_state 只做一次性迁移读取，之后不再写入新值；
 * 迁移成功后定点清掉对应旧键 last_url_<slot>，不让浏览路径留在旧文件里
 * （GPT 审查 07），删号时再补查一次。迁移标记 migrated 防止删号后
 * 又从旧文件把已删账号的 last_url 读回来。
 */
object AccountState {

    private const val LEGACY = "account_state"
    private const val KEY_INTRO_SEEN = "intro_seen"
    private const val KEY_INTRO_VERSION = "intro_version"
    private const val CURRENT_INTRO_VERSION = 8
    private const val KEY_LAST_URL = "last_url"
    private const val KEY_MIGRATED = "migrated"
    private const val KEY_OWNER = "resume_owner"
    private const val KEY_SITE_WARN = "site_warn_seen"

    private fun mainPrefs(context: Context): SharedPreferences =
        context.getSharedPreferences("account_state_main", Context.MODE_PRIVATE)

    private fun slotPrefs(context: Context, slot: Int): SharedPreferences =
        context.getSharedPreferences("account_state_acc$slot", Context.MODE_PRIVATE)

    private fun legacyPrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(LEGACY, Context.MODE_PRIVATE)

    // ---- 主进程：开场是否看过 ----

    fun introSeen(context: Context): Boolean {
        val prefs = mainPrefs(context)
        if (prefs.contains(KEY_INTRO_SEEN)) return prefs.getBoolean(KEY_INTRO_SEEN, false)
        // 一次性迁移旧文件里的值。
        val legacy = legacyPrefs(context).getBoolean(KEY_INTRO_SEEN, false)
        if (legacy) prefs.edit().putBoolean(KEY_INTRO_SEEN, true).commit()
        return legacy
    }

    fun setIntroSeen(context: Context) {
        mainPrefs(context).edit()
            .putBoolean(KEY_INTRO_SEEN, true)
            .putInt(KEY_INTRO_VERSION, CURRENT_INTRO_VERSION)
            .commit()
    }

    /** 已看过的引导版本；新版引导（hello+高亮指引）为 2，老用户升级后重播一次。 */
    fun introVersion(context: Context): Int =
        mainPrefs(context).getInt(KEY_INTRO_VERSION, 0)

    // ---- 槽位进程：本账号上次页面 ----

    /** 备用地址校验：只接受该账号站点的 HTTPS 主域/子域，去掉 query 与片段。 */
    fun safeRestoreUrl(value: String?, allowedHost: String = "muse.ai"): String? {
        if (value == null || value.length > 8192) return null
        val uri = runCatching { java.net.URI.create(value) }.getOrNull() ?: return null
        if (!"https".equals(uri.scheme, true) || uri.host == null ||
            uri.rawUserInfo != null || (uri.port != -1 && uri.port != 443)) return null
        val host = uri.host.lowercase(java.util.Locale.ROOT)
        val allowed = allowedHost.lowercase(java.util.Locale.ROOT)
        if (host != allowed && !host.endsWith(".$allowed")) return null
        val path = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
        if (path.length > 2048) return null
        return "https://$host$path"
    }

    fun saveLastUrl(context: Context, slot: Int, accountId: String, url: String,
                    allowedHost: String = "muse.ai") {
        val safe = safeRestoreUrl(url, allowedHost) ?: return
        slotPrefs(context, slot).edit()
            .putString(KEY_OWNER, accountId)
            .putString(KEY_LAST_URL, safe)
            .putBoolean(KEY_MIGRATED, true)
            .commit() // 同步落盘，进程被杀不丢
    }

    fun lastUrl(context: Context, slot: Int, accountId: String,
                allowedHost: String = "muse.ai"): String? {
        val prefs = slotPrefs(context, slot)
        val owner = prefs.getString(KEY_OWNER, null)
        if (owner != null && owner != accountId) {
            // 槽位已复用，不串旧页面；旧文件里的残留路径一并清掉。
            removeLegacyLastUrl(context, slot)
            return null
        }
        var value = prefs.getString(KEY_LAST_URL, null)
        if (value == null && owner == null && !prefs.getBoolean(KEY_MIGRATED, false)) {
            // 首次升级：从旧共享文件迁移本槽位的值，之后不再读旧文件。
            value = legacyPrefs(context).getString("last_url_$slot", null)
        }
        val clean = safeRestoreUrl(value, allowedHost)
        val committed = if (owner == null || (value != null && value != clean)) {
            prefs.edit().putBoolean(KEY_MIGRATED, true)
                .putString(KEY_OWNER, accountId)
                .putString(KEY_LAST_URL, clean).commit()
        } else true
        // 新状态落盘成功后才清旧键；新状态没写成时保留旧键供下次迁移。
        if (committed) removeLegacyLastUrl(context, slot)
        return clean
    }

    /** 定点删除旧共享文件里本槽位的 last_url_<slot>，保留其他槽位与 intro_seen。 */
    private fun removeLegacyLastUrl(context: Context, slot: Int): Boolean {
        val legacy = legacyPrefs(context)
        val key = "last_url_$slot"
        if (!legacy.contains(key)) return true
        return legacy.edit().remove(key).commit() && !legacy.contains(key)
    }

    // ---- 槽位进程：自定义站点首次打开的域名核对提醒（只弹一次） ----
    fun siteWarnSeen(context: Context, slot: Int, accountId: String): Boolean =
        slotPrefs(context, slot).getString(KEY_SITE_WARN, null) == accountId

    fun markSiteWarnSeen(context: Context, slot: Int, accountId: String) {
        slotPrefs(context, slot).edit().putString(KEY_SITE_WARN, accountId).commit()
    }

    /** 删号时清本槽位状态并补查旧键；置迁移标记，防槽位复用后读回旧账号地址。 */
    fun clearSlot(context: Context, slot: Int): Boolean {
        val cleared = slotPrefs(context, slot).edit()
            .remove(KEY_LAST_URL)
            .remove(KEY_OWNER)
            .putBoolean(KEY_MIGRATED, true)
            .commit()
        return cleared && removeLegacyLastUrl(context, slot)
    }
}
