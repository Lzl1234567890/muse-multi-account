package com.lzl.musemulti.data

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * 账号元数据的唯一读写入口，运行在主进程。
 *
 * 为什么用 ContentProvider：每个账号在独立进程中运行，SharedPreferences
 * 不支持多进程安全读写；Provider 的 call() 在主进程串行执行（此处再加锁），
 * 天然避免多进程并发写坏文件。数据只存本机 filesDir/accounts.json，
 * 内容仅为 id/名称/槽位/时间戳，不含任何登录凭据。
 */
class AccountProvider : ContentProvider() {

    private val lock = Any()
    private val storeFile: File get() = File(context!!.filesDir, "accounts.json")

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        synchronized(lock) {
            return when (method) {
                METHOD_LIST -> Bundle().apply {
                    putString(KEY_JSON, JSONArray().apply {
                        load().forEach { put(it.toJson()) }
                    }.toString())
                }
                METHOD_ADD -> {
                    val name = extras?.getString(KEY_NAME).orEmpty()
                    val accounts = load().toMutableList()
                    val slot = SlotAllocator.firstFreeSlot(accounts.map { it.slot })
                        ?: return Bundle().apply { putString(KEY_ERROR, "最多 ${Account.MAX_ACCOUNTS} 个账号") }
                    val now = System.currentTimeMillis()
                    val account = Account(UUID.randomUUID().toString(), name, slot, now, now)
                    accounts += account
                    save(accounts)
                    Bundle().apply { putString(KEY_JSON, account.toJson().toString()) }
                }
                METHOD_REMOVE -> {
                    val id = extras?.getString(KEY_ID)
                    save(load().filterNot { it.id == id })
                    Bundle()
                }
                METHOD_TOUCH -> {
                    val id = extras?.getString(KEY_ID)
                    save(load().map {
                        if (it.id == id) it.copy(lastUsedAt = System.currentTimeMillis()) else it
                    })
                    Bundle()
                }
                else -> Bundle().apply { putString(KEY_ERROR, "未知方法") }
            }
        }
    }

    private fun load(): List<Account> {
        val f = storeFile
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText())
            List(arr.length()) { Account.fromJson(arr.getJSONObject(it)) }
                .sortedBy { it.slot }
        }.getOrDefault(emptyList())
    }

    private fun save(accounts: List<Account>) {
        val arr = JSONArray().apply { accounts.forEach { put(it.toJson()) } }
        // 原子写：先写临时文件再 rename，避免进程被杀时写坏。
        val tmp = File(storeFile.parentFile, "accounts.json.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(storeFile)) {
            storeFile.writeText(arr.toString())
            tmp.delete()
        }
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
    }
}
