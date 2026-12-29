package com.lzl.musemulti.ui

import android.app.Activity
import android.content.Context
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.lzl.musemulti.R

/**
 * 「支持作者」配置（fork 可改可关）：
 * - 关掉入口：把 ENABLED 改为 false 重新打包；用户也可在弹窗里关掉入口（本机设置）。
 * - 换赞赏码：作者提供微信赞赏码后，把图片放进 res/drawable，
 *   将 IMAGE_RES 改为该图，并把 IS_PLACEHOLDER 改为 false。
 * - 不要编造任何收款信息；占位图期间弹窗会明说「赞赏码即将上线」。
 */
object SupportConfig {
    const val ENABLED = true
    const val IS_PLACEHOLDER = false
    val IMAGE_RES = R.drawable.support_qr
    val TITLE get() = L.t("支持作者", "Support the author")
    val MESSAGE get() = L.t("这个工具免费开源，没有广告。\n如果帮到了你，可以请作者喝杯奶茶，完全自愿。", "This tool is free and open source, with no ads.\nIf it helped you, you can buy the author a milk tea — entirely voluntary.")
}

object Support {
    private const val PREFS = "support_entry"
    private const val KEY_SHOWN = "shown"

    /** 入口是否显示：配置开启且用户没在本机设置里关掉。 */
    fun entryVisible(context: Context): Boolean =
        SupportConfig.ENABLED &&
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_SHOWN, true)

    fun show(activity: Activity, onVisibilityChanged: () -> Unit = {}) {
        if (!SupportConfig.ENABLED) return // fork 关掉后任何入口都不再弹出
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), dp(24), dp(28), dp(8))
        }
        column.addView(TextView(activity).apply {
            text = "❤  ${SupportConfig.TITLE}"
            textSize = 22f; typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(activity.getColor(R.color.on_surface))
        })
        column.addView(TextView(activity).apply {
            text = SupportConfig.MESSAGE
            textSize = 15f; gravity = Gravity.CENTER
            setTextColor(activity.getColor(R.color.muted))
            setLineSpacing(0f, 1.35f)
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        column.addView(ImageView(activity).apply {
            setImageResource(SupportConfig.IMAGE_RES)
            contentDescription = if (SupportConfig.IS_PLACEHOLDER) L.t("赞赏码占位图", "Tip code placeholder") else L.t("微信赞赏码", "WeChat tip code")
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(220), dp(220)).apply { topMargin = dp(16) })
        column.addView(TextView(activity).apply {
            text = if (SupportConfig.IS_PLACEHOLDER)
                L.t("微信赞赏码即将上线，先谢谢你的心意", "WeChat tip code coming soon — thanks for your kindness")
            else L.t("微信扫一扫赞赏码", "Scan with WeChat to tip")
            textSize = 13f; gravity = Gravity.CENTER
            setTextColor(activity.getColor(R.color.muted))
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        val toggle = Switch(activity).apply {
            text = L.t("在顶部显示「支持作者」入口", "Show \"Support the author\" entry")
            textSize = 14f
            isChecked = entryVisible(activity)
            setOnCheckedChangeListener { _, checked ->
                activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_SHOWN, checked).apply()
                onVisibilityChanged()
            }
        }
        column.addView(toggle, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(18) })
        column.addView(TextView(activity).apply {
            text = L.t("关掉后长按主界面「使用说明」可重新打开", "After turning off, long-press \"Guide\" on the home screen to bring it back")
            textSize = 12f; gravity = Gravity.CENTER
            setTextColor(activity.getColor(R.color.muted))
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        // 横屏/小窗高度不足时可滚动，开关与关闭按钮不被挤出屏幕。
        val scroll = ScrollView(activity).apply { addView(column) }
        AppleDialog.show(activity, content = scroll,
            buttons = listOf(AppleDialog.Button(L.t("关闭", "Close"), bold = true)))
    }
}
