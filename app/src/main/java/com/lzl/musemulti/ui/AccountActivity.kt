package com.lzl.musemulti.ui

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.Environment
import android.os.Message
import android.view.View
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.lzl.musemulti.R
import com.lzl.musemulti.data.Account
import com.lzl.musemulti.data.AccountRepository
import com.lzl.musemulti.web.MuseWebView

/**
 * 单个账号的浏览界面，运行在该账号的独立进程 :acc<slot> 中。
 * 左侧抽屉为账号列表（宽屏时抽屉常开逻辑由 DrawerLayout 统一处理，窄屏滑动/按钮打开），
 * 右侧为本账号 Profile 的 WebView。切换账号 = 启动另一槽位的 Activity（另一进程），
 * 绝不在同一 WebView 里换 Cookie。
 */
abstract class AccountActivity : AppCompatActivity() {

    abstract val slot: Int

    private lateinit var repository: AccountRepository
    private lateinit var drawer: DrawerLayout
    private lateinit var webView: WebView
    private lateinit var progress: ProgressBar
    private lateinit var errorView: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var accountList: ListView
    private var accounts: List<Account> = emptyList()
    private var current: Account? = null
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        fileChooserCallback?.onReceiveValue(uris)
        fileChooserCallback = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_account)
        repository = AccountRepository(this)
        drawer = findViewById(R.id.drawer)
        progress = findViewById(R.id.progress)
        errorView = findViewById(R.id.error_view)
        titleView = findViewById(R.id.title)
        accountList = findViewById(R.id.account_list)

        val accountId = intent.getStringExtra(EXTRA_ACCOUNT_ID)
        accounts = repository.list()
        // 必须 ID 与槽号同时对上：旧任务在槽位被删后复用给新账号时恢复，
        // 只按槽号选会误开新账号的会话。ID 缺失或不匹配一律回主界面。
        current = accounts.firstOrNull { it.id == accountId && it.slot == slot }
        if (current == null) {
            // 账号已被删除或槽位已复用（例如进程回收后从旧任务恢复）：回主界面，不误开他人 Profile。
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        repository.touch(current!!.id)
        titleView.text = current!!.name

        setupWebView()
        setupDrawer()
        findViewById<View>(R.id.btn_menu).setOnClickListener { drawer.openDrawer(GravityCompat.START) }
        findViewById<View>(R.id.btn_refresh).setOnClickListener { webView.reload() }
        findViewById<View>(R.id.btn_home).setOnClickListener { webView.loadUrl(MuseWebView.HOME_URL) }
        findViewById<View>(R.id.btn_retry).setOnClickListener {
            errorView.visibility = View.GONE
            webView.reload()
        }
        findViewById<View>(R.id.btn_add).setOnClickListener { showAddDialog() }
        listOf(R.id.btn_menu, R.id.btn_home, R.id.btn_refresh, R.id.btn_add, R.id.btn_retry)
            .forEach { GlassUi.pressScale(findViewById(it)) }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    drawer.isDrawerOpen(GravityCompat.START) -> drawer.closeDrawer(GravityCompat.START)
                    webView.canGoBack() -> webView.goBack()
                    else -> {
                        startActivity(Intent(this@AccountActivity, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
                        finish()
                    }
                }
            }
        })

        // 保活：进程还在时 Activity 不重建、页面原样保留（见 onPause 不暂停 WebView）。
        // 只有进程被系统回收后才走到这里：先恢复历史栈，失败则回到上次页面而非首页，
        // 避免登录/验证码流程被打回起点。
        if (savedInstanceState != null) {
            // restoreState 后页面异步恢复，url 此刻可能为空，不能再叠加 loadUrl 冲掉恢复。
            if (webView.restoreState(savedInstanceState) == null) {
                webView.loadUrl(lastUrl() ?: MuseWebView.HOME_URL)
            }
        } else {
            webView.loadUrl(lastUrl() ?: MuseWebView.HOME_URL)
        }
    }

    private fun setupDrawer() {
        refreshAccountList()
        accountList.setOnItemClickListener { _, _, position, _ ->
            val target = accounts[position]
            drawer.closeDrawer(GravityCompat.START)
            if (target.id != current?.id) openAccount(target)
        }
        accountList.setOnItemLongClickListener { _, _, position, _ ->
            showDeleteDialog(accounts[position])
            true
        }
    }

    private fun refreshAccountList() {
        accounts = repository.list()
        accountList.adapter = AccountListAdapter(this, accounts, current?.id)
    }

    private fun openAccount(account: Account) {
        val cls = Class.forName("com.lzl.musemulti.ui.Acc${account.slot}Activity")
        startActivity(Intent(this, cls)
            .putExtra(EXTRA_ACCOUNT_ID, account.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        // 当前账号进程保留在后台，系统内存不足时自行回收；登录态已落盘，回收不丢。
    }

    private fun showAddDialog() = Dialogs.showAdd(this, repository) { refreshAccountList(); openAccount(it) }

    private fun showDeleteDialog(account: Account) {
        Dialogs.showDelete(this, account) {
            // 清除必须在该账号自己的进程里做（CookieManager 是进程级的）。
            val cls = Class.forName("com.lzl.musemulti.ui.Clear${account.slot}Activity")
            startActivity(Intent(this, cls)
                .putExtra(EXTRA_ACCOUNT_ID, account.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            if (account.id == current?.id) finish()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView = MuseWebView.create(this)
        // 插到最底层，错误提示层（布局中已声明）保持在上层可点击。
        findViewById<android.widget.FrameLayout>(R.id.web_container).addView(webView, 0)
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                return when (url.scheme?.lowercase()) {
                    "http", "https" -> false // 站内与 OAuth 跳转留在本 Profile
                    "about", "data", "blob" -> false
                    else -> {
                        // 外部 App 链接（tel:/mailto:/intent: 等）交给系统；危险 scheme 直接拦截。
                        if (url.scheme in listOf("file", "content", "javascript")) {
                            true
                        } else {
                            runCatching { startActivity(Intent(Intent.ACTION_VIEW, url)) }
                            true
                        }
                    }
                }
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                progress.visibility = View.VISIBLE
                errorView.visibility = View.GONE
            }

            override fun onPageFinished(view: WebView, url: String?) {
                progress.visibility = View.GONE
                CookieManager.getInstance().flush() // 登录态及时落盘，进程被杀不丢
                saveLastUrl(url)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    progress.visibility = View.GONE
                    errorView.visibility = View.VISIBLE
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                // 渲染进程被系统回收：重建 WebView 并回到上次页面，登录态在磁盘上不丢，
                // 返回 true 阻止系统直接杀掉整个 App 进程。
                val container = findViewById<android.widget.FrameLayout>(R.id.web_container)
                container.removeView(view)
                view.destroy()
                setupWebView()
                webView.loadUrl(lastUrl() ?: MuseWebView.HOME_URL)
                return true
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel() // 绝不忽略 SSL 错误继续加载
                Toast.makeText(this@AccountActivity, "证书校验失败，已停止加载", Toast.LENGTH_LONG).show()
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.progress = newProgress
                progress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
            }

            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams
            ): Boolean {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = callback
                return runCatching {
                    fileChooserLauncher.launch(params.createIntent())
                    true
                }.getOrElse {
                    fileChooserCallback = null
                    false
                }
            }

            override fun onCreateWindow(
                view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message
            ): Boolean {
                // 弹窗 WebView 与主 WebView 同进程，共享本账号 Profile。
                val popup = MuseWebView.create(this@AccountActivity)
                val dialog = AlertDialog.Builder(this@AccountActivity)
                    .setView(popup)
                    .setNegativeButton("关闭") { _, _ -> popup.destroy() }
                    .create()
                popup.webChromeClient = object : WebChromeClient() {
                    override fun onCloseWindow(window: WebView) {
                        dialog.dismiss()
                        window.destroy()
                    }
                }
                popup.webViewClient = WebViewClient()
                dialog.show()
                (resultMsg.obj as WebView.WebViewTransport).webView = popup
                resultMsg.sendToTarget()
                return true
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                request.deny() // 未声明摄像头/麦克风权限，一律拒绝
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String, callback: GeolocationPermissions.Callback
            ) {
                callback.invoke(origin, false, false)
            }
        }
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            runCatching {
                val uri = Uri.parse(url)
                // 只下载 http/https；不手工附带 Cookie：系统下载器会把请求头
                // 存入下载数据库并在重定向时原样重发，跨域跳转会把登录凭据
                // 带给其他域名。需鉴权的文件请用网站给的短期下载链接。
                require(uri.scheme == "https" || uri.scheme == "http") { "不支持的下载地址" }
                val request = DownloadManager.Request(uri).apply {
                    setMimeType(mimeType)
                    addRequestHeader("User-Agent", userAgent)
                    setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    setDestinationInExternalPublicDir(
                        Environment.DIRECTORY_DOWNLOADS,
                        android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType)
                    )
                }
                (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
                Toast.makeText(this, "已开始下载", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(this, "下载失败", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::webView.isInitialized) {
            webView.onResume()
            webView.resumeTimers()
        }
        if (::accountList.isInitialized) refreshAccountList()
    }

    override fun onPause() {
        // 关键保活：切后台（去邮箱看验证码）时不调用 webView.onPause()/pauseTimers()，
        // 页面 JS、倒计时和登录流程继续跑，回来原样继续，不重载、不掉流程。
        // 只把 Cookie 落盘并记下当前页，防进程被系统回收后无处恢复。
        if (::webView.isInitialized) {
            CookieManager.getInstance().flush()
            saveLastUrl(webView.url)
        }
        super.onPause()
    }

    override fun onTrimMemory(level: Int) {
        // 不清缓存、不销毁 WebView：内存紧张时宁可让系统回收整个进程，
        // 也不主动把页面状态弄丢。
        super.onTrimMemory(level)
    }

    private fun saveLastUrl(url: String?) {
        // 只记 muse.ai 的路径（不存 query，避免把验证码/令牌类参数落盘）。
        val uri = url?.let { Uri.parse(it) } ?: return
        if (uri.scheme != "https") return
        val host = uri.host ?: return
        val authHost = host == "muse.ai" || host.endsWith(".muse.ai") ||
            host == "accounts.google.com" || host.startsWith("auth.") ||
            host.startsWith("login.") || host.contains(".auth.")
        if (!authHost) return
        val clean = "https://$host${uri.path ?: "/"}"
        // 按槽位拆分文件存储（AccountState），多进程互不覆盖。
        com.lzl.musemulti.data.AccountState.saveLastUrl(this, slot, clean)
    }

    private fun lastUrl(): String? =
        com.lzl.musemulti.data.AccountState.lastUrl(this, slot)

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::webView.isInitialized) webView.saveState(outState)
    }

    override fun onDestroy() {
        if (::webView.isInitialized) {
            (webView.parent as? android.view.ViewGroup)?.removeView(webView)
            webView.destroy()
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_ACCOUNT_ID = "account_id"
    }
}
