package com.lzl.musemulti.ui

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.lzl.musemulti.data.Account
import com.lzl.musemulti.data.AccountRepository
import com.lzl.musemulti.data.Site
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 看板纯逻辑：排序与状态判定，可单测。 */
object DashboardLogic {
    enum class Status { LOGGED_IN, LOGGED_OUT, UNKNOWN }

    fun statusOf(account: Account): Status = when {
        account.loggedIn -> Status.LOGGED_IN
        Site.isCustom(account.siteUrl) -> Status.UNKNOWN // 自定义站不自动判定，宁可未知
        else -> Status.LOGGED_OUT
    }

    /** 置顶在前，其余按最近使用倒序。 */
    fun sorted(accounts: List<Account>): List<Account> =
        accounts.sortedWith(compareByDescending<Account> { it.pinned }
            .thenByDescending { it.lastUsedAt })

    fun summary(accounts: List<Account>): Triple<Int, Int, Int> {
        var inCount = 0; var outCount = 0; var unknown = 0
        accounts.forEach {
            when (statusOf(it)) {
                Status.LOGGED_IN -> inCount++
                Status.LOGGED_OUT -> outCount++
                Status.UNKNOWN -> unknown++
            }
        }
        return Triple(inCount, outCount, unknown)
    }

    fun lastUsedText(lastUsedAt: Long, now: Long): String {
        if (lastUsedAt <= 0) return L.t("未使用", "Never used")
        val dayMs = 24L * 3600 * 1000
        val startOfToday = now - (now % dayMs) // 近似按 UTC 日界，够显示用
        return when {
            lastUsedAt >= startOfToday -> L.t("今天", "Today")
            lastUsedAt >= startOfToday - dayMs -> L.t("昨天", "Yesterday")
            now - lastUsedAt < 7 * dayMs ->
                L.t("${(now - lastUsedAt) / dayMs} 天前", "${(now - lastUsedAt) / dayMs}d ago")
            else -> SimpleDateFormat("MM-dd", Locale.getDefault()).format(Date(lastUsedAt))
        }
    }
}

/**
 * 额度与登录态看板（1.8.0）：汇总 + 逐行状态/额度/重置/最近使用。
 * quota 是手动自由文本，只展示不画假进度条。点行打开账号，长按改额度。
 */
object Dashboard {
    private var overlay: View? = null

    fun close(): Boolean {
        val o = overlay ?: return false
        overlay = null
        (o.parent as? ViewGroup)?.removeView(o)
        return true
    }

