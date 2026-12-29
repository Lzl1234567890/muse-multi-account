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
import android.view.animation.OvershootInterpolator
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
            if (bytes == null) Toast.makeText(this, L.t("读取备份失败", "Failed to read backup"), Toast.LENGTH_LONG).show()
            else showBackupPassword(importBytes = bytes)
        }
    }

    private fun showBackupPassword(importBytes: ByteArray? = null) {
        val input = Dialogs.glassInput(this, L.t("备份密码", "Backup password"))
        AppleDialog.show(this,
            title = if (importBytes == null) L.t("加密备份", "Encrypted backup") else L.t("导入备份", "Import backup"),
            message = if (importBytes == null)
                L.t("备份含账号名称/备注/额度/代理和看板，不含登录态。\n设个密码，忘了找不回来。", "Backup includes account names/notes/quota/proxies and the board, not logins.\nSet a password — it cannot be recovered.")
            else L.t("输入导出时设的密码。同名账号跳过，新账号需自己重新登录。", "Enter the password set at export. Same-name accounts are skipped; new accounts need to sign in again."),
            content = input,
            buttons = listOf(AppleDialog.Button(L.t("取消", "Cancel")), AppleDialog.Button(L.t("确定", "OK"), bold = true) {
                val pw = input.text.toString()
                if (pw.length < 4) { Toast.makeText(this, L.t("密码至少4位", "Password needs at least 4 characters"), Toast.LENGTH_SHORT).show(); return@Button }
                if (importBytes == null) {
                    pendingExport = Features.encrypt(
                        Features.exportPlaintext(this, accounts), pw)
                    exportLauncher.launch("muse-multi-backup.mmbak")
                } else {
                    runCatching {
                        val n = Features.importPlaintext(this, repository,
                            Features.decrypt(importBytes, pw))
                        Toast.makeText(this, L.t("导入完成，新建 $n 个账号", "Import done, $n new accounts created"), Toast.LENGTH_LONG).show()
                        onResume()
                    }.onFailure { Toast.makeText(this, L.t("密码不对或文件损坏", "Wrong password or corrupted file"), Toast.LENGTH_LONG).show() }
                }
            }))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        applyTexts()
        findViewById<EditText>(R.id.search_input).apply {
            background = AppleDialog.glassBackground(this@MainActivity, 24, alpha = 0xB3)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(c: CharSequence?, a: Int, b: Int, n: Int) {}
                override fun onTextChanged(c: CharSequence?, a: Int, b: Int, n: Int) {
                    searchQuery = c?.toString()?.trim().orEmpty(); refreshList()
                }
                override fun afterTextChanged(e: Editable?) {}
            })
        }
        repository = AccountRepository(this)
        listView = findViewById(R.id.account_list)
        emptyView = findViewById(R.id.empty_view)
        val density = resources.displayMetrics.density
        findViewById<View>(R.id.btn_add).apply {
            // 玻璃按钮：同色半透明底+高光/阴影渐变+大圆角+微磨砂（LiquidGlassDrawable）
            background = AppleDialog.glassBackground(this@MainActivity, 28,
                alpha = 0xD9, tint = 0xFF2E6BFF.toInt())
            // 彻底扣干净：outline 按胶囊圆角裁，阴影和水波都不能露方角
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, 28f * density)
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
            background = AppleDialog.glassBackground(this@MainActivity, 26, alpha = 0xD9)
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
        findViewById<EditText>(R.id.search_input).hint = L.t("🔍 搜索账号", "🔍 Search accounts")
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

    /** 左边圆圈菜单：指挥官 / 支持作者 / 使用说明全收进来，磨砂玻璃抽屉+弹性滑入。 */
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
            // 液态玻璃抽屉：半透明渐变+高光描边
            background = AppleDialog.glassBackground(this@MainActivity, 28, alpha = 0xC7,
                radii = floatArrayOf(0f,0f, dp(28).toFloat(),dp(28).toFloat(),
                    dp(28).toFloat(),dp(28).toFloat(), 0f,0f))
            elevation = dp(16).toFloat()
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
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = AppleDialog.glassBackground(this@MainActivity, 18, alpha = 0xB3)
            }
            row.addView(TextView(this).apply {
                text = icon; textSize = 20f; gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (dark) 0x33FFFFFF else 0x14007AFF)
                }
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(TextView(this).apply {
                text = title; textSize = 16f; typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (dark) Color.WHITE else 0xFF1D1D1F.toInt())
            })
            texts.addView(TextView(this).apply {
                text = desc; textSize = 12.5f
                setTextColor(if (dark) 0xFFE5E5EA.toInt() else 0xFF3C3C43.toInt())
            })
            row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
            GlassUi.pressScale(row)
            row.setOnClickListener { closeMenu(); row.postDelayed(action, 180) }
            return row
        }
        val items = mutableListOf<View>()
        items += item("🎖", L.t("指挥官", "Commander"), L.t("分段派活：每段选号自动发", "Split tasks: pick an account per part, auto-send")) { Commander.show(this, accounts) }
        if (Support.entryVisible(this)) {
            items += item("❤", L.t("支持作者", "Support the author"), L.t("自愿请作者喝杯奶茶", "Voluntary: buy the author a milk tea")) { Support.show(this) {} }
        }
        items += item("▦", L.t("项目看板", "Project board"), L.t("待办 / 进行中 / 待验收 / 已完成", "To do / Doing / Review / Done")) { Features.showBoard(this, accounts) }
        items += item("🔐", L.t("加密备份", "Encrypted backup"), L.t("导出 / 导入账号与看板", "Export / import accounts and board")) {
            AppleDialog.show(this, title = L.t("加密备份", "Encrypted backup"), buttons = listOf(
                AppleDialog.Button(L.t("导出备份", "Export backup"), bold = true) { showBackupPassword() },
                AppleDialog.Button(L.t("导入备份", "Import backup")) { importLauncher.launch(arrayOf("*/*")) },
                AppleDialog.Button(L.t("取消", "Cancel"))))
        }
        items += Extras.themeRow(this)
        items += item("↻", L.t("检查更新", "Check for updates"), L.t("查 GitHub 最新 release", "Check the latest GitHub release")) { Extras.checkUpdate(this) }
        items += item("ℹ", L.t("关于", "About"), L.t("版本 / GitHub / 开源协议", "Version / GitHub / License")) { Extras.showAbout(this) }
        items += item("？", L.t("使用说明", "Guide"), L.t("重看功能指引", "Replay the feature tour")) { Intro.show(this, replay = true) }
        items += item("🌐", L.t("语言", "Language"),
            if (L.en) "English · Tap to switch" else "中文 · 点按切换") {
            AppleDialog.show(this, title = L.t("语言", "Language"), buttons = listOf(
                AppleDialog.Button("中文", bold = !L.en) { L.set(this, false); recreate() },
                AppleDialog.Button("English", bold = L.en) { L.set(this, true); recreate() },
                AppleDialog.Button(L.t("取消", "Cancel"))))
        }
        items.forEachIndexed { i, v ->
            panel.addView(v, LinearLayout.LayoutParams(-1, -2).apply {
                if (i > 0) topMargin = dp(10)
            })
            // 弹性交错入场
            v.alpha = 0f; v.translationX = -dp(28).toFloat()
            v.animate().alpha(1f).translationX(0f).setStartDelay(70L + i * 60L)
                .setDuration(420).setInterpolator(OvershootInterpolator(1.4f)).start()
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
        menuScroll.animate().translationX(0f).setDuration(460)
            .setInterpolator(OvershootInterpolator(1.1f)).start()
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
    }

    private fun refreshList() {
        displayed = if (searchQuery.isEmpty()) accounts else accounts.filter {
            it.name.contains(searchQuery, true) || it.note.contains(searchQuery, true)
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

    private fun openAccount(account: Account) {
        val cls = Class.forName("com.lzl.musemulti.ui.Acc${account.slot}Activity")
        startActivity(Intent(this, cls)
            .putExtra(AccountActivity.EXTRA_ACCOUNT_ID, account.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    private fun showAccountMenu(account: Account) {
        val options = arrayOf(
            L.t("备注", "Note"), L.t("额度记录", "Quota note"), L.t("独立代理", "Per-account proxy"),
            if (account.pinned) L.t("取消置顶", "Unpin") else L.t("置顶", "Pin"), L.t("清理缓存", "Clear cache"), L.t("删除账号", "Delete account")
        )
        AppleDialog.show(this,
            title = account.name,
            buttons = options.mapIndexed { which, label ->
                AppleDialog.Button(label, destructive = which == 5) {
                when (which) {
                    0 -> showNoteDialog(account)
                    1 -> Features.showQuota(this, account, repository) { onResume() }
                    2 -> Features.showProxy(this, account, repository) { onResume() }
                    3 -> {
                        if (repository.update(account.id, pinned = !account.pinned)) onResume()
                        else Toast.makeText(this, L.t("保存失败", "Save failed"), Toast.LENGTH_SHORT).show()
                    }
                    4 -> {
                        val cls = Class.forName("com.lzl.musemulti.ui.Acc${account.slot}Activity")
                        startActivity(Intent(this, cls)
                            .putExtra(AccountActivity.EXTRA_ACCOUNT_ID, account.id)
                            .putExtra(AccountActivity.EXTRA_CLEAR_CACHE, true)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                    }
                    5 -> showDeleteDialog(account)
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
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        }
    }

    companion object {
        const val EXTRA_DELETED_NAME = "deleted_name"
        const val EXTRA_DELETE_FAILED_NAME = "delete_failed_name"
    }
}
