package com.lzl.musemulti.ui

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.appcompat.app.AppCompatActivity
import com.lzl.musemulti.data.AccountRepository
import com.lzl.musemulti.data.AccountState
import com.lzl.musemulti.web.MuseWebView
import java.io.File

/**
 * 在被删账号自己的进程中清除其全部 Web 数据，验证干净后才删除元数据、释放槽位。
 *
 * 顺序保证隔离：
 * 1. 等 removeAllCookies 的完成回调（异步接口，不能发完就当清完）；
 * 2. 物理删除 app_webview_acc<slot> 目录并验证目录确实不存在；
 * 3. 两步都确认后才删索引记录、释放槽位。
 * 任一步失败：保留账号记录、槽位不释放，回主界面提示重试，
 * 绝不让新账号复用没清干净的目录串到旧会话。
 * 结束后杀掉本进程，避免已初始化的 WebView 引擎把数据写回。
 */
abstract class ClearAccountActivity : AppCompatActivity() {

    abstract val slot: Int

    private var finished = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repository = AccountRepository(this)
        val accountId = intent.getStringExtra(AccountActivity.EXTRA_ACCOUNT_ID)
        val account = repository.list().firstOrNull { it.id == accountId && it.slot == slot }

        if (account == null) {
            // 账号不存在或索引异常：什么都不删，回主界面（索引异常会在那里提示）。
            finishToMain(deletedName = null, failedName = null)
            return
        }

        // 先用官方 API 清：WebStorage（LocalStorage/IndexedDB 等）、缓存。
        val webView = MuseWebView.create(this)
        webView.clearCache(true)
        webView.clearHistory()
        webView.clearFormData()
        webView.clearSslPreferences()
        WebStorage.getInstance().deleteAllData()
        webView.destroy()

        // Cookie 清除是异步的：等回调确认完成，超时则按失败处理（不释放槽位）。
        // 回调参数只表示「是否实际移除了 Cookie」：原本就没有 Cookie 的空账号
        // 完成时也返回 false，不能当失败，否则空账号永远删不掉。
        val handler = Handler(Looper.getMainLooper())
        val timeout = Runnable { onCookiesCleared(repository, account.id, account.name, cookieDone = false) }
        handler.postDelayed(timeout, COOKIE_CLEAR_TIMEOUT_MS)
        CookieManager.getInstance().removeAllCookies {
            handler.removeCallbacks(timeout)
            CookieManager.getInstance().flush()
            onCookiesCleared(repository, account.id, account.name, cookieDone = true)
        }
    }

    private fun onCookiesCleared(
        repository: AccountRepository,
        accountId: String,
        accountName: String,
        cookieDone: Boolean
    ) {
        if (finished) return
        // 物理删除该槽位的 WebView 数据目录，并验证删除结果。
        val dataDirFile = File(dataDir, "app_webview_acc$slot")
        val dirGone = deleteAndVerify(dataDirFile)
        // 共享缓存目录只做尽力清理，不作为释放槽位的判据（不含登录态）。
        deleteAndVerify(File(cacheDir, "WebView"))
        deleteAndVerify(File(codeCacheDir, "WebView"))

        if (cookieDone && dirGone && repository.remove(accountId)) {
            AccountState.clearSlot(this, slot)
            finishToMain(deletedName = accountName, failedName = null)
        } else {
            // 清除未验证通过：保留账号与槽位，提示重试，防新账号串旧会话。
            finishToMain(deletedName = null, failedName = accountName)
        }
    }

    /** 删除目录并确认不存在；文件被占用时短暂重试。 */
    private fun deleteAndVerify(dir: File): Boolean {
        if (!dir.exists()) return true
        repeat(3) {
            dir.deleteRecursively()
            if (!dir.exists()) return true
            Thread.sleep(150)
        }
        return !dir.exists()
    }

    private fun finishToMain(deletedName: String?, failedName: String?) {
        if (finished) return
        finished = true
        startActivity(Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_DELETED_NAME, deletedName)
            .putExtra(MainActivity.EXTRA_DELETE_FAILED_NAME, failedName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
        // 本进程的 WebView 引擎状态已随账号作废，直接结束进程。
        Process.killProcess(Process.myPid())
    }

    companion object {
        private const val COOKIE_CLEAR_TIMEOUT_MS = 5_000L
    }
}
