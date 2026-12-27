package com.lzl.musemulti.ui

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.lzl.musemulti.R
import com.lzl.musemulti.data.Account
import com.lzl.musemulti.data.AccountRepository
import com.lzl.musemulti.data.NameValidator

/**
 * 主进程界面：账号选择列表。主进程从不创建 WebView，
 * 避免产生未隔离的默认 Profile。点账号进入其独立进程界面。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var repository: AccountRepository
    private lateinit var listView: ListView
    private lateinit var emptyView: TextView
    private var accounts: List<Account> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        repository = AccountRepository(this)
        listView = findViewById(R.id.account_list)
        emptyView = findViewById(R.id.empty_view)
        findViewById<View>(R.id.btn_add).setOnClickListener { showAddDialog() }
        listView.setOnItemClickListener { _, _, position, _ -> openAccount(accounts[position]) }
        listView.setOnItemLongClickListener { _, _, position, _ ->
            showDeleteDialog(accounts[position]); true
        }
        intent.getStringExtra(EXTRA_DELETED_NAME)?.let {
            Toast.makeText(this, "已删除账号「$it」及其登录态", Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        accounts = repository.list()
        listView.adapter = AccountListAdapter(this, accounts, null)
        emptyView.visibility = if (accounts.isEmpty()) View.VISIBLE else View.GONE
        listView.visibility = if (accounts.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun openAccount(account: Account) {
        val cls = Class.forName("com.lzl.musemulti.ui.Acc${account.slot}Activity")
        startActivity(Intent(this, cls)
            .putExtra(AccountActivity.EXTRA_ACCOUNT_ID, account.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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
                val cls = Class.forName("com.lzl.musemulti.ui.Clear${account.slot}Activity")
                startActivity(Intent(this, cls)
                    .putExtra(AccountActivity.EXTRA_ACCOUNT_ID, account.id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            }
            .setNegativeButton("取消", null)
            .show()
    }

    companion object {
        const val EXTRA_DELETED_NAME = "deleted_name"
    }
}
