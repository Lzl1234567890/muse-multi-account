package com.lzl.musemulti.data

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import org.json.JSONArray
import java.io.File
import java.util.UUID

/**
 * 账号元数据的唯一读写入口，运行在主进程。
 *
 * 为什么用 ContentProvider：每个账号在独立进程中运行，SharedPreferences
 * 不支持多进程安全读写；Provider 的 call() 在主进程串行执行（此处再加锁），
 * 天然避免多进程并发写坏文件。数据只存本机 filesDir/accounts.json，
 * 内容仅为 id/名称/槽位/时间戳，不含任何登录凭据。
 *
 * 索引损坏处理（重要）：索引缺失/读失败/解析失败/校验不通过时，
 * 绝不当作「没有账号」从槽位 0 重新分配——旧槽位的 WebView 目录里
 * 可能还留着有效登录态，新账号会串到旧会话。此时暂停一切分配与写入，
 * 保留原文件供恢复，并把错误回给界面提示用户不要卸载/清数据。
 * 只有「索引不存在且磁盘上没有任何旧账号数据目录」才认定为首次安装。
 * 另外分配时跳过磁盘上残留旧数据目录的空槽位（删号未清干净的残留）。
 */
class AccountProvider : ContentProvider() {

    private val lock = Any()
    private val storeFile: File get() = File(context!!.filesDir, "accounts.json")

    private sealed interface LoadResult {
        data class Ok(val accounts: List<Account>) : LoadResult
        data class Corrupt(val reason: String) : LoadResult
    }

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        synchronized(lock) {
            val loaded = load()
            if (loaded is LoadResult.Corrupt) {
                // 异常暂停：不分配、不写入、不删除，保留现场。
                return errorBundle("账号索引异常（${loaded.reason}），已暂停添加/删除以防串号。请勿卸载或清除应用数据。")
            }
            val accounts = (loaded as LoadResult.Ok).accounts
            return when (method) {
                METHOD_LIST -> Bundle().apply {
                    putString(KEY_JSON, JSONArray().apply {
                        accounts.forEach { put(it.toJson()) }
                    }.toString())
                }
                METHOD_ADD -> {
                    val name = extras?.getString(KEY_NAME).orEmpty()
                    val slot = SlotAllocator.firstFreeSlot(
                        usedSlots = accounts.map { it.slot },
                        blockedSlots = orphanedSlots(accounts)
                    ) ?: return errorBundle(
                        if (accounts.size >= Account.MAX_ACCOUNTS)
                            "最多 ${Account.MAX_ACCOUNTS} 个账号"
                        else
                            "空闲槽位留有未清理的旧数据，已暂停分配以防串号"
                    )
                    val now = System.currentTimeMillis()
                    val account = Account(UUID.randomUUID().toString(), name, slot, now, now)
                    if (!save(accounts + account)) return errorBundle("保存账号索引失败，未添加")
                    Bundle().apply { putString(KEY_JSON, account.toJson().toString()) }
                }
                METHOD_REMOVE -> {
                    val id = extras?.getString(KEY_ID)
                    val remaining = accounts.filterNot { it.id == id }
                    if (remaining.size == accounts.size) {
                        errorBundle("要删除的账号不存在")
                    } else if (!save(remaining)) {
                        errorBundle("保存账号索引失败，账号未删除")
                    } else {
                        Bundle().apply { putBoolean(KEY_OK, true) }
                    }
                }
                METHOD_TOUCH -> {
                    val id = extras?.getString(KEY_ID)
                    save(accounts.map {
                        if (it.id == id) it.copy(lastUsedAt = System.currentTimeMillis()) else it
                    })
                    Bundle()
                }
                else -> errorBundle("未知方法")
            }
        }
    }

    private fun errorBundle(message: String) =
        Bundle().apply { putString(KEY_ERROR, message) }

    /** 磁盘上留有旧 WebView 数据、但索引里没人占的槽位。 */
    private fun orphanedSlots(accounts: List<Account>): Set<Int> {
        val used = accounts.map { it.slot }.toSet()
        val dataDir = context!!.dataDir
        return (0 until Account.MAX_ACCOUNTS)
            .filter { it !in used }
            .filter { slot ->
                val dir = File(dataDir, "app_webview_acc$slot")
                dir.exists() && (dir.walkTopDown().any { it.isFile && it.length() > 0 })
            }
            .toSet()
    }

    private fun load(): LoadResult {
        val f = storeFile
        if (!f.exists()) {
            // 索引不存在：只有磁盘上也没有任何旧账号数据时才是首次安装；
            // 有旧数据目录却没索引 = 索引丢失，暂停分配防复用旧槽位。
            val hasOldData = orphanedSlots(emptyList()).isNotEmpty() ||
                File(f.parentFile, "accounts.json.bak").exists()
            return if (hasOldData) LoadResult.Corrupt("索引文件丢失但旧账号数据还在")
            else LoadResult.Ok(emptyList())
        }
        val text = runCatching { f.readText() }
            .getOrElse { return LoadResult.Corrupt("索引文件读取失败") }
        val accounts = runCatching {
            val arr = JSONArray(text)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                // 必要字段必须齐全且类型正确，缺字段即损坏，不用默认值糊弄。
                Account(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    slot = o.getInt("slot"),
                    createdAt = o.getLong("createdAt"),
                    lastUsedAt = o.getLong("lastUsedAt")
                )
            }.sortedBy { it.slot }
        }.getOrElse { return LoadResult.Corrupt("索引文件解析失败") }
        IndexValidator.validate(accounts)?.let { return LoadResult.Corrupt(it) }
        return LoadResult.Ok(accounts)
    }

    /** 原子写并保留上一版备份；写失败返回 false，调用方不得假装成功。 */
    private fun save(accounts: List<Account>): Boolean {
        val arr = JSONArray().apply { accounts.forEach { put(it.toJson()) } }
        val text = arr.toString()
        val tmp = File(storeFile.parentFile, "accounts.json.tmp")
        val bak = File(storeFile.parentFile, "accounts.json.bak")
        return runCatching {
            tmp.writeText(text)
            if (storeFile.exists()) storeFile.copyTo(bak, overwrite = true)
            if (!tmp.renameTo(storeFile)) {
                storeFile.writeText(text)
                tmp.delete()
            }
            // 写后回读校验，确认落盘内容可解析且与预期一致。
            val reread = JSONArray(storeFile.readText())
            reread.length() == accounts.size
        }.getOrDefault(false)
    }

    // 本 Provider 只用 call()，其余 CRUD 不对外提供。
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?): Int = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?): Int = 0

    companion object {
        const val AUTHORITY = "com.lzl.musemulti.accounts"
        const val METHOD_LIST = "list"
        const val METHOD_ADD = "add"
        const val METHOD_REMOVE = "remove"
        const val METHOD_TOUCH = "touch"
        const val KEY_JSON = "json"
        const val KEY_NAME = "name"
        const val KEY_ID = "id"
        const val KEY_ERROR = "error"
        const val KEY_OK = "ok"
    }
}
