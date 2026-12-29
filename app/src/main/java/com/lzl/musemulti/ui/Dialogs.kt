package com.lzl.musemulti.ui

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import com.lzl.musemulti.data.Account
import com.lzl.musemulti.data.AccountRepository
import com.lzl.musemulti.data.NameValidator

/** 添加/删除账号弹窗（苹果液态玻璃），两处界面共用。 */
object Dialogs {

    fun glassInput(activity: Activity, hintText: String, multi: Boolean = false): EditText {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val dark = AppleDialog.isDark(activity)
        return EditText(activity).apply {
            hint = hintText
            if (!multi) setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or
                if (multi) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0
            textSize = 17f
            setTextColor(AppleDialog.titleColor(activity))
            setHintTextColor(AppleDialog.mutedColor(activity))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(if (dark) 0x1FFFFFFF else 0x0D000000)
                setStroke(dp(1), if (dark) 0x33FFFFFF else 0x1A000000)
            }
            setPadding(dp(16), dp(13), dp(16), dp(13))
        }
    }

    fun showAdd(activity: Activity, repository: AccountRepository, onCreated: (Account) -> Unit) {
        val input = glassInput(activity, L.t("账号名称（仅本地区分）", "Account name (local label only)"))
        AppleDialog.show(activity,
            title = L.t("添加账号", "Add account"),
            message = L.t("起个名字，之后在这个账号里登录 Muse。\n密码和验证码只在网页里输入，本应用不保存。", "Give it a name, then sign in to Muse in this account.\nPasswords and codes are entered only on the web page; this app never stores them."),
            content = input,
            buttons = listOf(
                AppleDialog.Button(L.t("取消", "Cancel")),
                AppleDialog.Button(L.t("添加", "Add"), bold = true) {
                    when (val r = NameValidator.validate(input.text.toString())) {
                        is NameValidator.Result.Error ->
                            Toast.makeText(activity, r.message, Toast.LENGTH_SHORT).show()
                        is NameValidator.Result.Ok ->
                            when (val created = repository.addResult(r.name)) {
                                is AccountRepository.AddResult.Ok -> onCreated(created.account)
                                is AccountRepository.AddResult.Error ->
                                    Toast.makeText(activity, created.message, Toast.LENGTH_LONG).show()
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
