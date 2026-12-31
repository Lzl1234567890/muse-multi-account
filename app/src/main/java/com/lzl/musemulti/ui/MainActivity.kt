package com.lzl.musemulti.ui

import android.content.Intent
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.text.Editable
import android.text.TextWatcher
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.lzl.musemulti.R
import com.lzl.musemulti.data.Account
import com.lzl.musemulti.data.OpenLog
import com.lzl.musemulti.data.AccountRepository

/**
 * 主进程界面：账号选择列表。主进程从不创建 WebView，
 * 避免产生未隔离的默认 Profile。点账号进入其独立进程界面。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var repository: AccountRepository
    private lateinit var listView: ListView
    private lateinit var emptyView: View
    private var accounts: List<Account> = emptyList()
    private var accountsLoaded: Boolean = false
    private var loadError: String? = null
    private var displayed: List<Account> = emptyList()
    private var searchQuery: String = ""
    private var pendingExport: ByteArray? = null
    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val bytes = pendingExport; pendingExport = null
        if (uri != null && bytes != null) {
            runCatching { contentResolver.openOutputStream(uri)?.use { it.write(bytes) } }
                .onSuccess { Toast.makeText(this, L.t("加密备份已导出", "Encrypted backup exported"), Toast.LENGTH_LONG).show() }
                .onFailure { Toast.makeText(this, L.t("导出失败", "Export failed"), Toast.LENGTH_LONG).show() }
        }
    }
    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val bytes = runCatching { contentResolver.openInputStream(uri)?.readBytes() }.getOrNull()
            if (bytes == null) Toast.makeText(this, L.t("读取文件失败", "Failed to read file"), Toast.LENGTH_LONG).show()
            else showImportPassword(bytes)
        }
    }

    /** 导出普通加密备份：设密码走统一标准（遮罩、两遍、至少 8 位）。 */
    private fun showBackupExport() {
        Dialogs.showSetPassword(this,
            title = L.t("加密备份", "Encrypted backup"),
            message = L.t("备份含账号名称/备注/额度/代理和看板，不含登录态。\n换手机恢复登录态请在账号页里导出搬家包。",
                "Backup includes account names/notes/quota/proxies and the board, not logins.\nTo move a login to a new phone, export a move pack from inside the account."),
            confirmLabel = L.t("导出", "Export")) { pw ->
            pendingExport = Features.encrypt(Features.exportPlaintext(this, accounts), pw)
            exportLauncher.launch("muse-multi-backup.mmbak")
        }
    }

    /**
     * 导入：普通备份与单账号搬家包共用入口，解密后按明文 kind 自动区分。
     * 输密码不设长度下限，老备份的短密码也要能导入；错密码/篡改统一报错不回显。
     */
    private fun showImportPassword(bytes: ByteArray) {
        Dialogs.showEnterPassword(this,
            title = L.t("导入备份 / 搬家包", "Import backup / move pack"),
            message = L.t("输入导出时设的密码。\n普通备份：同名账号跳过，新账号需自己重新登录。\n搬家包：新建一个账号并恢复它的登录态，同名自动改名，绝不覆盖已有账号。",
                "Enter the password set at export.\nBackup: same-name accounts are skipped; new accounts sign in again.\nMove pack: creates a new account with its login restored; same names are auto-renamed, never overwritten."),
            confirmLabel = L.t("导入", "Import")) { pw ->
            val plaintext = runCatching { Features.decrypt(bytes, pw) }.getOrNull()
            if (plaintext == null) {
                Toast.makeText(this, L.t("密码不对或文件已损坏，未导入任何内容",
                    "Wrong password or corrupted file — nothing was imported"), Toast.LENGTH_LONG).show()
                return@showEnterPassword
            }
            val root = runCatching { org.json.JSONObject(plaintext) }.getOrNull()
            when {
                root == null -> Toast.makeText(this, L.t("文件格式不对，未导入任何内容",
                    "Unrecognized file — nothing was imported"), Toast.LENGTH_LONG).show()
                MovePack.isMovePack(root) -> importMovePack(root)
                else -> runCatching {
                    val n = Features.importPlaintext(this, repository, plaintext)
                    Toast.makeText(this, L.t("导入完成，新建 $n 个账号", "Import done, $n new accounts created"), Toast.LENGTH_LONG).show()
                    reloadAccounts()
                }.onFailure {
                    Toast.makeText(this, L.t("导入失败，未完成", "Import failed"), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /** 搬家包导入：建新账号（同名改名不覆盖）→ 写待写回文件 → 打开该账号进程写回 Cookie。 */
    private fun importMovePack(root: org.json.JSONObject) {
        val meta = root.optJSONObject("account")
        val cookie = root.optString("cookie")
        val rawName = meta?.optString("name")?.trim().orEmpty()
        if (meta == null || rawName.isEmpty() || rawName.any { it.isISOControl() } ||
            cookie.isBlank() ||
            MovePack.parseCookieHeader(cookie).isEmpty()) {
            Toast.makeText(this, L.t("搬家包内容不完整，未导入", "Move pack is incomplete — nothing imported"),
                Toast.LENGTH_LONG).show()
            return
        }
        val existing = repository.list().map { it.name }.toSet()
        val finalName = MovePack.uniqueName(rawName, existing)
        // 旧搬家包无站点字段默认 Muse；站点值校验不过回落 Muse
        val siteUrl = (com.lzl.musemulti.data.SiteValidator.validate(
            meta.optString("siteUrl")) as? com.lzl.musemulti.data.SiteValidator.Result.Ok)?.url
            ?: com.lzl.musemulti.data.Site.DEFAULT_URL
        val siteName = meta.optString("siteName").trim().take(30)
            .ifBlank { com.lzl.musemulti.data.Site.presetFor(siteUrl)?.name
                ?: com.lzl.musemulti.data.Site.hostOf(siteUrl)
                ?: com.lzl.musemulti.data.Site.DEFAULT_NAME }
        when (val created = repository.addResult(finalName, siteUrl, siteName)) {
            is AccountRepository.AddResult.Error ->
                Toast.makeText(this, created.message, Toast.LENGTH_LONG).show()
            is AccountRepository.AddResult.Ok -> {
                val account = created.account
                repository.update(account.id,
                    note = meta.optString("note"), pinned = meta.optBoolean("pinned"),
                    quota = meta.optString("quota"), quotaReset = meta.optString("quotaReset"),
                    proxy = meta.optString("proxy"))
                // loggedIn 保持 false：真加载到已登录页面后由账号页自动标记，
                // Cookie 失效时不会假装已登录。
                val pendingOk = MovePack.writePending(this, account.slot, account.id, cookie)
                reloadAccounts()
                val renamed = if (finalName != rawName)
                    L.t("（同名已自动改名）", " (auto-renamed, name already existed)") else ""
                if (pendingOk) {
                    Toast.makeText(this, L.t("已导入「$finalName」$renamed，正在打开验证登录。导入完记得删掉搬家包文件。",
                        "Imported \"$finalName\"$renamed — opening to verify the login. Delete the move pack file afterwards."),
                        Toast.LENGTH_LONG).show()
                    openAccount(account)
                } else {
                    Toast.makeText(this, L.t("账号「$finalName」已建，但登录态写入失败，请打开后手动登录",
                        "Account \"$finalName\" created, but restoring the login failed — open it and sign in manually"),
                        Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        applyTexts()
        findViewById<EditText>(R.id.search_input).apply {
            // 搜索框平涂无描边（1.8.0 精简）
            background = GradientDrawable().apply {
                cornerRadius = 12f * resources.displayMetrics.density
                setColor(if (AppleDialog.isDark(this@MainActivity))
                    0xFF2C2C2E.toInt() else 0xFFEDEDF0.toInt())
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(c: CharSequence?, a: Int, b: Int, n: Int) {}
                override fun onTextChanged(c: CharSequence?, a: Int, b: Int, n: Int) {
                    searchQuery = c?.toString()?.trim().orEmpty(); refreshList()
                }
                override fun afterTextChanged(e: Editable?) {}
            })
        }
        repository = AccountRepository(this)
        MovePack.cleanupStale(this)
        listView = findViewById(R.id.account_list)
        emptyView = findViewById(R.id.empty_view)
        val density = resources.displayMetrics.density
        findViewById<TextView>(R.id.btn_add).apply {
            // 主按钮纯色实心：浅色黑底白字，深色白底黑字（1.8.0 精简）
            val darkBtn = AppleDialog.isDark(this@MainActivity)
            background = GradientDrawable().apply {
                cornerRadius = 12f * density
                setColor(if (darkBtn) 0xFFFFFFFF.toInt() else 0xFF1D1D1F.toInt())
            }
            setTextColor(if (darkBtn) 0xFF1D1D1F.toInt() else 0xFFFFFFFF.toInt())
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, 12f * density)
                }
            }
            clipToOutline = true
            // 纯胶囊无黑边：彻底去掉 elevation 阴影（黑边就是它投的）
            elevation = 0f; translationZ = 0f
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                outlineAmbientShadowColor = Color.TRANSPARENT
                outlineSpotShadowColor = Color.TRANSPARENT
            }
            GlassUi.pressScale(this); GlassUi.popIn(this, 140); setOnClickListener { showAddDialog() }
        }
        findViewById<View>(R.id.btn_menu).apply {
            background = AppleDialog.glassBackground(this@MainActivity, 26)
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            clipToOutline = true
            elevation = 0f; translationZ = 0f
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                outlineAmbientShadowColor = Color.TRANSPARENT
                outlineSpotShadowColor = Color.TRANSPARENT
            }
            GlassUi.pressScale(this); GlassUi.popIn(this, 40); setOnClickListener { showMenu() }
        }
        listView.setOnItemClickListener { _, _, position, _ -> displayed.getOrNull(position)?.let { openAccount(it) } }
        listView.setOnItemLongClickListener { _, _, position, _ ->
            displayed.getOrNull(position)?.let { showAccountMenu(it) }; true
        }
        // 指引/语言切换前先把账号读进来，避免底下列表还是初始空状态
        reloadAccounts()
        Intro.maybeShow(this)
        showDeleteResult(intent)
    }

    /** 主界面全部文案按当前语言赋值。 */
    private fun applyTexts() {
        findViewById<TextView>(R.id.main_title).text = L.t("账号", "Accounts")
        findViewById<TextView>(R.id.main_subtitle).text =
            L.t("点名字切换 · 登录态只存本机", "Tap a name to switch · Logins stay on device")
        findViewById<TextView>(R.id.empty_title).text = L.t("还没有账号", "No accounts yet")
        findViewById<TextView>(R.id.empty_desc).text =
            L.t("点下面「添加账号」，起个名字后登录", "Tap \"Add account\" below, name it and sign in")
        findViewById<TextView>(R.id.btn_add).text = L.t("＋ 添加账号", "＋ Add account")
        findViewById<EditText>(R.id.search_input).hint = L.t("搜索账号", "Search accounts")
    }

    /** 引导里刚选完语言就立刻刷新底下主界面，不等重进 App（旧版选中文后主界面还残留英文）。 */
    fun onLanguageChanged() {
        applyTexts()
        // 重新读索引再刷列表，绝不拿初始空列表把已有账号刷没
        if (::repository.isInitialized) reloadAccounts()
    }

    /** 读账号索引：异常时保留上次列表并显示错误态，绝不置空装成「还没有账号」。 */
    private fun reloadAccounts() {
        when (val listed = repository.listResult()) {
            is AccountRepository.ListResult.Ok -> {
                accounts = listed.accounts; accountsLoaded = true; loadError = null
            }
            is AccountRepository.ListResult.Error -> {
                loadError = listed.message
                Toast.makeText(this, listed.message, Toast.LENGTH_LONG).show()
            }
        }
        refreshList()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // 开屏强制引导期间返回键无效，必须走完点「完成」。
        if (Intro.isShowing(this)) return
        if (Dashboard.close()) return
        if (Prompts.close()) return
        if (Commander.closePage()) return
        if (Features.closeBoard()) return
        if (Extras.closeAbout()) return
        if (closeMenu()) return
        @Suppress("DEPRECATION") super.onBackPressed()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // singleTask 主界面已存在时删除结果走这里，不处理就看不到失败原因。
        showDeleteResult(intent)
    }


    private var menuOverlay: View? = null
    private fun closeMenu(): Boolean {
        val overlay = menuOverlay ?: return false
        menuOverlay = null
        val panel = overlay.findViewWithTag<View>("menu_panel")
        overlay.animate().alpha(0f).setDuration(200).start()
        panel?.animate()?.translationX(-panel.width.toFloat())?.setDuration(240)
            ?.setInterpolator(DecelerateInterpolator())
            ?.withEndAction { (overlay.parent as? ViewGroup)?.removeView(overlay) }?.start()
            ?: (overlay.parent as? ViewGroup)?.removeView(overlay)
        return true
    }

    /** 左边圆圈菜单：看板 / Prompt / 指挥官等全收进来，纯平面板滑入。 */
    private fun showMenu() {
        if (menuOverlay != null) return
        val root = findViewById<ViewGroup>(android.R.id.content)
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val overlay = FrameLayout(this).apply { isClickable = true }
        val scrim = View(this).apply {
            setBackgroundColor(0x8C000000.toInt())
            setOnClickListener { closeMenu() }
        }
        overlay.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        val dark = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val panel = LinearLayout(this).apply {
            tag = "menu_panel"; orientation = LinearLayout.VERTICAL; isClickable = true
            setPadding(dp(20), dp(56), dp(20), dp(24))
            // 纯平面板：实色 + 右侧单侧圆角（1.8.0 精简）
            background = AppleDialog.glassBackground(this@MainActivity, 16,
                radii = floatArrayOf(0f,0f, dp(16).toFloat(),dp(16).toFloat(),
                    dp(16).toFloat(),dp(16).toFloat(), 0f,0f))
        }
        panel.addView(TextView(this).apply {
            text = L.t("功能", "Features"); textSize = 26f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (dark) Color.WHITE else 0xFF1D1D1F.toInt())
        })
        panel.addView(TextView(this).apply {
            text = L.t("Muse 多账号 · 登录态只存本机", "Muse Multi-Account · Logins stay on device"); textSize = 13f
            setTextColor(if (dark) 0xFFE5E5EA.toInt() else 0xFF3C3C43.toInt())
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(18) })

        fun item(icon: String, title: String, desc: String, action: () -> Unit): View {
            // 纯文字行 + 右 chevron，去 emoji 图标圆（1.8.0 精简）；icon 参数保留兼容调用
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(12), dp(4), dp(12))
            }
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(TextView(this).apply {
                text = title; textSize = 17f
                setTextColor(if (dark) Color.WHITE else 0xFF1D1D1F.toInt())
            })
            texts.addView(TextView(this).apply {
                text = desc; textSize = 12.5f
                setTextColor(if (dark) 0xFFAEAEB2.toInt() else 0xFF6E6E73.toInt())
            })
            row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(TextView(this).apply {
                text = "›"; textSize = 20f
                setTextColor(if (dark) 0xFFAEAEB2.toInt() else 0xFF6E6E73.toInt())
            })
            GlassUi.pressScale(row)
            row.setOnClickListener { closeMenu(); row.postDelayed(action, 180) }
            return row
        }
        val items = mutableListOf<View>()
        items += item("", L.t("额度与登录态", "Quota & logins"), L.t("全部账号额度/登录状态一页看全", "All accounts' quota and login status at a glance")) {
            Dashboard.show(this, repository) { openAccount(it) }
        }
        items += item("", L.t("Prompt 模板", "Prompt templates"), L.t("常用话术点按复制，只存本机", "Tap to copy common prompts, stored on device")) {
            Prompts.show(this)
        }
        items += item("", L.t("指挥官", "Commander"), L.t("分段派活：每段选号自动发", "Split tasks: pick an account per part, auto-send")) { Commander.show(this, accounts) }
        if (Support.entryVisible(this)) {
            items += item("", L.t("支持作者", "Support the author"), L.t("自愿请作者喝杯奶茶", "Voluntary: buy the author a milk tea")) { Support.show(this) {} }
        }
        items += item("", L.t("项目看板", "Project board"), L.t("待办 / 进行中 / 待验收 / 已完成", "To do / Doing / Review / Done")) { Features.showBoard(this, accounts) }
        items += item("", L.t("加密备份", "Encrypted backup"), L.t("导出 / 导入账号与看板", "Export / import accounts and board")) {
            AppleDialog.show(this, title = L.t("加密备份", "Encrypted backup"), buttons = listOf(
                AppleDialog.Button(L.t("导出备份", "Export backup"), bold = true) { showBackupExport() },
                AppleDialog.Button(L.t("导入备份", "Import backup")) { importLauncher.launch(arrayOf("*/*")) },
                AppleDialog.Button(L.t("取消", "Cancel"))))
        }
        items += item("", L.t("导入搬家包", "Import move pack"), L.t("换手机恢复单个账号登录态（在账号页导出）", "Restore one account's login on a new phone (export inside the account)")) {
            importLauncher.launch(arrayOf("*/*"))
        }
        items += Extras.themeRow(this)
        items += item("", L.t("检查更新", "Check for updates"), L.t("查 GitHub 最新 release", "Check the latest GitHub release")) { Extras.checkUpdate(this) }
        items += item("", L.t("关于", "About"), L.t("版本 / GitHub / 开源协议", "Version / GitHub / License")) { Extras.showAbout(this) }
        items += item("", L.t("使用说明", "Guide"), L.t("重看功能指引", "Replay the feature tour")) { Intro.show(this, replay = true) }
        items += item("", L.t("诊断日志", "Diagnostics"), L.t("账号打不开时截图这个", "Screenshot this if an account won't open")) {
            AppleDialog.show(this, title = L.t("诊断日志", "Diagnostics"),
                message = OpenLog.tail(this, 30).ifBlank { L.t("暂无日志", "No log yet") },
                buttons = listOf(AppleDialog.Button(L.t("知道了", "OK"), bold = true)))
        }
        items += item("", L.t("语言", "Language"),
            if (L.en) "English · Tap to switch" else "中文 · 点按切换") {
            AppleDialog.show(this, title = L.t("语言", "Language"), buttons = listOf(
                AppleDialog.Button("中文", bold = !L.en) { L.set(this, false); recreate() },
                AppleDialog.Button("English", bold = L.en) { L.set(this, true); recreate() },
                AppleDialog.Button(L.t("取消", "Cancel"))))
        }
        items.forEachIndexed { i, v ->
            if (i > 0) panel.addView(View(this).apply {
                setBackgroundColor(AppleDialog.hairlineColor(this@MainActivity))
            }, LinearLayout.LayoutParams(-1, 1))
            panel.addView(v, LinearLayout.LayoutParams(-1, -2))
        }
        panel.addView(TextView(this).apply {
            text = L.t("长按账号：备注 / 置顶 / 清缓存 / 删除", "Long-press an account: note / pin / clear cache / delete"); textSize = 12.5f
            setTextColor(if (dark) 0xFFE5E5EA.toInt() else 0xFF3C3C43.toInt())
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })
        val menuScroll = android.widget.ScrollView(this).apply {
            tag = "menu_panel"; isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER
        }
        menuScroll.addView(panel, FrameLayout.LayoutParams(-1, -2))
        overlay.addView(menuScroll, FrameLayout.LayoutParams(dp(292), -1, Gravity.START))
        root.addView(overlay, ViewGroup.LayoutParams(-1, -1))
        menuOverlay = overlay
        overlay.alpha = 0f; overlay.animate().alpha(1f).setDuration(200).start()
        menuScroll.translationX = -dp(292).toFloat()
        menuScroll.animate().translationX(0f).setDuration(240)
            .setInterpolator(DecelerateInterpolator()).start()
    }

    private fun showDeleteResult(intent: Intent) {
        // 展示后清掉 extra，进程重建恢复旧 Intent 时不重复弹同一结果。
        intent.getStringExtra(EXTRA_DELETED_NAME)?.let {
            Toast.makeText(this, L.t("已删除账号「$it」及其登录态", "Deleted account \"$it\" and its login"), Toast.LENGTH_LONG).show()
        }
        intent.getStringExtra(EXTRA_DELETE_FAILED_NAME)?.let {
            Toast.makeText(
                this,
                L.t("账号「$it」数据未清理干净，已保留该账号防串号，请重试删除", "Data for \"$it\" was not fully cleared; account kept to prevent mix-ups. Please retry deleting."),
                Toast.LENGTH_LONG
            ).show()
        }
        intent.removeExtra(EXTRA_DELETED_NAME)
        intent.removeExtra(EXTRA_DELETE_FAILED_NAME)
    }

    override fun onResume() {
        super.onResume()
        reloadAccounts()
        // 待核查落盘复查（1.7.12）：主界面重建/被回收后回来也能判定上次点击
        checkPendingOpen()
    }

    /**
     * 心跳核查（1.7.12 审查根因4）：待核查状态落盘 pending_open.txt（槽位|点击时刻），
     * 点击后 1/3/6 秒多次核查 + onResume 复查，去掉旧版单发 2.5 秒+RESUMED 门控
     * （冷启慢、空任务停留久、主界面重建时核查被消费永不重试 = 无弹窗共犯）。
     * 判定失败需同时满足：距点击 ≥3 秒、主界面已 RESUMED、无心跳、无已弹明标记。
     * 弹前先清 pending 防双弹；账号页已弹明原因（open_blocked）则静默清掉不重复弹。
     */
    private fun checkPendingOpen() {
        val pending = runCatching {
            val parts = java.io.File(filesDir, "pending_open.txt").readText().trim().split("|")
            parts[0].toInt() to parts[1].toLong()
        }.getOrNull() ?: return
        val (slot, clickAt) = pending
        fun stamp(name: String) = runCatching {
            java.io.File(filesDir, name).readText().trim().toLong()
        }.getOrDefault(0L)
        if (stamp("open_ok_acc$slot") >= clickAt || stamp("open_blocked_acc$slot") >= clickAt) {
            runCatching { java.io.File(filesDir, "pending_open.txt").delete() }
            return
        }
        val age = System.currentTimeMillis() - clickAt
        if (age >= 6000 &&
            lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
            runCatching { java.io.File(filesDir, "pending_open.txt").delete() }
            val name = accounts.firstOrNull { it.slot == slot }?.name ?: "acc$slot"
            OpenLog.log(this, "main pendingFail acc$slot age=$age")
            AppleDialog.show(this,
                title = L.t("「$name」没打开起来", "\"$name\" did not open"),
                message = L.t("账号页启动后退出了。先划掉应用后台重开再点；还不行重启手机。登录态不会丢。\n请截图下面日志发给作者：\n" + OpenLog.tail(this),
                    "The account page exited while starting. Swipe the app away, reopen and tap again; if it persists, restart the phone. Your login is safe.\nScreenshot the log below for the author:\n" + OpenLog.tail(this)),
                buttons = listOf(AppleDialog.Button(L.t("知道了", "OK"), bold = true)))
        }
    }

    private fun refreshList() {
        displayed = if (searchQuery.isEmpty()) accounts else accounts.filter {
            it.name.contains(searchQuery, true) || it.note.contains(searchQuery, true) ||
                it.siteName.contains(searchQuery, true)
        }
        if (::listView.isInitialized) {
            listView.adapter = AccountListAdapter(this, displayed, null)
            // 没读完/读出错时不许显示「还没有账号」吓人：错误态单独文案
            val showEmpty = accounts.isEmpty() && (accountsLoaded || loadError != null)
            if (showEmpty && loadError != null) {
                findViewById<TextView>(R.id.empty_title).text =
                    L.t("账号读取异常", "Could not load accounts")
                findViewById<TextView>(R.id.empty_desc).text =
                    (loadError ?: "") + L.t("\n请勿卸载或清除应用数据，账号数据还在本机。", "\nDo not uninstall or clear app data — your account data is still on this device.")
            } else if (showEmpty) {
                applyTexts()
            }
            emptyView.visibility = if (showEmpty) View.VISIBLE else View.GONE
            listView.visibility = if (showEmpty) View.GONE else View.VISIBLE
        }
    }

    /**
     * 点账号必开或弹明原因（1.7.9）：先拿新鲜索引核对，列表是旧数据
     * （账号刚被删/恢复/槽位变更）时刷新并说明，不启动注定被弹回的页面；
     * 启动本身抛异常也弹明，不静默没反应。
     */
    private fun openAccount(account: Account, clearCache: Boolean = false) {
        when (val listed = repository.listResult()) {
            is AccountRepository.ListResult.Error -> {
                reloadAccounts()
                AppleDialog.show(this,
                    title = L.t("这个账号暂时打不开", "This account can't be opened right now"),
                    message = listed.message,
                    buttons = listOf(AppleDialog.Button(L.t("知道了", "OK"), bold = true)))
                return
            }
            is AccountRepository.ListResult.Ok -> {
                val fresh = listed.accounts.firstOrNull { it.id == account.id }
                if (fresh == null) {
                    reloadAccounts()
                    AppleDialog.show(this,
                        title = L.t("账号列表已刷新", "Account list refreshed"),
                        message = L.t("「${account.name}」的记录已变化（可能刚被删除或恢复过），列表已刷新，重新点一次。",
                            "\"${account.name}\" changed (it may have just been deleted or recovered). The list is refreshed — tap again."),
                        buttons = listOf(AppleDialog.Button(L.t("知道了", "OK"), bold = true)))
                    return
                }
                runCatching {
                    val cls = Class.forName("com.lzl.musemulti.ui.Acc${fresh.slot}Activity")
                    val clickAt = System.currentTimeMillis()
                    OpenLog.log(this, "main click acc${fresh.slot}")
                    // 待核查先落盘再启动（1.7.12）：主界面被回收重建也不丢核查
                    runCatching {
                        java.io.File(filesDir, "pending_open.txt")
                            .writeText("${fresh.slot}|$clickAt")
                    }
                    startActivity(Intent(this, cls)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra(AccountActivity.EXTRA_ACCOUNT_ID, fresh.id)
                        .putExtra(AccountActivity.EXTRA_CLEAR_CACHE, clearCache)
                        )
                    // 1/3/6 秒多次核查（判定逻辑见 checkPendingOpen）
                    val handler = android.os.Handler(android.os.Looper.getMainLooper())
                    listOf(1000L, 3000L, 6000L, 10000L).forEach { delay ->
                        handler.postDelayed({ checkPendingOpen() }, delay)
                    }
                }.onFailure { e ->
                    AppleDialog.show(this,
                        title = L.t("打开账号失败", "Failed to open account"),
                        message = L.t("「${fresh.name}」启动失败：${e.javaClass.simpleName} ${e.message ?: ""}\n再点一次；反复失败请重启手机后再试，登录态不会丢。",
                            "\"${fresh.name}\" failed to start: ${e.javaClass.simpleName} ${e.message ?: ""}\nTap again; if it keeps failing, restart the phone. Your login is safe."),
                        buttons = listOf(AppleDialog.Button(L.t("知道了", "OK"), bold = true)))
                }
            }
        }
    }

    private fun showAccountMenu(account: Account) {
        val options = arrayOf(
            L.t("备注", "Note"), L.t("额度记录", "Quota note"), L.t("独立代理", "Per-account proxy"),
            if (account.pinned) L.t("取消置顶", "Unpin") else L.t("置顶", "Pin"), L.t("清理缓存", "Clear cache"),
            // 自定义站点不自动判定登录，手动标记兜底（1.8.0）
            if (account.loggedIn) L.t("标记为未登录", "Mark as not signed in")
            else L.t("标记为已登录", "Mark as signed in"),
            L.t("删除账号", "Delete account")
        )
        AppleDialog.show(this,
            title = account.name,
            buttons = options.mapIndexed { which, label ->
                AppleDialog.Button(label, destructive = which == 6) {
                when (which) {
                    0 -> showNoteDialog(account)
                    1 -> Features.showQuota(this, account, repository) { onResume() }
                    2 -> Features.showProxy(this, account, repository) { onResume() }
                    3 -> {
                        if (repository.update(account.id, pinned = !account.pinned)) onResume()
                        else Toast.makeText(this, L.t("保存失败", "Save failed"), Toast.LENGTH_SHORT).show()
                    }
                    4 -> openAccount(account, clearCache = true)
                    5 -> {
                        if (repository.update(account.id, loggedIn = !account.loggedIn)) onResume()
                        else Toast.makeText(this, L.t("保存失败", "Save failed"), Toast.LENGTH_SHORT).show()
                    }
                    6 -> showDeleteDialog(account)
                }
                }
            } + AppleDialog.Button(L.t("取消", "Cancel")))
    }

    private fun showNoteDialog(account: Account) {
        val input = Dialogs.glassInput(this, L.t("备注（只存本机）", "Note (stored on device only)")).apply {
            setText(account.note)
        }
        AppleDialog.show(this,
            title = L.t("备注「${account.name}」", "Note \"${account.name}\""),
            content = input,
            buttons = listOf(
                AppleDialog.Button(L.t("取消", "Cancel")),
                AppleDialog.Button(L.t("保存", "Save"), bold = true) {
                    if (repository.update(account.id, note = input.text.toString().trim())) onResume()
                    else Toast.makeText(this, L.t("保存失败", "Save failed"), Toast.LENGTH_SHORT).show()
                }
            ))
    }

    private fun showAddDialog() = Dialogs.showAdd(this, repository) { openAccount(it) }

    private fun showDeleteDialog(account: Account) {
        Dialogs.showDelete(this, account) {
            val cls = Class.forName("com.lzl.musemulti.ui.Clear${account.slot}Activity")
            startActivity(Intent(this, cls)
                .putExtra(AccountActivity.EXTRA_ACCOUNT_ID, account.id)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
        }
    }

    companion object {
        const val EXTRA_DELETED_NAME = "deleted_name"
        const val EXTRA_DELETE_FAILED_NAME = "delete_failed_name"
    }
}
