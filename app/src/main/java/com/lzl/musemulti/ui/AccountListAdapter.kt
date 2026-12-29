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
        view.findViewById<TextView>(R.id.account_name).text = (if (account.pinned) "📌 " else "") + account.name
        val parts = mutableListOf<String>()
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
        val pair = AVATAR_GRADIENTS[account.slot % AVATAR_GRADIENTS.size]
        avatar.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor(pair.first), Color.parseColor(pair.second))
        ).apply {
            shape = GradientDrawable.OVAL
            setStroke(1, 0x33FFFFFF)
        }
        view.findViewById<View>(R.id.check).visibility = if (isCurrent) View.VISIBLE else View.GONE
        view.findViewById<View>(R.id.chevron).visibility = if (isCurrent) View.GONE else View.VISIBLE
        view.findViewById<View>(R.id.row_card).setBackgroundResource(
            if (isCurrent) R.drawable.bg_account_selected else android.R.color.transparent
        )
        if (convertView == null) {
            view.alpha = 0f
            view.translationY = 24f
            view.animate().alpha(1f).translationY(0f)
                .setStartDelay((position.coerceAtMost(8) * 45).toLong())
                .setDuration(380).setInterpolator(android.view.animation.OvershootInterpolator(1.4f)).start()
        }
        return view
    }

    companion object {
        // 头像双色渐变（左上亮、右下深），与液态玻璃高光呼应
        private val AVATAR_GRADIENTS = listOf(
            "#409CFF" to "#0055D4", "#5ED97A" to "#248A3D",
            "#FFB340" to "#C93400", "#C86DD7" to "#7D2AE8",
            "#FF6482" to "#D70015", "#64D2FF" to "#0A84FF",
            "#FFD60A" to "#FF9500", "#7D7AFF" to "#3634A3"
        )
    }
}
