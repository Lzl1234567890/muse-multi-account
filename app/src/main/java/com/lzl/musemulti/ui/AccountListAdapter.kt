package com.lzl.musemulti.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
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
        val parts = mutableListOf<String>()
        if (!com.lzl.musemulti.data.Site.isMuse(account.siteUrl)) parts += account.siteName
        if (!account.loggedIn) parts += L.t("未登录 · 点开登录", "Not signed in · Tap to sign in")
        if (account.quota.isNotBlank()) parts += L.t("额度 ${account.quota}", "Quota ${account.quota}")
        if (account.quotaReset.isNotBlank()) parts += L.t("重置 ${account.quotaReset}", "Resets ${account.quotaReset}")
        if (account.note.isNotBlank()) parts += account.note
        view.findViewById<TextView>(R.id.account_meta).text = when {
            parts.isNotEmpty() -> parts.joinToString(" · ")
            isCurrent -> L.t("● 当前账号", "● Current account")
            else -> L.t("点按切换 · 独立登录态", "Tap to switch · Isolated login")
        }
        val avatar = view.findViewById<TextView>(R.id.avatar)
        avatar.text = account.name.trim().firstOrNull()?.uppercase() ?: "M"
        avatar.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(AVATAR_COLORS[account.slot % AVATAR_COLORS.size]))
        }
        view.findViewById<View>(R.id.check).visibility = if (isCurrent) View.VISIBLE else View.GONE
        view.findViewById<View>(R.id.chevron).visibility = if (isCurrent) View.GONE else View.VISIBLE
        view.findViewById<View>(R.id.row_card).setBackgroundResource(
            if (isCurrent) R.drawable.bg_account_selected else android.R.color.transparent
        )
        return view
    }

    companion object {
        // 头像单色平涂（降饱和），无渐变无描边（1.8.0 精简）
        private val AVATAR_COLORS = listOf(
            "#5B8DEF", "#6FA287", "#C08A5A", "#9B7EB8",
            "#C46A7A", "#5FA3B8", "#B8A24A", "#7A7FB8"
        )
    }
}
