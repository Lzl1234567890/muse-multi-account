package com.lzl.musemulti.data

import com.lzl.musemulti.ui.L
import android.content.Context
import android.net.Uri
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject

/** 任意进程均可调用的账号仓库客户端，实际读写经 ContentProvider 在主进程完成。 */
class AccountRepository(context: Context) {
    private val resolver = context.applicationContext.contentResolver
    private val uri: Uri = Uri.parse("content://${AccountProvider.AUTHORITY}")

    sealed interface ListResult {
        data class Ok(val accounts: List<Account>) : ListResult
        /** 索引异常：已暂停分配/写入，界面必须提示用户且不要当成「没有账号」。 */
        data class Error(val message: String) : ListResult
    }

    sealed interface AddResult {
        data class Ok(val account: Account) : AddResult
        data class Error(val message: String) : AddResult
    }

    fun listResult(): ListResult {
        val result = resolver.call(uri, AccountProvider.METHOD_LIST, null, null)
            ?: return ListResult.Error(L.t("账号服务无响应", "Account service not responding"))
        result.getString(AccountProvider.KEY_ERROR)?.let { return ListResult.Error(it) }
        val json = result.getString(AccountProvider.KEY_JSON)
            ?: return ListResult.Error(L.t("账号服务无响应", "Account service not responding"))
        val arr = JSONArray(json)
        return ListResult.Ok(List(arr.length()) { Account.fromJson(arr.getJSONObject(it)) })
    }

    fun list(): List<Account> = (listResult() as? ListResult.Ok)?.accounts ?: emptyList()

    fun addResult(name: String, siteUrl: String = Site.DEFAULT_URL,
                  siteName: String = Site.DEFAULT_NAME): AddResult {
        val extras = Bundle().apply {
            putString(AccountProvider.KEY_NAME, name)
            putString(AccountProvider.KEY_SITE_URL, siteUrl)
            putString(AccountProvider.KEY_SITE_NAME, siteName)
        }
        val result = resolver.call(uri, AccountProvider.METHOD_ADD, null, extras)
            ?: return AddResult.Error(L.t("账号服务无响应", "Account service not responding"))
        result.getString(AccountProvider.KEY_ERROR)?.let { return AddResult.Error(it) }
        val json = result.getString(AccountProvider.KEY_JSON)
            ?: return AddResult.Error(L.t("账号服务无响应", "Account service not responding"))
        return AddResult.Ok(Account.fromJson(JSONObject(json)))
    }

    /** 兼容旧调用：成功返回新账号，失败返回 null（新代码请用 addResult 拿错误原因）。 */
    fun add(name: String): Account? = (addResult(name) as? AddResult.Ok)?.account

    /** 返回是否真的从索引中删除成功；失败时槽位不得释放。 */
    fun remove(id: String): Boolean {
        val extras = Bundle().apply { putString(AccountProvider.KEY_ID, id) }
        val result = resolver.call(uri, AccountProvider.METHOD_REMOVE, null, extras) ?: return false
        return result.getBoolean(AccountProvider.KEY_OK, false)
    }

    fun update(id: String, note: String? = null, pinned: Boolean? = null,
               quota: String? = null, quotaReset: String? = null, proxy: String? = null, loggedIn: Boolean? = null): Boolean {
        val extras = Bundle().apply {
            putString(AccountProvider.KEY_ID, id)
            note?.let { putString(AccountProvider.KEY_NOTE, it) }
            pinned?.let { putBoolean(AccountProvider.KEY_PINNED, it) }
            quota?.let { putString(AccountProvider.KEY_QUOTA, it) }
            quotaReset?.let { putString(AccountProvider.KEY_QUOTA_RESET, it) }
            proxy?.let { putString(AccountProvider.KEY_PROXY, it) }
            loggedIn?.let { putBoolean(AccountProvider.KEY_LOGGED_IN, it) }
        }
        val result = resolver.call(uri, AccountProvider.METHOD_UPDATE, null, extras) ?: return false
        return result.getString(AccountProvider.KEY_ERROR) == null &&
            result.getBoolean(AccountProvider.KEY_OK, false)
    }

    /** 更新最近使用时间；返回是否保存成功，失败必须让调用方知道。 */
    fun touch(id: String): Boolean {
        val extras = Bundle().apply { putString(AccountProvider.KEY_ID, id) }
        val result = resolver.call(uri, AccountProvider.METHOD_TOUCH, null, extras)
            ?: return false
        return result.getString(AccountProvider.KEY_ERROR) == null &&
            result.getBoolean(AccountProvider.KEY_OK, false)
    }
}
