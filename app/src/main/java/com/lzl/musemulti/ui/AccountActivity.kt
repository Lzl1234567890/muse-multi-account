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
import android.widget.EditText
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
import com.lzl.musemulti.data.NameValidator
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
        current = accounts.firstOrNull { it.id == accountId }
            ?: accounts.firstOrNull { it.slot == slot }
        if (current == null) {
            // 账号已被删除（例如进程回收后从任务栈恢复）：回主界面，不误开空 Profile。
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

        if (savedInstanceState == null) {
            webView.loadUrl(MuseWebView.HOME_URL)
        } else {
            webView.restoreState(savedInstanceState)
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
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        // 当前账号进程保留在后台，系统内存不足时自行回收；登录态已落盘，回收不丢。
    }

    private fun showAddDialog() {
        val input = EditText(this).apply {
            hint = "账号名称（仅本地区分）"
            setSingleLine()
        }
        AlertDialog.Builder(this)
            .setTitle("添加账号")
            .setView(input)
            .setPositiveButton("添加") { _, _ ->
                when (val r = NameValidator.validate(input.text.toString())) {
                    is NameValidator.Result.Error ->
                        Toast.makeText(this, r.message, Toast.LENGTH_SHORT).show()
                    is NameValidator.Result.Ok -> {
                        val created = repository.add(r.name)
                        if (created == null) {
                            Toast.makeText(this, "最多 ${Account.MAX_ACCOUNTS} 个账号", Toast.LENGTH_LONG).show()
                        } else {
                            refreshAccountList()
                            openAccount(created)
                        }
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showDeleteDialog(account: Account) {
        AlertDialog.Builder(this)
            .setTitle("删除账号「${account.name}」？")
            .setMessage("将清除该账号在本机保存的登录态和全部 Web 数据，其他账号不受影响。此操作不可恢复。")
            .setPositiveButton("删除") { _, _ ->
                // 清除必须在该账号自己的进程里做（CookieManager 是进程级的）。
                val cls = Class.forName("com.lzl.musemulti.ui.Clear${account.slot}Activity")
                startActivity(Intent(this, cls)
                    .putExtra(EXTRA_ACCOUNT_ID, account.id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                if (account.id == current?.id) finish()
            }
            .setNegativeButton("取消", null)
            .show()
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
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    progress.visibility = View.GONE
                    errorView.visibility = View.VISIBLE
                }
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
                val request = DownloadManager.Request(Uri.parse(url)).apply {
                    setMimeType(mimeType)
                    addRequestHeader("User-Agent", userAgent)
                    // 下载请求带上本 Profile 的 Cookie，否则需登录的文件会失败。
                    CookieManager.getInstance().getCookie(url)?.let {
                        addRequestHeader("Cookie", it)
                    }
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
        if (::webView.isInitialized) webView.onResume()
        if (::accountList.isInitialized) refreshAccountList()
    }

    override fun onPause() {
        if (::webView.isInitialized) {
            webView.onPause()
            CookieManager.getInstance().flush()
        }
        super.onPause()
    }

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
