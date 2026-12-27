package com.lzl.musemulti.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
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
        val isCurrent = account.id == currentId
        view.findViewById<TextView>(R.id.account_name).text = account.name
        view.findViewById<TextView>(R.id.account_meta).text =
            if (isCurrent) "当前账号" else "点按切换"
        val avatar = view.findViewById<TextView>(R.id.avatar)
        avatar.text = account.name.trim().firstOrNull()?.uppercase() ?: "M"
        avatar.backgroundTintList =
            ColorStateList.valueOf(Color.parseColor(AVATAR_COLORS[account.slot % AVATAR_COLORS.size]))
        view.findViewById<View>(R.id.check).visibility = if (isCurrent) View.VISIBLE else View.GONE
        view.findViewById<View>(R.id.chevron).visibility = if (isCurrent) View.GONE else View.VISIBLE
        view.findViewById<View>(R.id.row_card).setBackgroundResource(
            if (isCurrent) R.drawable.bg_account_selected else android.R.color.transparent
        )
        return view
    }

    companion object {
        // iOS 系统色轮换头像底色
        private val AVATAR_COLORS = listOf("#007AFF", "#34C759", "#FF9500", "#AF52DE", "#FF2D55", "#5AC8FA", "#FFCC00", "#5856D6")
    }
}