    fun show(activity: Activity, repo: AccountRepository, onOpen: (Account) -> Unit) {
        close()
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val dark = AppleDialog.isDark(activity)
        val root = activity.findViewById<ViewGroup>(android.R.id.content)

        val ov = FrameLayout(activity).apply {
            isClickable = true
            setBackgroundColor(if (dark) 0xFF000000.toInt() else 0xFFF5F5F7.toInt())
        }
        overlay = ov
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(52), dp(20), dp(24))
        }
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(activity).apply {
            text = "‹"; textSize = 26f; gravity = Gravity.CENTER
            setTextColor(AppleDialog.titleColor(activity))
            background = AppleDialog.glassBackground(activity, 22)
            GlassUi.pressScale(this)
            setOnClickListener { close() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        header.addView(TextView(activity).apply {
            text = L.t("额度与登录态", "Quota & logins"); textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(AppleDialog.titleColor(activity))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        col.addView(header)

        val summary = TextView(activity).apply {
            textSize = 13f; setTextColor(AppleDialog.mutedColor(activity))
        }
        col.addView(summary, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(8); marginStart = dp(56)
        })

        val scroll = ScrollView(activity)
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(body)
        col.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(16) })
        col.addView(TextView(activity).apply {
            text = L.t("点行打开账号 · 长按改额度记录", "Tap a row to open · Long-press to edit quota")
            textSize = 12.5f; gravity = Gravity.CENTER
            setTextColor(AppleDialog.mutedColor(activity))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        fun render() {
            val accounts = DashboardLogic.sorted(repo.list())
            val (inCount, outCount, unknown) = DashboardLogic.summary(accounts)
            summary.text = L.t("共 ${accounts.size} 个 · 已登录 $inCount · 未登录 $outCount",
                "${accounts.size} accounts · $inCount signed in · $outCount not") +
                if (unknown > 0) L.t(" · 未知 $unknown", " · $unknown unknown") else ""
            body.removeAllViews()
            if (accounts.isEmpty()) {
                body.addView(TextView(activity).apply {
                    text = L.t("还没有账号", "No accounts yet"); textSize = 15f
                    gravity = Gravity.CENTER; setTextColor(AppleDialog.mutedColor(activity))
                    setPadding(0, dp(40), 0, dp(40))
                })
                return
            }
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = AppleDialog.glassBackground(activity, 16)
            }
            val now = System.currentTimeMillis()
            accounts.forEachIndexed { i, acc ->
                if (i > 0) card.addView(View(activity).apply {
                    setBackgroundColor(AppleDialog.hairlineColor(activity))
                }, LinearLayout.LayoutParams(-1, 1).apply { marginStart = dp(16) })
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(16), dp(12), dp(16), dp(12))
                    isClickable = true
                }
                val status = DashboardLogic.statusOf(acc)
                row.addView(View(activity).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(when (status) {
                            DashboardLogic.Status.LOGGED_IN -> 0xFF34C759.toInt()
                            DashboardLogic.Status.LOGGED_OUT -> 0xFFAEAEB2.toInt()
                            DashboardLogic.Status.UNKNOWN -> 0xFFFF9F0A.toInt()
                        })
                    }
                }, LinearLayout.LayoutParams(dp(10), dp(10)))
                val texts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                texts.addView(TextView(activity).apply {
                    text = acc.name +
                        if (Site.isMuse(acc.siteUrl)) "" else " · ${acc.siteName}"
                    textSize = 17f; setTextColor(AppleDialog.titleColor(activity))
                    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                })
                val meta = mutableListOf<String>()
                meta += when (status) {
                    DashboardLogic.Status.LOGGED_IN -> L.t("已登录", "Signed in")
                    DashboardLogic.Status.LOGGED_OUT -> L.t("未登录", "Not signed in")
                    DashboardLogic.Status.UNKNOWN -> L.t("登录状态未知", "Login unknown")
                }
                if (acc.quota.isNotBlank()) meta += L.t("额度 ${acc.quota}", "Quota ${acc.quota}")
                if (acc.quotaReset.isNotBlank()) meta += L.t("重置 ${acc.quotaReset}", "Resets ${acc.quotaReset}")
                meta += L.t("最近 ${DashboardLogic.lastUsedText(acc.lastUsedAt, now)}",
                    "Used ${DashboardLogic.lastUsedText(acc.lastUsedAt, now)}")
                texts.addView(TextView(activity).apply {
                    text = meta.joinToString(" · "); textSize = 13f
                    setTextColor(AppleDialog.mutedColor(activity))
                    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                })
                row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
                row.addView(TextView(activity).apply {
                    text = "›"; textSize = 20f; setTextColor(AppleDialog.mutedColor(activity))
                })
                GlassUi.pressScale(row)
                row.setOnClickListener { close(); onOpen(acc) }
                row.setOnLongClickListener {
                    Features.showQuota(activity, acc, repo) { render() }; true
                }
                card.addView(row)
            }
            body.addView(card)
        }
        render()
        ov.addView(col, FrameLayout.LayoutParams(-1, -1))
        root.addView(ov, ViewGroup.LayoutParams(-1, -1))
        ov.alpha = 0f; ov.animate().alpha(1f).setDuration(200).start()
    }
}
