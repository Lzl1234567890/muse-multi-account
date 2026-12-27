package com.lzl.musemulti.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        repository = AccountRepository(this)
        listView = findViewById(R.id.account_list)
        emptyView = findViewById(R.id.empty_view)
        findViewById<View>(R.id.btn_add).setOnClickListener { showAddDialog() }
        findViewById<View>(R.id.btn_add_top).setOnClickListener { showAddDialog() }
        listOf(R.id.btn_add, R.id.btn_add_top).forEach { GlassUi.pressScale(findViewById(it)) }
        listView.setOnItemClickListener { _, _, position, _ -> openAccount(accounts[position]) }
        listView.setOnItemLongClickListener { _, _, position, _ ->
            showDeleteDialog(accounts[position]); true
        }
        Intro.maybeShow(this)
        showDeleteResult(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // singleTask 主界面已存在时删除结果走这里，不处理就看不到失败原因。
        showDeleteResult(intent)
    }

    private fun showDeleteResult(intent: Intent) {
        intent.getStringExtra(EXTRA_DELETED_NAME)?.let {
            Toast.makeText(this, "已删除账号「$it」及其登录态", Toast.LENGTH_LONG).show()
        }
        intent.getStringExtra(EXTRA_DELETE_FAILED_NAME)?.let {
            Toast.makeText(
                this,
                "账号「$it」数据未清理干净，已保留该账号防串号，请重试删除",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onResume() {
        super.onResume()
        when (val listed = repository.listResult()) {
            is AccountRepository.ListResult.Ok -> accounts = listed.accounts
            is AccountRepository.ListResult.Error -> {
                // 索引异常：列表置空只是显示，绝不据此重新分配槽位（Provider 已暂停）。
                accounts = emptyList()
                Toast.makeText(this, listed.message, Toast.LENGTH_LONG).show()
            }
        }
        listView.adapter = AccountListAdapter(this, accounts, null)
        emptyView.visibility = if (accounts.isEmpty()) View.VISIBLE else View.GONE
        listView.visibility = if (accounts.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun openAccount(account: Account) {
        val cls = Class.forName("com.lzl.musemulti.ui.Acc${account.slot}Activity")
        startActivity(Intent(this, cls)
            .putExtra(AccountActivity.EXTRA_ACCOUNT_ID, account.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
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
