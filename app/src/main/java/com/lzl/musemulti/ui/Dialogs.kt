package com.lzl.musemulti.ui

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import com.lzl.musemulti.data.Account
import com.lzl.musemulti.data.AccountRepository
import com.lzl.musemulti.data.NameValidator

/** 添加/删除账号弹窗，两处界面共用。 */
object Dialogs {

    fun glassInput(activity: Activity, hintText: String, multi: Boolean = false,
                   password: Boolean = false): EditText {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val dark = AppleDialog.isDark(activity)
        return EditText(activity).apply {
            hint = hintText
            if (!multi) setSingleLine()
            // 密码输入必须遮罩（1.7.17）：明文显示会被旁人/截图带走。
            inputType = InputType.TYPE_CLASS_TEXT or when {
                password -> InputType.TYPE_TEXT_VARIATION_PASSWORD
                multi -> InputType.TYPE_TEXT_FLAG_MULTI_LINE
                else -> 0
            }
            textSize = 17f
            setTextColor(AppleDialog.titleColor(activity))
            setHintTextColor(AppleDialog.mutedColor(activity))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(if (dark) 0xFF2C2C2E.toInt() else 0xFFEDEDF0.toInt())
            }
            setPadding(dp(16), dp(13), dp(16), dp(13))
        }
    }

    /** 设密码：遮罩输入、输两遍、至少 8 位（加密备份与搬家包共用同一标准）。 */
    fun showSetPassword(activity: Activity, title: String, message: String,
                        confirmLabel: String, onOk: (String) -> Unit) {
        val d = activity.resources.displayMetrics.density
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val first = glassInput(activity,
            L.t("设密码（至少 ${MovePack.MIN_PASSWORD} 位，忘了找不回来）",
                "Set a password (at least ${MovePack.MIN_PASSWORD} characters, cannot be recovered)"),
            password = true)
        val second = glassInput(activity, L.t("再输一遍密码", "Enter the password again"),
            password = true)
        box.addView(first)
        box.addView(second, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = (10 * d).toInt()
        })
        AppleDialog.show(activity, title = title, message = message, content = box,
            buttons = listOf(
                AppleDialog.Button(L.t("取消", "Cancel")),
                AppleDialog.Button(confirmLabel, bold = true) {
                    val pw = first.text.toString()
                    val error = MovePack.passwordError(pw, second.text.toString())
                    if (error != null) {
                        Toast.makeText(activity, error, Toast.LENGTH_SHORT).show()
                    } else onOk(pw)
                }
            ))
    }

    /** 输已有密码（导入时）：遮罩；不设长度下限，老备份的短密码也要能导入。 */
    fun showEnterPassword(activity: Activity, title: String, message: String,
                          confirmLabel: String, onOk: (String) -> Unit) {
        val input = glassInput(activity, L.t("密码", "Password"), password = true)
        AppleDialog.show(activity, title = title, message = message, content = input,
            buttons = listOf(
                AppleDialog.Button(L.t("取消", "Cancel")),
                AppleDialog.Button(confirmLabel, bold = true) {
                    val pw = input.text.toString()
                    if (pw.isEmpty()) {
                        Toast.makeText(activity, L.t("请输入密码", "Enter the password"),
                            Toast.LENGTH_SHORT).show()
                    } else onOk(pw)
                }
            ))
    }

    /** 添加账号：先选站点（建好锁死），再起名；自定义网址只收 https。 */
    fun showAdd(activity: Activity, repository: AccountRepository, onCreated: (Account) -> Unit) {
        val buttons = com.lzl.musemulti.data.Site.PRESETS.map { preset ->
            AppleDialog.Button(preset.name, bold = preset.name == "Muse") {
                showAddName(activity, repository, preset.url, preset.name, onCreated)
            }
        } + listOf(
            AppleDialog.Button(L.t("自定义网址…", "Custom URL…")) {
                showAddCustom(activity, repository, onCreated)
            },
            AppleDialog.Button(L.t("取消", "Cancel")))
        AppleDialog.show(activity,
            title = L.t("添加账号", "Add account"),
            message = L.t("先选这个账号要登的站点，建好后不能改。每个账号独立隔离、互不串号。",
                "Pick the site for this account first — it can't be changed later. Accounts are fully isolated."),
            buttons = buttons)
    }

    private fun showAddCustom(activity: Activity, repository: AccountRepository,
                              onCreated: (Account) -> Unit) {
        val input = glassInput(activity, L.t("网址，如 https://example.com", "URL, e.g. https://example.com"))
        AppleDialog.show(activity,
            title = L.t("自定义网址", "Custom URL"),
            message = L.t("只支持 https。输密码前务必核对域名是不是你要登的站，形似域名可能是钓鱼站。",
                "https only. Before entering a password, check the domain is really the site you want — lookalike domains may be phishing."),
            content = input,
            buttons = listOf(
                AppleDialog.Button(L.t("取消", "Cancel")),
                AppleDialog.Button(L.t("下一步", "Next"), bold = true) {
                    var raw = input.text.toString().trim()
                    if (raw.isNotEmpty() && !raw.contains("://")) raw = "https://$raw"
                    when (val r = com.lzl.musemulti.data.SiteValidator.validate(raw)) {
                        is com.lzl.musemulti.data.SiteValidator.Result.Error ->
                            Toast.makeText(activity, r.message, Toast.LENGTH_LONG).show()
                        is com.lzl.musemulti.data.SiteValidator.Result.Ok -> {
                            val preset = com.lzl.musemulti.data.Site.presetFor(r.url)
                            showAddName(activity, repository, r.url,
                                preset?.name ?: r.host, onCreated)
                        }
                    }
                }
            ))
    }

    private fun showAddName(activity: Activity, repository: AccountRepository,
                            siteUrl: String, siteName: String, onCreated: (Account) -> Unit) {
        val input = glassInput(activity, L.t("账号名称（仅本地区分）", "Account name (local label only)"))
        AppleDialog.show(activity,
            title = L.t("添加 $siteName 账号", "Add $siteName account"),
            message = L.t("起个名字先建一个未登录账号，点开登录成功后自动标记为已登录。\n密码和验证码只在网页里输入，本应用不保存。", "Name it to create a not-signed-in account; it is marked signed in automatically after you sign in.\nPasswords and codes are entered only on the web page; this app never stores them."),
            content = input,
            buttons = listOf(
                AppleDialog.Button(L.t("取消", "Cancel")),
                AppleDialog.Button(L.t("添加", "Add"), bold = true) {
                    when (val r = NameValidator.validate(input.text.toString())) {
                        is NameValidator.Result.Error ->
                            Toast.makeText(activity, r.message, Toast.LENGTH_SHORT).show()
                        is NameValidator.Result.Ok -> {
                            fun create() {
                                when (val created = repository.addResult(r.name, siteUrl, siteName)) {
                                    is AccountRepository.AddResult.Ok -> onCreated(created.account)
                                    is AccountRepository.AddResult.Error ->
                                        Toast.makeText(activity, created.message, Toast.LENGTH_LONG).show()
                                }
                            }
                            // 同名提醒不硬拦（1.7.17）：同名靠 ID 区分不会串号，
                            // 但列表里容易看混，提醒一句再让用户决定。
                            if (repository.list().any { it.name == r.name }) {
                                AppleDialog.show(activity,
                                    title = L.t("已有同名账号「${r.name}」", "An account named \"${r.name}\" already exists"),
                                    message = L.t("同名不会串号，但列表里容易看混。建议换个名字区分；确定要用这个名字也可以继续添加。",
                                        "Same names won't mix up logins, but they're easy to confuse in the list. A different name is clearer; you can still add it as-is."),
                                    buttons = listOf(
                                        AppleDialog.Button(L.t("改个名字", "Rename instead")),
                                        AppleDialog.Button(L.t("仍然添加", "Add anyway"), bold = true) { create() }
                                    ))
                            } else create()
                        }
                    }
                }
            ))
    }

    fun showDelete(activity: Activity, account: Account, onConfirm: () -> Unit) {
        AppleDialog.show(activity,
            title = L.t("删除账号「${account.name}」？", "Delete account \"${account.name}\"?"),
            message = L.t("将清除该账号在本机保存的登录态和全部 Web 数据，其他账号不受影响。此操作不可恢复。", "This clears this account's login and all web data on this device. Other accounts are unaffected. This cannot be undone."),
            buttons = listOf(
                AppleDialog.Button(L.t("取消", "Cancel")),
                AppleDialog.Button(L.t("删除", "Delete"), destructive = true, bold = true) { onConfirm() }
            ))
    }
}
