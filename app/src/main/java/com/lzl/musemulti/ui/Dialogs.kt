package com.lzl.musemulti.ui

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import com.lzl.musemulti.R
import com.lzl.musemulti.data.Account
import com.lzl.musemulti.data.AccountRepository
import com.lzl.musemulti.data.NameValidator

/** 添加/删除账号弹窗，两处界面共用，保证样式与校验一致。 */
object Dialogs {

    fun showAdd(context: Context, repository: AccountRepository, onCreated: (Account) -> Unit) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val input = EditText(context).apply {
            hint = "账号名称（仅本地区分）"
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT
            setBackgroundResource(R.drawable.bg_input)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            textSize = 17f
        }
        val container = FrameLayout(context).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(context)
            .setTitle("添加账号")
            .setMessage("起个名字，之后在这个账号里登录 Muse。密码和验证码只在网页里输入，本应用不保存。")
            .setView(container)
            .setPositiveButton("添加") { _, _ ->
                when (val r = NameValidator.validate(input.text.toString())) {
                    is NameValidator.Result.Error ->
                        Toast.makeText(context, r.message, Toast.LENGTH_SHORT).show()
                    is NameValidator.Result.Ok -> {
                        when (val created = repository.addResult(r.name)) {
                            is AccountRepository.AddResult.Ok -> onCreated(created.account)
                            // 满额/索引异常暂停分配等原因原样提示，不误报。
                            is AccountRepository.AddResult.Error ->
                                Toast.makeText(context, created.message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    fun showDelete(context: Context, account: Account, onConfirm: () -> Unit) {
        AlertDialog.Builder(context)
            .setTitle("删除账号「${account.name}」？")
            .setMessage("将清除该账号在本机保存的登录态和全部 Web 数据，其他账号不受影响。此操作不可恢复。")
            .setPositiveButton("删除") { _, _ -> onConfirm() }
            .setNegativeButton("取消", null)
            .show()
    }
}
