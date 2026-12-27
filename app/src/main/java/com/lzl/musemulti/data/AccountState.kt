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
 * 旧版 account_state 只做一次性迁移读取，之后不再写入。
 * 迁移标记 migrated 防止删号后又从旧文件把已删账号的 last_url 读回来。
 */
object AccountState {

    private const val LEGACY = "account_state"
    private const val KEY_INTRO_SEEN = "intro_seen"
    private const val KEY_LAST_URL = "last_url"
    private const val KEY_MIGRATED = "migrated"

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
        mainPrefs(context).edit().putBoolean(KEY_INTRO_SEEN, true).commit()
    }

    // ---- 槽位进程：本账号上次页面 ----

    fun saveLastUrl(context: Context, slot: Int, url: String) {
        slotPrefs(context, slot).edit()
            .putString(KEY_LAST_URL, url)
            .putBoolean(KEY_MIGRATED, true)
            .commit() // 同步落盘，进程被杀不丢
    }

    fun lastUrl(context: Context, slot: Int): String? {
        val prefs = slotPrefs(context, slot)
        prefs.getString(KEY_LAST_URL, null)?.let { return it }
        if (prefs.getBoolean(KEY_MIGRATED, false)) return null
        // 首次升级：从旧共享文件迁移本槽位的值，之后不再读旧文件。
        val legacy = legacyPrefs(context).getString("last_url_$slot", null)
        prefs.edit().apply {
            if (legacy != null) putString(KEY_LAST_URL, legacy)
            putBoolean(KEY_MIGRATED, true)
        }.commit()
        return legacy
    }

    /** 删号时清本槽位状态；置迁移标记，防槽位复用后读回旧账号地址。 */
    fun clearSlot(context: Context, slot: Int) {
        slotPrefs(context, slot).edit()
            .remove(KEY_LAST_URL)
            .putBoolean(KEY_MIGRATED, true)
            .commit()
    }
}
