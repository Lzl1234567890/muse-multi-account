package com.lzl.musemulti.ui

import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.appcompat.app.AppCompatActivity
import com.lzl.musemulti.data.AccountRepository
import com.lzl.musemulti.web.MuseWebView
import java.io.File

/**
 * 在被删账号自己的进程中清除其全部 Web 数据，然后才删除元数据、释放槽位。
 *
 * 顺序保证隔离：清除（含删除 app_webview_acc<slot> 目录）完成前，
 * 元数据仍在、槽位不释放，新账号不可能复用未清干净的目录。
 * 清除后杀掉本进程，避免已初始化的 WebView 引擎把数据写回。
 */
abstract class ClearAccountActivity : AppCompatActivity() {

    abstract val slot: Int

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repository = AccountRepository(this)
        val accountId = intent.getStringExtra(AccountActivity.EXTRA_ACCOUNT_ID)
        val account = repository.list().firstOrNull { it.id == accountId && it.slot == slot }

        if (account != null) {
            clearWebData()
            repository.remove(account.id)
        }
        startActivity(Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_DELETED_NAME, account?.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
        // 本进程的 WebView 引擎状态已随账号作废，直接结束进程。
        Process.killProcess(Process.myPid())
    }

    private fun clearWebData() {
        // 先用官方 API 清：Cookie、WebStorage（LocalStorage/IndexedDB 等）、缓存。
        val webView = MuseWebView.create(this)
        webView.clearCache(true)
        webView.clearHistory()
        webView.clearFormData()
        webView.clearSslPreferences()
        CookieManager.getInstance().apply {
            removeAllCookies(null)
            flush()
        }
        WebStorage.getInstance().deleteAllData()
        webView.destroy()

        // 再物理删除该槽位的 WebView 数据目录（app_webview_acc<slot>），双保险。
        val suffix = "acc$slot"
        listOf(
            File(dataDir, "app_webview_$suffix"),
            File(cacheDir, "WebView"),
            File(codeCacheDir, "WebView")
        ).forEach { dir ->
            if (dir.exists()) dir.deleteRecursively()
        }
    }
}
