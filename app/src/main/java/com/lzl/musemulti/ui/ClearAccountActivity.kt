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
import com.lzl.musemulti.data.OpenLog
import com.lzl.musemulti.data.SlotOwner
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
        val account = try {
            repository.list().firstOrNull { it.id == accountId && it.slot == slot }
        } catch (e: Exception) {
            OpenLog.log(this, "acc$slot clearLookupFail ${e.javaClass.simpleName}")
            null
        }

        if (account == null) {
            // 账号不存在或索引异常：什么都不删，回主界面（索引异常会在那里提示）。
            finishToMain(deletedName = null, failedName = null)
            return
        }
        val handler = Handler(Looper.getMainLooper())
        val timeout = Runnable {
            if (!finished && !isFinishing && !isDestroyed) {
                finishToMain(deletedName = null, failedName = account.name)
            }
        }
        try {
            // 归属不符或独立 WebView 初始化失败时，绝不清理默认目录。
            check(SlotOwner.verify(this, account))
            val webView = MuseWebView.create(this)
            try {
                webView.clearCache(true)
                webView.clearHistory()
                webView.clearFormData()
                webView.clearSslPreferences()
            } finally {
                webView.destroy()
            }

            val cookies = CookieManager.getInstance()
            check(handler.postDelayed(timeout, COOKIE_CLEAR_TIMEOUT_MS))
            cookies.removeAllCookies {
                if (finished || isFinishing || isDestroyed) return@removeAllCookies
                handler.removeCallbacks(timeout)
                // 回调值为 false 也可能只是原来就没有 Cookie，必须核验实际状态。
                val removed = try {
                    cookies.flush()
                    !cookies.hasCookies() && SlotOwner.verify(this, account) &&
                        clearProfile(repository, account.id)
                } catch (e: Exception) {
                    OpenLog.log(this, "acc$slot clearProfileFail ${e.javaClass.simpleName}")
                    false
                }
                if (removed) finishToMain(deletedName = account.name, failedName = null)
                else finishToMain(deletedName = null, failedName = account.name)
            }
        } catch (e: Exception) {
            handler.removeCallbacks(timeout)
            OpenLog.log(this, "acc$slot clearStartFail ${e.javaClass.simpleName}")
            finishToMain(deletedName = null, failedName = account.name)
        }
    }

    private fun clearProfile(repository: AccountRepository, accountId: String): Boolean {
        WebStorage.getInstance().deleteAllData()
        // 只清本槽位缓存目录，绝不删共享 WebView 目录。
        if (!deleteAndVerify(File(cacheDir, "webview_acc$slot"))) return false
        // 先同步清恢复地址并核验，再删账号记录。
        if (!AccountState.clearSlot(this, slot)) return false
        if (!deleteAndVerify(File(dataDir, "app_webview_acc$slot"))) return false
        return repository.remove(accountId)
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
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
        // 本进程的 WebView 引擎状态已随账号作废，直接结束进程。
        Process.killProcess(Process.myPid())
    }

    companion object {
        private const val COOKIE_CLEAR_TIMEOUT_MS = 5_000L
    }
}
