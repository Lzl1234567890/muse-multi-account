package com.lzl.musemulti.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.TextView
import com.lzl.musemulti.R
import com.lzl.musemulti.data.Account

class AccountListAdapter(
    context: Context,
    accounts: List<Account>,
    private val currentId: String?
) : ArrayAdapter<Account>(context, 0, accounts) {

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: LayoutInflater.from(context)
            .inflate(R.layout.item_account, parent, false)
        val account = getItem(position)!!
        view.findViewById<TextView>(R.id.account_name).text = account.name
        view.findViewById<TextView>(R.id.account_meta).text =
            if (account.id == currentId) "当前账号 · 长按删除" else "长按删除"
        view.setBackgroundResource(
            if (account.id == currentId) R.drawable.bg_account_selected
            else android.R.color.transparent
        )
        return view
    }
}
