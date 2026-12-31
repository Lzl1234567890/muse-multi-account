package com.lzl.musemulti.ui

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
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
import com.lzl.musemulti.data.ExternalUrlPolicy
import com.lzl.musemulti.data.Site
import com.lzl.musemulti.data.SlotOwner
import com.lzl.musemulti.data.OpenLog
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
    private val downloads = AccountDownloads(this)
    private lateinit var progress: ProgressBar
    private lateinit var errorView: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var accountList: ListView
    private var accounts: List<Account> = emptyList()
    private var current: Account? = null
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var popupDialog: AlertDialog? = null
    private var popupView: WebView? = null
    private var commanderDone = false
    private var blocked = false // 已弹打不开原因：心跳不写，主界面靠 blocked 标记不重复弹
    private var pageStarted = false
    private var reopening = false

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        fileChooserCallback?.onReceiveValue(uris)
        fileChooserCallback = null
    }

    private var pendingMoveExport: ByteArray? = null
    private val moveExportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val bytes = pendingMoveExport; pendingMoveExport = null
        if (uri != null && bytes != null) {
            runCatching { contentResolver.openOutputStream(uri)?.use { it.write(bytes) } }
                .onSuccess {
                    Toast.makeText(this, L.t("搬家包已导出。别发聊天软件/云盘，导入完立刻删文件。",
                        "Move pack exported. Don't send it via chat/cloud; delete it right after importing."),
                        Toast.LENGTH_LONG).show()
                }
                .onFailure {
                    Toast.makeText(this, L.t("导出失败", "Export failed"), Toast.LENGTH_LONG).show()
                }
        }
        // 用户取消选文件：pendingMoveExport 已清空，不留残留。
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OpenLog.log(this, "acc$slot onCreate")
        // 全包裹（1.7.10）：onCreate 任何一步抛异常都弹明原因，
        // 绝不进程闪退装作点了没反应（旧版无弹窗弹回主界面）。
        runCatching { onCreateInternal(savedInstanceState) }.onFailure { e -> OpenLog.log(this, "acc$slot onCreateFail ${e.javaClass.name}: ${e.message}")
            runCatching {
                showOpenBlocked(L.t(
                    "账号页启动失败：${e.javaClass.simpleName} ${e.message ?: ""}\n截图发给作者定位；登录态不会丢。",
                    "Account page failed to start: ${e.javaClass.simpleName} ${e.message ?: ""}\nScreenshot this for the author; your login is safe."))
            }.onFailure {
                Toast.makeText(this, "启动失败 ${e.javaClass.simpleName}: ${e.message ?: ""}", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    private fun onCreateInternal(savedInstanceState: Bundle?) {
        setContentView(R.layout.activity_account)
        findViewById<TextView>(R.id.error_title).text = L.t("页面加载失败", "Page failed to load")
        findViewById<TextView>(R.id.error_desc).text =
            L.t("检查网络或梯子后重试，登录态不会丢", "Check your network or proxy and retry — your login is safe")
        findViewById<TextView>(R.id.btn_retry).text = L.t("重试", "Retry")
        findViewById<TextView>(R.id.drawer_title).text = L.t("账号", "Accounts")
        findViewById<TextView>(R.id.drawer_subtitle).text =
            L.t("点按切换 · 长按删除", "Tap to switch · Long-press to delete")
        findViewById<TextView>(R.id.btn_add).text = L.t("＋  添加账号", "＋  Add account")
        findViewById<TextView>(R.id.btn_export_move).text =
            L.t("导出搬家包（当前账号）", "Export move pack (this account)")
        repository = AccountRepository(this)
        drawer = findViewById(R.id.drawer)
        progress = findViewById(R.id.progress)
        errorView = findViewById(R.id.error_view)
        titleView = findViewById(R.id.title)
        accountList = findViewById(R.id.account_list)

        val accountId = intent.getStringExtra(EXTRA_ACCOUNT_ID)
        var listError: String? = null
        accounts = when (val listed = repository.listResult()) {
            is AccountRepository.ListResult.Ok -> listed.accounts
            is AccountRepository.ListResult.Error -> {
                listError = listed.message
                emptyList()
            }
        }
        // 必须 ID 与槽号同时对上：旧任务在槽位被删后复用给新账号时恢复，
        // 只按槽号选会误开新账号的会话。ID 缺失或不匹配不误开他人 Profile，
        // 但必须把具体原因弹出来，绝不静默弹回主界面（1.7.9）。
        current = accounts.firstOrNull { it.id == accountId && it.slot == slot }
        if (current == null) {
            showOpenBlocked(
                listError ?: L.t(
                    "这个账号的记录已不存在或槽位已变更（可能刚被删除或恢复过）。\n回主界面刷新列表后再点。",
                    "This account record no longer exists or its slot changed (it may have just been deleted or recovered).\nGo back to refresh the list, then tap again."
                )
            )
            return
        }
        // 打开/恢复 WebView 前独立交叉校验槽位归属标记（GPT 审查 01）：
        // 只有标记 ID 与索引对不上（真串号风险）才拦截并弹明原因；
        // 标记缺失/损坏/代次不一致在 SlotOwner 内自愈放行（1.7.9）。
        SlotOwner.blockedReason(this, current!!)?.let { reason ->
            showOpenBlocked(reason)
            return
        }
        if (!repository.touch(current!!.id)) {
            Toast.makeText(this, L.t("保存最近使用时间失败", "Failed to save last-used time"), Toast.LENGTH_SHORT).show()
        }
        titleView.text = current!!.name
        val hostLabel = findViewById<TextView>(R.id.subtitle_host)
        hostLabel.text = pageHostLabel(null)
        hostLabel.setOnClickListener {
            Toast.makeText(this, hostLabel.text, Toast.LENGTH_LONG).show()
        }
        // 主按钮深色下白底，文字改黑（浅色黑底白字）
        if (AppleDialog.isDark(this)) {
            findViewById<TextView>(R.id.btn_add).setTextColor(0xFF1D1D1F.toInt())
            findViewById<TextView>(R.id.btn_retry).setTextColor(0xFF1D1D1F.toInt())
        }
        runCatching { Features.applyProxy(current!!.proxy) }
        // WebView 创建失败绝不闪退装作点了没反应：弹明原因（1.7.9）。
        OpenLog.log(this, "acc$slot beforeWebView")
        val webError = runCatching { setupWebView() }.exceptionOrNull()
        OpenLog.log(this, "acc$slot afterWebView err=${webError?.javaClass?.simpleName}")
        if (webError != null) {
            showOpenBlocked(L.t(
                "浏览器组件启动失败：${webError.javaClass.simpleName} ${webError.message ?: ""}\n回主界面再点一次；反复失败请重启手机后再试，登录态不会丢。",
                "Browser component failed to start: ${webError.javaClass.simpleName} ${webError.message ?: ""}\nGo back and tap again; if it keeps failing, restart the phone. Your login is safe."
            ))
            return
        }
        if (intent.getBooleanExtra(EXTRA_CLEAR_CACHE, false)) {
            webView.clearCache(true)
            Toast.makeText(this, L.t("已清理「${current!!.name}」的缓存（登录态保留）", "Cleared cache for \"${current!!.name}\" (login kept)"), Toast.LENGTH_LONG).show()
        }
        setupDrawer()
        findViewById<View>(R.id.btn_menu).setOnClickListener { drawer.openDrawer(GravityCompat.START) }
        findViewById<View>(R.id.btn_refresh).setOnClickListener { webView.reload() }
        findViewById<View>(R.id.btn_home).setOnClickListener { webView.loadUrl(homeUrl()) }
        findViewById<View>(R.id.btn_retry).setOnClickListener {
            errorView.visibility = View.GONE
            if (::webView.isInitialized) webView.reload() else recreate()
        }
        findViewById<View>(R.id.btn_add).setOnClickListener { showAddDialog() }
        findViewById<View>(R.id.btn_export_move).setOnClickListener {
            drawer.closeDrawer(GravityCompat.START)
            showExportMovePack()
        }
        listOf(R.id.btn_menu, R.id.btn_home, R.id.btn_refresh, R.id.btn_add, R.id.btn_retry,
            R.id.btn_export_move)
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
        // 延迟到首帧后加载（1.7.14）：诊断日志显示 onResume 后约 70ms、pageStarted 前 CRASH，
        // onCreate 内同步 loadUrl 触发的渲染进程启动与首帧绘制撞在一起。post 到消息队列尾，
        // 先让窗口完成首帧，再加载；全包裹，失败弹明不闪退。
        maybeWarnCustomSite()
        // 同一槽位可能已换号。仅恢复本次分配保存的浏览历史。
        val restore = savedInstanceState?.takeIf {
            current?.matchesAllocation(it.getString(STATE_OWNER), it.getInt(STATE_SLOT, -1),
                it.getLong(STATE_GENERATION)) == true
        }
        webView.post {
            if (isFinishing || isDestroyed || blocked) return@post
            runCatching {
                OpenLog.log(this, "acc$slot loadStart")
                // 搬家包导入的待写回 Cookie：必须在首次 loadUrl 前写回本账号 Profile。
                val pendingCookie = current?.let { MovePack.takePending(this, slot, it.id) }
                if (pendingCookie != null) {
                    applyPendingCookie(pendingCookie)
                } else if (restore != null) {
                    if (webView.restoreState(restore) == null) {
                        webView.loadUrl(lastUrl() ?: homeUrl())
                    }
                } else {
                    webView.loadUrl(lastUrl() ?: homeUrl())
                }
            }.onFailure { e ->
                OpenLog.log(this, "acc$slot loadFail\n" + e.stackTraceToString().take(2000))
                runCatching { showOpenBlocked(L.t(
                    "页面加载启动失败：${e.javaClass.simpleName} ${e.message ?: ""}\n截图发给作者定位；登录态不会丢。",
                    "Page load failed to start: ${e.javaClass.simpleName} ${e.message ?: ""}")) }
            }
        }
    }

    /** 打不开时弹明具体原因，用户点按钮才回主界面，绝不静默弹回。 */
    private fun showOpenBlocked(reason: String) {
        blocked = true
        // 告知主界面「已弹明原因」，心跳核查不再重复弹没打开（1.7.12）
        runCatching {
            java.io.File(filesDir, "open_blocked_acc$slot").writeText(
                System.currentTimeMillis().toString())
        }
        OpenLog.log(this, "acc$slot blocked")
        AppleDialog.show(this,
            title = L.t("这个账号暂时打不开", "This account can't be opened right now"),
            message = reason,
            buttons = listOf(AppleDialog.Button(L.t("回主界面", "Back to accounts"), bold = true) {
                startActivity(Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
                finish()
            }))
    }

    /**
     * singleTask 复用已有实例时新 Intent 走这里（1.7.10 起不用 REORDER_TO_FRONT：旧任务活动已销毁时它只拉空任务再弹回主界面）。
     * 旧版没重写：清缓存/指挥官/换账号的点击被静默吞掉，看着像点了没反应。
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // 全包裹（1.7.12 审查根因2）：旧版裸奔，抛异常直接进程死、无弹窗
        runCatching { onNewIntentInternal(intent) }.onFailure { e ->
            OpenLog.log(this, "acc$slot onNewIntentFail\n" + e.stackTraceToString().take(2000))
            runCatching { showOpenBlocked(L.t(
                "账号页处理新请求失败：${e.javaClass.simpleName} ${e.message ?: ""}\n截图发给作者定位；登录态不会丢。",
                "Account page failed handling a new request: ${e.javaClass.simpleName} ${e.message ?: ""}")) }
        }
    }

    private fun onNewIntentInternal(intent: Intent) {
        setIntent(intent)
        val accountId = intent.getStringExtra(EXTRA_ACCOUNT_ID)
        if (accountId == null || accountId != current?.id) {
            // 槽位已复用给别的账号：重建走完整校验，不拿旧实例顶替。
            recreate()
            return
        }
        reopening = pageStarted
        if (intent.getBooleanExtra(EXTRA_CLEAR_CACHE, false) && ::webView.isInitialized) {
            webView.clearCache(true)
            Toast.makeText(this, L.t("已清理「${current?.name}」的缓存（登录态保留）", "Cleared cache for \"${current?.name}\" (login kept)"), Toast.LENGTH_LONG).show()
        }
        if (intent.hasExtra(EXTRA_COMMANDER_COMMAND)) {
            commanderDone = false
            if (::webView.isInitialized && webView.url != null) maybeRunCommander()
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
        // 启动失败必须弹明原因，绝不静默没反应（1.7.9）。
        runCatching {
            val cls = Class.forName("com.lzl.musemulti.ui.Acc${account.slot}Activity")
            startActivity(Intent(this, cls)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(EXTRA_ACCOUNT_ID, account.id)
                )
        }.onFailure { e ->
            AppleDialog.show(this,
                title = L.t("切换账号失败", "Failed to switch account"),
                message = L.t("「${account.name}」启动失败：${e.javaClass.simpleName} ${e.message ?: ""}",
                    "\"${account.name}\" failed to start: ${e.javaClass.simpleName} ${e.message ?: ""}"),
                buttons = listOf(AppleDialog.Button(L.t("知道了", "OK"), bold = true)))
        }
        // 当前账号进程保留在后台，系统内存不足时自行回收；登录态已落盘，回收不丢。
    }

    private fun showAddDialog() = Dialogs.showAdd(this, repository) { refreshAccountList(); openAccount(it) }

    private fun showDeleteDialog(account: Account) {
        Dialogs.showDelete(this, account) {
            // 清除必须在该账号自己的进程里做（CookieManager 是进程级的）。
            val cls = Class.forName("com.lzl.musemulti.ui.Clear${account.slot}Activity")
            startActivity(Intent(this, cls)
                .putExtra(EXTRA_ACCOUNT_ID, account.id)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
            if (account.id == current?.id) finish()
        }
    }

    /**
     * 导航策略（GPT 审查 04）：http/https 与内部 scheme 留在本 Profile；
     * 跳外部应用只允许用户在主框架主动点出的必要协议（tel/mailto/sms/geo），
     * 子框架、无手势跳转与 intent/file/content/javascript 等一律拦截。
     * 主窗口与登录弹窗共用同一策略。
     */
    private fun handleOverrideUrl(request: WebResourceRequest): Boolean {
        val url = request.url
        return when (url.scheme?.lowercase()) {
            "http", "https", "about", "data", "blob" -> false
            else -> {
                if (ExternalUrlPolicy.isAllowed(
                        url.scheme, request.isForMainFrame, request.hasGesture()
                    )
                ) {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, url)) }
                }
                true
            }
        }
    }

    private fun pageHostLabel(url: String?): String =
        Site.displayOrigin(url) ?: L.t("域名未确认", "Domain unverified")

    private fun markOpen() {
        if (blocked || isFinishing || isDestroyed) return
        runCatching {
            java.io.File(filesDir, "open_ok_acc$slot").writeText(System.currentTimeMillis().toString())
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        pageStarted = false
        reopening = false
        webView = MuseWebView.create(this)
        downloads.attach(webView)
        val hostLabel = findViewById<TextView>(R.id.subtitle_host)
        hostLabel.text = pageHostLabel(null)
        // 插到最底层，错误提示层（布局中已声明）保持在上层可点击。
        findViewById<android.widget.FrameLayout>(R.id.web_container).addView(webView, 0)
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                handleOverrideUrl(request)

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                if (view !== webView) return
                downloads.pageChanged(view)
                OpenLog.log(this@AccountActivity, "acc$slot pageStarted")
                hostLabel.text = pageHostLabel(url)
                pageStarted = true
                markOpen()
                progress.visibility = View.VISIBLE
                errorView.visibility = View.GONE
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                if (view === webView) hostLabel.text = pageHostLabel(url)
            }

            override fun onPageCommitVisible(view: WebView, url: String?) {
                if (view === webView) downloads.prepare(view)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (view !== webView) return
                downloads.prepare(view)
                hostLabel.text = pageHostLabel(view.url)
                OpenLog.log(this@AccountActivity, "acc$slot pageFinished")
                maybeMarkLoggedIn(url)
                progress.visibility = View.GONE
                CookieManager.getInstance().flush() // 登录态及时落盘，进程被杀不丢
                saveLastUrl(url)
                maybeRunCommander()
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
                // 全包裹（1.7.12）：重建失败弹明，不裸调 setupWebView 崩进程
                runCatching {
                    val container = findViewById<android.widget.FrameLayout>(R.id.web_container)
                    downloads.detach(view)
                    container.removeView(view)
                    view.destroy()
                    setupWebView()
                    webView.loadUrl(lastUrl() ?: homeUrl())
                }.onFailure { e ->
                    OpenLog.log(this@AccountActivity, "acc$slot renderGoneFail\n" + e.stackTraceToString().take(2000))
                    runCatching { showOpenBlocked(L.t(
                        "页面渲染中断且重建失败：${e.javaClass.simpleName} ${e.message ?: ""}\n回主界面再点一次；登录态不会丢。",
                        "Page rendering was interrupted and rebuild failed: ${e.javaClass.simpleName} ${e.message ?: ""}")) }
                }
                return true
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel() // 绝不忽略 SSL 错误继续加载
                Toast.makeText(this@AccountActivity, L.t("证书校验失败，已停止加载", "Certificate check failed; loading stopped"), Toast.LENGTH_LONG).show()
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
                // 无用户手势的脚本开窗默认拒绝（GPT 审查 04），
                // 只放行用户主动点出的登录/OAuth 弹窗。
                if (!isUserGesture) return false
                // 弹窗 WebView 与主 WebView 同进程，共享本账号 Profile。
                // 统一经 closePopup(实例) 移除释放：每个回调只关自己所属的
                // 窗口，旧窗口迟到的 onDismiss 不会误关新窗口（GPT 审查 03）。
                closePopup()
                val popup = try {
                    MuseWebView.create(this@AccountActivity)
                } catch (_: RuntimeException) {
                    Toast.makeText(this@AccountActivity, L.t("登录窗口启动失败", "Could not open sign-in window"),
                        Toast.LENGTH_LONG).show()
                    return false
                }
                lateinit var dialog: AlertDialog
                dialog = AlertDialog.Builder(this@AccountActivity)
                    .setTitle(pageHostLabel(null))
                    .setView(popup)
                    .setNegativeButton(L.t("关闭", "Close")) { _, _ -> closePopup(dialog, popup) }
                    .create()
                popupDialog = dialog
                popupView = popup
                downloads.attach(popup)
                dialog.setOnDismissListener { closePopup(dialog, popup) }
                popup.webChromeClient = object : WebChromeClient() {
                    override fun onCloseWindow(window: WebView) {
                        if (window === popup) closePopup(dialog, popup)
                    }

                    // 弹窗内不再嵌套开窗，避免窗口链失控。
                    override fun onCreateWindow(
                        view: WebView, isDialog: Boolean,
                        isUserGesture: Boolean, resultMsg: Message
                    ): Boolean = false

                    override fun onPermissionRequest(request: PermissionRequest) {
                        request.deny()
                    }

                    override fun onGeolocationPermissionsShowPrompt(
                        origin: String, callback: GeolocationPermissions.Callback
                    ) {
                        callback.invoke(origin, false, false)
                    }
                }
                popup.webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                        downloads.pageChanged(view)
                        if (view === popupView) dialog.setTitle(pageHostLabel(url))
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        if (view === popupView) downloads.prepare(view)
                    }

                    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                        if (view === popupView) dialog.setTitle(pageHostLabel(url))
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView, request: WebResourceRequest
                    ): Boolean = handleOverrideUrl(request)

                    override fun onReceivedSslError(
                        view: WebView, handler: SslErrorHandler, error: SslError
                    ) {
                        handler.cancel() // 弹窗同样绝不忽略 SSL 错误
                        Toast.makeText(
                            this@AccountActivity, L.t("证书校验失败，已停止加载", "Certificate check failed; loading stopped"),
                            Toast.LENGTH_LONG
                        ).show()
                    }

                    override fun onRenderProcessGone(
                        view: WebView, detail: android.webkit.RenderProcessGoneDetail
                    ): Boolean {
                        if (view === popup) closePopup(dialog, popup)
                        Toast.makeText(
                            this@AccountActivity, L.t("登录窗口已中断，请重新打开验证。", "Sign-in window interrupted. Please reopen to verify."),
                            Toast.LENGTH_LONG
                        ).show()
                        return true
                    }
                }
                return runCatching {
                    dialog.show()
                    (resultMsg.obj as WebView.WebViewTransport).webView = popup
                    resultMsg.sendToTarget()
                    true
                }.getOrElse {
                    closePopup(dialog, popup)
                    false
                }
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
    }

    override fun onResume() {
        // super 也包裹（1.7.14）：旧版 super 在包裹外，框架层抛异常直接 CRASH 无弹窗。
        runCatching { super.onResume() }.onFailure { e ->
            OpenLog.log(this, "acc$slot superResumeFail\n" + e.stackTraceToString().take(2000))
        }
        OpenLog.log(this, "acc$slot onResume")
        // 先恢复浏览器和账号列表，失败时不记成功。
        runCatching {
            if (::webView.isInitialized) {
                webView.onResume()
                webView.resumeTimers()
            }
            if (::accountList.isInitialized) refreshAccountList()
        }.onFailure { e ->
            OpenLog.log(this, "acc$slot onResumeFail\n" + e.stackTraceToString().take(2000))
            runCatching { showOpenBlocked(L.t(
                "账号页恢复失败：${e.javaClass.simpleName} ${e.message ?: ""}\n截图发给作者定位；登录态不会丢。",
                "Account page failed to resume: ${e.javaClass.simpleName} ${e.message ?: ""}")) }
            return
        }
        // 复用已有页面不会再次收到 onPageStarted。冷启动仍须等待首次导航。
        if (reopening && pageStarted) markOpen()
        reopening = false
    }

    override fun onPause() {
        // 关键保活：切后台（去邮箱看验证码）时不调用 webView.onPause()/pauseTimers()，
        // 页面 JS、倒计时和登录流程继续跑，回来原样继续，不重载、不掉流程。
        // 只把 Cookie 落盘并记下当前页，防进程被系统回收后无处恢复。
        runCatching {
            if (::webView.isInitialized) {
                CookieManager.getInstance().flush()
                saveLastUrl(webView.url)
            }
        }
        super.onPause()
    }

    override fun onTrimMemory(level: Int) {
        // 不清缓存、不销毁 WebView：内存紧张时宁可让系统回收整个进程，
        // 也不主动把页面状态弄丢。
        super.onTrimMemory(level)
    }

    /** 指挥官模式执行端：页面加载后自动填入指令并发送，然后跳下一个账号。 */
    private fun maybeRunCommander() {
        if (commanderDone) return
        val command = intent.getStringExtra(EXTRA_COMMANDER_COMMAND) ?: return
        commanderDone = true
        val idx = intent.getIntExtra(EXTRA_COMMANDER_INDEX, 1)
        val total = intent.getIntExtra(EXTRA_COMMANDER_TOTAL, 1)
        Toast.makeText(this, L.t("指挥官进度 $idx/$total：正在发送给「${current?.name}」", "Commander $idx/$total: sending to \"${current?.name}\""), Toast.LENGTH_SHORT).show()
        val escaped = org.json.JSONObject.quote(command)
        val js = """
            (function(){
              var text = $escaped;
              var el = document.querySelector('textarea') ||
                document.querySelector('[contenteditable="true"]') ||
                document.querySelector('input[type="text"]');
              if(!el) return 'no-input';
              el.focus();
              if(el.tagName==='TEXTAREA' || el.tagName==='INPUT'){
                var setter = Object.getOwnPropertyDescriptor(
                  el.tagName==='TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype,
                  'value').set;
                setter.call(el, text);
              } else {
                document.execCommand('selectAll', false, null);
                document.execCommand('insertText', false, text);
              }
              el.dispatchEvent(new Event('input', {bubbles:true}));
              el.dispatchEvent(new Event('change', {bubbles:true}));
              return 'filled';
            })()
        """.trimIndent()
        webView.postDelayed({
            webView.evaluateJavascript(js) {
                webView.postDelayed({
                    val clickJs = """
                        (function(){
                          var btns = Array.from(document.querySelectorAll('button'));
                          var btn = btns.find(function(b){
                            var t = (b.getAttribute('aria-label')||'') + (b.textContent||'');
                            return /send|发送/i.test(t) && !b.disabled;
                          }) || document.querySelector('button[type="submit"]:not([disabled])');
                          if(btn){ btn.click(); return 'sent'; }
                          return 'no-button';
                        })()
                    """.trimIndent()
                    webView.evaluateJavascript(clickJs) { result ->
                        Toast.makeText(
                            this,
                            if (result?.contains("sent") == true) L.t("指挥官进度 $idx/$total：已发送给「${current?.name}」", "Commander $idx/$total: sent to \"${current?.name}\"")
                            else L.t("指挥官进度 $idx/$total：「${current?.name}」没找到发送按钮，请手动发送", "Commander $idx/$total: no send button found for \"${current?.name}\", please send manually"),
                            Toast.LENGTH_SHORT
                        ).show()
                        webView.postDelayed({ nextCommander() }, 1800)
                    }
                }, 900)
            }
        }, 2200)
    }

    private fun nextCommander() {
        val idx = intent.getIntExtra(EXTRA_COMMANDER_INDEX, 1)
        val total = intent.getIntExtra(EXTRA_COMMANDER_TOTAL, 1)
        val queueJson = intent.getStringExtra(EXTRA_COMMANDER_QUEUE_JSON)
        val queue = runCatching { org.json.JSONArray(queueJson ?: "[]") }
            .getOrDefault(org.json.JSONArray())
        if (queue.length() == 0) {
            Toast.makeText(this, L.t("指挥官：全部 $total 段派活完成", "Commander: all $total parts sent"), Toast.LENGTH_LONG).show()
            startActivity(Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
            return
        }
        val next = queue.getJSONObject(0)
        val rest = org.json.JSONArray()
        for (i in 1 until queue.length()) rest.put(queue.getJSONObject(i))
        val slot = next.optInt("slot", -1); if (slot < 0) return
        val cls = Class.forName("com.lzl.musemulti.ui.Acc${slot}Activity")
        Toast.makeText(this, L.t("指挥官进度 ${idx + 1}/$total：下一段发给「${next.optString("name")}」", "Commander ${idx + 1}/$total: next part goes to \"${next.optString("name")}\""), Toast.LENGTH_SHORT).show()
        startActivity(Intent(this, cls)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_ACCOUNT_ID, next.optString("id"))
            .putExtra(EXTRA_COMMANDER_COMMAND, next.optString("prompt"))
            .putExtra(EXTRA_COMMANDER_QUEUE_JSON, rest.toString())
            .putExtra(EXTRA_COMMANDER_INDEX, idx + 1)
            .putExtra(EXTRA_COMMANDER_TOTAL, total)
            )
    }

    /**
     * 导出单账号加密搬家包（1.7.17）：只有本账号进程能读自己的 Cookie。
     * 明文 Cookie 只进加密文件，绝不显示/复制/进日志。
     */
    private fun showExportMovePack() {
        val cur = current ?: return
        if (com.lzl.musemulti.MuseMultiApp.webViewInitError != null) {
            Toast.makeText(this, L.t("浏览器组件异常，已阻止导出防串号",
                "Browser component error — export blocked to prevent mix-ups"), Toast.LENGTH_LONG).show()
            return
        }
        val cookie = runCatching { CookieManager.getInstance().getCookie(cur.siteUrl) }
            .getOrNull()
        if (cookie.isNullOrBlank() || MovePack.parseCookieHeader(cookie).isEmpty()) {
            AppleDialog.show(this,
                title = L.t("还没有可导出的登录态", "No login to export yet"),
                message = L.t("「${cur.name}」还没登录成功。先在这个账号里登录，再导出搬家包。",
                    "\"${cur.name}\" is not signed in yet. Sign in inside this account first, then export the move pack."),
                buttons = listOf(AppleDialog.Button(L.t("知道了", "OK"), bold = true)))
            return
        }
        AppleDialog.show(this,
            title = L.t("导出搬家包「${cur.name}」", "Export move pack \"${cur.name}\""),
            message = L.t(
                "⚠️ 搬家包里装着这个账号的登录态：拿到文件和密码的人，能直接登你的号，没有撤销办法。\n" +
                    "别发聊天软件、别存云盘自动同步；换手机导入完，立刻删掉两边的文件。\n" +
                    "导入后会话有效期会被延长到约 ${MovePack.COOKIE_LIFETIME_DAYS} 天。" +
                    "\n新版搬家包需用新版 App 导入。" +
                    if (com.lzl.musemulti.data.Site.isMuse(cur.siteUrl)) ""
                    else "\n非 Muse 站点尽力恢复登录态，不保证免登录。",
                "⚠️ This pack contains this account's login: anyone with the file and password can sign in as you, with no way to revoke it.\n" +
                    "Don't send it via chat apps or cloud sync; delete the file on both phones right after importing.\n" +
                    "The session lifetime is extended to about ${MovePack.COOKIE_LIFETIME_DAYS} days after import." +
                    "\nNew move packs need the new app version to import." +
                    if (com.lzl.musemulti.data.Site.isMuse(cur.siteUrl)) ""
                    else "\nFor non-Muse sites, login restore is best-effort and not guaranteed."),
            messageColor = if (AppleDialog.isDark(this)) 0xFFFF453A.toInt() else 0xFFD70015.toInt(),
            buttons = listOf(
                AppleDialog.Button(L.t("取消", "Cancel")),
                AppleDialog.Button(L.t("我知道了，继续", "I understand, continue"),
                    destructive = true, bold = true) {
                    Dialogs.showSetPassword(this,
                        title = L.t("给搬家包设密码", "Set a password for the move pack"),
                        message = L.t("新手机导入时要输这个密码。密码忘了，搬家包就打不开了。",
                            "You'll enter this password when importing on the new phone. If you forget it, the pack cannot be opened."),
                        confirmLabel = L.t("导出", "Export")) { pw ->
                        pendingMoveExport = MovePack.encrypt(
                            MovePack.buildPlaintext(cur, cookie), pw, kind = MovePack.KIND)
                        moveExportLauncher.launch("muse-multi-movepack.mmbak")
                    }
                }
            ))
    }

    /**
     * 把搬家包 Cookie 写回本账号 Profile 后再加载主页。
     * 调用前已确认账号 ID/槽位归属；webViewInitError 非空时绝不写（防落默认目录串号）。
     * 全程不记录 Cookie 内容，只记条数。
     */
    private fun applyPendingCookie(cookieHeader: String) {
        if (com.lzl.musemulti.MuseMultiApp.webViewInitError != null) {
            OpenLog.log(this, "acc$slot moveImportBlocked initError")
            Toast.makeText(this, L.t("浏览器组件异常，已阻止恢复登录态防串号，请手动登录",
                "Browser component error — login restore blocked to prevent mix-ups; sign in manually"),
                Toast.LENGTH_LONG).show()
            webView.loadUrl(homeUrl())
            return
        }
        val pairs = MovePack.parseCookieHeader(cookieHeader)
        if (pairs.isEmpty()) {
            webView.loadUrl(homeUrl())
            return
        }
        OpenLog.log(this, "acc$slot moveImport cookies=${pairs.size}")
        val manager = CookieManager.getInstance()
        manager.setAcceptCookie(true)
        var remaining = pairs.size
        var loaded = false
        fun loadOnce() {
            if (loaded) return
            loaded = true
            runCatching { manager.flush() }
            webView.loadUrl(homeUrl())
        }
        val now = System.currentTimeMillis()
        pairs.forEach { (name, value) ->
            manager.setCookie(homeUrl(), MovePack.buildSetCookie(name, value, now,
                com.lzl.musemulti.data.Site.hostOf(homeUrl()) ?: "muse.ai")) {
                remaining--
                if (remaining <= 0) loadOnce()
            }
        }
        // 回调迟迟不齐也别卡死在白屏：3 秒兜底加载。
        webView.postDelayed({ loadOnce() }, 3000)
    }

    private fun homeUrl(): String = current?.siteUrl ?: MuseWebView.HOME_URL

    /** 自定义站点首次打开：弹窗核对域名防钓鱼，只弹一次。 */
    private fun maybeWarnCustomSite() {
        val cur = current ?: return
        if (!com.lzl.musemulti.data.Site.isCustom(cur.siteUrl)) return
        if (com.lzl.musemulti.data.AccountState.siteWarnSeen(this, slot, cur.id)) return
        com.lzl.musemulti.data.AccountState.markSiteWarnSeen(this, slot, cur.id)
        val host = com.lzl.musemulti.data.Site.hostOf(cur.siteUrl) ?: cur.siteUrl
        AppleDialog.show(this,
            title = L.t("核对域名", "Check the domain"),
            message = L.t("这个账号打开的是自定义站点：\n$host\n\n输密码前务必确认这就是你要登的站，形似域名可能是钓鱼站。顶栏会一直显示真实域名。",
                "This account opens a custom site:\n$host\n\nBefore entering a password, make sure this is really the site you want — lookalike domains may be phishing. The top bar always shows the real domain."),
            buttons = listOf(AppleDialog.Button(L.t("知道了", "Got it"), bold = true)))
    }

    /**
     * 登录状态标记（1.7.17 + 1.8.0 分站点判定，见 SiteRules）：
     * 明确登录路径标回未登录；预置站非登录页+会话 Cookie 标已登录并 flush；
     * 自定义站不自动标已登录（长按手动标记），异域跳转中不误伤。
     */
    private fun maybeMarkLoggedIn(url: String?) {
        val cur = current ?: return
        val cookie = runCatching { CookieManager.getInstance().getCookie(cur.siteUrl) }
            .getOrNull()
        val names = cookie?.let { MovePack.parseCookieHeader(it) }
            ?.map { it.first.lowercase(java.util.Locale.ROOT) }?.toSet() ?: emptySet()
        when (com.lzl.musemulti.data.SiteRules.verdict(cur.siteUrl, url, names)) {
            com.lzl.musemulti.data.SiteRules.Verdict.LOGGED_OUT -> {
                if (cur.loggedIn && repository.update(cur.id, loggedIn = false)) {
                    current = cur.copy(loggedIn = false)
                    refreshAccountList()
                }
            }
            com.lzl.musemulti.data.SiteRules.Verdict.LOGGED_IN -> {
                if (cur.loggedIn) return
                if (repository.update(cur.id, loggedIn = true)) {
                    current = cur.copy(loggedIn = true)
                    runCatching { CookieManager.getInstance().flush() }
                    Toast.makeText(this, L.t("已登录「${cur.name}」", "Signed in to \"${cur.name}\""), Toast.LENGTH_SHORT).show()
                    refreshAccountList()
                }
            }
            com.lzl.musemulti.data.SiteRules.Verdict.UNKNOWN -> Unit
        }
    }

    private fun saveLastUrl(url: String?) {
        // 只记本站点的路径（不存 query，避免把验证码/令牌类参数落盘）。
        val uri = url?.let { Uri.parse(it) } ?: return
        if (uri.scheme != "https") return
        val host = uri.host?.lowercase(java.util.Locale.ROOT) ?: return
        val siteHost = com.lzl.musemulti.data.Site.hostOf(homeUrl()) ?: return
        // 第三方登录页不落盘冷启动重开；读写核对账号 ID，槽位复用不串页面。
        if (!com.lzl.musemulti.data.Site.isSiteHost(homeUrl(), host)) return
        // 登录/验证码页不记为上次页面（1.7.17）：记了下次冷启动直接停在那页，
        // 看着像掉登录。保留之前记的正常页面。
        if (com.lzl.musemulti.data.SiteRules.isLoginPath(uri.path)) return
        // 用 encodedPath：uri.path 会把 %3F/%23 解码成 ?/#，
        // 可能把路径里编码的参数变成 query 落盘。
        val clean = "https://$host${uri.encodedPath ?: "/"}"
        val id = current?.id ?: return
        com.lzl.musemulti.data.AccountState.saveLastUrl(this, slot, id, clean, siteHost)
    }

    private fun lastUrl(): String? {
        val siteHost = com.lzl.musemulti.data.Site.hostOf(homeUrl()) ?: return null
        val saved = current?.id?.let {
            com.lzl.musemulti.data.AccountState.lastUrl(this, slot, it, siteHost)
        } ?: return null
        // 旧版可能已把登录/验证码页记成上次页面：冷启动改开首页，不停在那页。
        val uri = runCatching { Uri.parse(saved) }.getOrNull() ?: return null
        return if (com.lzl.musemulti.data.SiteRules.isLoginPath(uri.path)) null else saved
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val owner = current ?: return
        if (::webView.isInitialized && !blocked && webView.saveState(outState) != null) {
            outState.putString(STATE_OWNER, owner.id)
            outState.putInt(STATE_SLOT, owner.slot)
            outState.putLong(STATE_GENERATION, owner.generation)
        }
    }

    /**
     * 关闭当前弹窗；传入期望实例时只关该实例（GPT 审查 03）：
     * 旧窗口迟到的 onDismiss/onCloseWindow 发现当前已是新窗口就直接返回，
     * 不会把新登录窗口一起关掉。先清字段再 dismiss，防回调重入。
     */
    private fun closePopup(
        expectedDialog: AlertDialog? = null,
        expectedView: WebView? = null
    ) {
        if (expectedDialog != null && popupDialog !== expectedDialog) return
        if (expectedView != null && popupView !== expectedView) return
        val popup = popupView ?: run { popupDialog = null; return }
        // 销毁弹窗前先 flush：OAuth 弹窗里刚拿到的登录 Cookie 别丢（1.7.17）。
        runCatching { CookieManager.getInstance().flush() }
        downloads.detach(popup)
        popupView = null
        val dialog = popupDialog
        popupDialog = null
        (popup.parent as? android.view.ViewGroup)?.removeView(popup)
        if (dialog?.isShowing == true) dialog.dismiss()
        popup.destroy()
    }

    override fun onDestroy() {
        OpenLog.log(this, "acc$slot onDestroy finishing=$isFinishing")
        runCatching { closePopup() }
        runCatching {
            if (::webView.isInitialized) {
                downloads.detach(webView)
                // 销毁 WebView 前先 flush，登录态落盘不丢（1.7.17）。
                runCatching { CookieManager.getInstance().flush() }
                (webView.parent as? android.view.ViewGroup)?.removeView(webView)
                webView.destroy()
            }
        }
        super.onDestroy()
    }

    companion object {
        private const val STATE_OWNER = "history_owner"
        private const val STATE_SLOT = "history_slot"
        private const val STATE_GENERATION = "history_generation"
        const val EXTRA_ACCOUNT_ID = "account_id"
        const val EXTRA_COMMANDER_COMMAND = "commander_command"
        const val EXTRA_COMMANDER_QUEUE = "commander_queue"
        const val EXTRA_COMMANDER_QUEUE_JSON = "commander_queue_json"
        const val EXTRA_COMMANDER_INDEX = "commander_index"
        const val EXTRA_COMMANDER_TOTAL = "commander_total"
        const val EXTRA_CLEAR_CACHE = "clear_cache"
    }
}
