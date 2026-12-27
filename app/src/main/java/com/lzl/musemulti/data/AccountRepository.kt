package com.lzl.musemulti.data

import android.content.Context
import android.net.Uri
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject

/** 任意进程均可调用的账号仓库客户端，实际读写经 ContentProvider 在主进程完成。 */
class AccountRepository(context: Context) {
    private val resolver = context.applicationContext.contentResolver
    private val uri: Uri = Uri.parse("content://${AccountProvider.AUTHORITY}")

    fun list(): List<Account> {
        val json = resolver.call(uri, AccountProvider.METHOD_LIST, null, null)
            ?.getString(AccountProvider.KEY_JSON) ?: return emptyList()
        val arr = JSONArray(json)
        return List(arr.length()) { Account.fromJson(arr.getJSONObject(it)) }
    }

    /** 成功返回新账号；槽位已满返回 null。 */
    fun add(name: String): Account? {
        val extras = Bundle().apply { putString(AccountProvider.KEY_NAME, name) }
        val result = resolver.call(uri, AccountProvider.METHOD_ADD, null, extras) ?: return null
        if (result.containsKey(AccountProvider.KEY_ERROR)) return null
        val json = result.getString(AccountProvider.KEY_JSON) ?: return null
        return Account.fromJson(JSONObject(json))
    }

    fun remove(id: String) {
        val extras = Bundle().apply { putString(AccountProvider.KEY_ID, id) }
        resolver.call(uri, AccountProvider.METHOD_REMOVE, null, extras)
    }

    fun touch(id: String) {
        val extras = Bundle().apply { putString(AccountProvider.KEY_ID, id) }
        resolver.call(uri, AccountProvider.METHOD_TOUCH, null, extras)
    }
}
