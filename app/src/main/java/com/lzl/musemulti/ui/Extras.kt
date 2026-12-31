package com.lzl.musemulti.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import com.lzl.musemulti.R
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** 检查更新 / 外观三档 / 关于页。UI 精简扁平（1.8.0）。 */
object Extras {
    const val REPO = "Lzl1234567890/muse-multi-account"

    // ---------- 深色模式 ----------
    fun applyTheme(context: Context) {
        val mode = context.getSharedPreferences("theme", Context.MODE_PRIVATE)
            .getString("mode", "system")
        AppCompatDelegate.setDefaultNightMode(when (mode) {
            "light" -> AppCompatDelegate.MODE_NIGHT_NO
            "dark" -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        })
    }

    fun themeLabel(context: Context): String =
        when (context.getSharedPreferences("theme", Context.MODE_PRIVATE).getString("mode", "system")) {
            "light" -> L.t("浅色 · 点按切换", "Light · Tap to switch")
            "dark" -> L.t("深色 · 点按切换", "Dark · Tap to switch")
            else -> L.t("跟随系统 · 点按切换", "Follow system · Tap to switch")
        }

    fun showThemePicker(activity: Activity) {
        val cur = activity.getSharedPreferences("theme", Context.MODE_PRIVATE)
            .getString("mode", "system")
        fun pick(mode: String) {
            activity.getSharedPreferences("theme", Context.MODE_PRIVATE).edit()
                .putString("mode", mode).apply()
            applyTheme(activity)
            activity.recreate()
        }
        AppleDialog.show(activity, title = L.t("外观", "Appearance"), buttons = listOf(
            AppleDialog.Button(L.t("跟随系统", "Follow system"), bold = cur == "system") { pick("system") },
            AppleDialog.Button(L.t("浅色", "Light"), bold = cur == "light") { pick("light") },
            AppleDialog.Button(L.t("深色", "Dark"), bold = cur == "dark") { pick("dark") },
            AppleDialog.Button(L.t("取消", "Cancel"))))
    }

    // ---------- 检查更新（GitHub 最新 release，无需自建服务器） ----------
    private fun parseVersion(v: String): List<Int> =
        v.trim().removePrefix("v").removePrefix("V")
            .split(".", "-", "_").map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }

    private fun isNewer(latest: String, current: String): Boolean {
        val a = parseVersion(latest); val b = parseVersion(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    fun checkUpdate(activity: Activity) {
        val current = runCatching {
            activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: "0"
        }.getOrDefault("0")
        Toast.makeText(activity, L.t("正在检查更新…", "Checking for updates…"), Toast.LENGTH_SHORT).show()
        Thread {
            var title: String; var message: String; var downloadUrl: String? = null
            try {
                val conn = (URL("https://api.github.com/repos/$REPO/releases/latest")
                    .openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000; readTimeout = 10000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "muse-multi-account")
                }
                val code = conn.responseCode
                if (code == 404) {
                    title = L.t("暂无发布版本", "No releases yet")
                    message = L.t("GitHub 仓库还没有正式 release。\n当前版本 $current",
                        "No formal release on GitHub yet.\nCurrent version $current")
                } else if (code !in 200..299) {
                    title = L.t("检查失败", "Check failed")
                    message = L.t("GitHub 返回 $code，稍后再试。\n当前版本 $current",
                        "GitHub returned $code. Try again later.\nCurrent version $current")
                } else {
                    val json = JSONObject(conn.inputStream.bufferedReader().readText())
                    val tag = json.optString("tag_name", "")
                    val page = json.optString("html_url", "https://github.com/$REPO/releases")
                    val assets = json.optJSONArray("assets")
                    var apk: String? = null
                    if (assets != null) for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        if (a.optString("name").endsWith(".apk", true)) {
                            apk = a.optString("browser_download_url"); break
                        }
                    }
                    downloadUrl = apk ?: page
                    if (tag.isNotBlank() && isNewer(tag, current)) {
                        title = L.t("有新版本 $tag", "New version $tag available")
                        message = L.t("当前版本 $current\n点「去下载」打开 GitHub 下载新版，覆盖安装不丢账号。",
                            "Current version $current\nTap Download to get it from GitHub. Installing over keeps your accounts.")
                    } else {
                        title = L.t("已是最新版本", "You are up to date")
                        message = L.t("当前版本 $current\nGitHub 最新 ${tag.ifBlank { "—" }}",
                            "Current version $current\nLatest on GitHub: ${tag.ifBlank { "—" }}")
                        downloadUrl = null
                    }
                }
            } catch (e: Exception) {
                title = L.t("检查失败", "Check failed")
                message = L.t("连不上 GitHub（${e.javaClass.simpleName}），检查网络/代理后再试。\n当前版本 $current",
                    "Could not reach GitHub (${e.javaClass.simpleName}). Check network/proxy and retry.\nCurrent version $current")
            }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                val buttons = mutableListOf<AppleDialog.Button>()
                downloadUrl?.let { url ->
                    buttons += AppleDialog.Button(L.t("去下载", "Download"), bold = true) {
                        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    }
                }
                buttons += AppleDialog.Button(L.t("好", "OK"), bold = downloadUrl == null)
                AppleDialog.show(activity, title = title, message = message, buttons = buttons)
            }
        }.start()
    }

    // ---------- 关于页 ----------
    private var aboutOverlay: View? = null
    fun closeAbout(): Boolean {
        val overlay = aboutOverlay ?: return false
        aboutOverlay = null
        overlay.animate().alpha(0f).setDuration(200)
            .withEndAction { (overlay.parent as? ViewGroup)?.removeView(overlay) }.start()
        return true
    }

    fun showAbout(activity: Activity) {
        if (aboutOverlay != null) return
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val dark = AppleDialog.isDark(activity)
        val version = runCatching {
            activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: ""
        }.getOrDefault("")

        val overlay = FrameLayout(activity).apply {
            isClickable = true
            setBackgroundColor(if (dark) 0xFF000000.toInt() else 0xFFF5F5F7.toInt())
        }
        val scroll = ScrollView(activity)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(52), dp(20), dp(32))
        }
        // 返回圆钮（无阴影扣干净）
        val back = TextView(activity).apply {
            text = "‹"; textSize = 28f; gravity = Gravity.CENTER
            setTextColor(AppleDialog.titleColor(activity))
            background = AppleDialog.glassBackground(activity, 22)
            elevation = 0f; translationZ = 0f; clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) {
                    o.setOval(0, 0, v.width, v.height)
                }
            }
            GlassUi.pressScale(this)
            setOnClickListener { closeAbout() }
        }
        col.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(28), dp(24), dp(28))
            background = AppleDialog.glassBackground(activity, 16)
        }
        card.addView(TextView(activity).apply {
            text = "◉"; textSize = 44f; gravity = Gravity.CENTER
            setTextColor(AppleDialog.accent(activity))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (dark) 0xFF2C2C2E.toInt() else 0xFFEDEDF0.toInt())
            }
        }, LinearLayout.LayoutParams(dp(84), dp(84)))
        card.addView(TextView(activity).apply {
            text = L.t("Muse 多账号管理器", "Muse Multi-Account"); textSize = 24f
            typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setTextColor(AppleDialog.titleColor(activity))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        card.addView(TextView(activity).apply {
            text = L.t("版本 $version", "Version $version"); textSize = 14f; gravity = Gravity.CENTER
            setTextColor(AppleDialog.mutedColor(activity))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        card.addView(TextView(activity).apply {
            text = L.t(
                "一部安卓手机管理最多 20 个 Muse 账号。\n每号独立进程隔离、互不串号；\n登录态只存本机，无后端、无统计、无广告，\n作者收不到你的登录凭据。\n个人开发的非官方工具，与 Muse / Meta 无关。",
                "Manage up to 20 Muse accounts on one Android phone.\nEach account is isolated in its own process.\nLogins stay on device only — no backend, no analytics, no ads.\nThe author never receives your credentials.\nUnofficial personal project, not affiliated with Muse / Meta.")
            textSize = 14.5f; gravity = Gravity.CENTER; setLineSpacing(0f, 1.45f)
            setTextColor(AppleDialog.bodyColor(activity))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        col.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })

        fun row(icon: String, title: String, desc: String, action: () -> Unit): View {
            val r = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = AppleDialog.glassBackground(activity, 12)
                isClickable = true
            }
            val texts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(TextView(activity).apply {
                text = title; textSize = 16f; typeface = Typeface.DEFAULT_BOLD
                setTextColor(AppleDialog.titleColor(activity))
            })
            texts.addView(TextView(activity).apply {
                text = desc; textSize = 12.5f
                setTextColor(if (dark) 0xFFE5E5EA.toInt() else 0xFF3C3C43.toInt())
            })
            r.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            r.addView(TextView(activity).apply {
                text = "›"; textSize = 20f; setTextColor(AppleDialog.mutedColor(activity))
            })
            GlassUi.pressScale(r)
            r.setOnClickListener { action() }
            return r
        }
        val rows = listOf(
            row("↻", L.t("检查更新", "Check for updates"), L.t("查 GitHub 最新 release", "Check the latest GitHub release")) { checkUpdate(activity) },
            row("⌘", "GitHub", "github.com/$REPO") {
                runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/$REPO"))) }
            },
            row("⚖", L.t("开源协议", "License"), L.t("MIT · 开源免费", "MIT · Free and open source")) {
                runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/$REPO/blob/main/LICENSE"))) }
            }
        )
        rows.forEachIndexed { i, v ->
            col.addView(v, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = if (i == 0) dp(16) else dp(10)
            })
            v.alpha = 0f; v.translationY = dp(8).toFloat()
            v.animate().alpha(1f).translationY(0f)
                .setDuration(200).setInterpolator(DecelerateInterpolator()).start()
        }
        col.addView(TextView(activity).apply {
            text = L.t("登录态只存本机 · 覆盖安装保留已绑定账号", "Logins stay on device · Updating keeps your accounts")
            textSize = 12.5f; gravity = Gravity.CENTER
            setTextColor(AppleDialog.mutedColor(activity))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(22) })

        scroll.addView(col)
        overlay.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        root.addView(overlay, ViewGroup.LayoutParams(-1, -1))
        aboutOverlay = overlay
        overlay.alpha = 0f
        overlay.animate().alpha(1f).setDuration(240)
            .setInterpolator(DecelerateInterpolator()).start()
        card.alpha = 0f; card.translationY = dp(8).toFloat()
        card.animate().alpha(1f).translationY(0f).setDuration(200)
            .setInterpolator(DecelerateInterpolator()).start()
    }

    // ---------- 外观行（菜单里，点开选跟随系统/浅/深） ----------
    fun themeRow(activity: Activity): View {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val dark = AppleDialog.isDark(activity)
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(12), dp(4), dp(12))
            isClickable = true
            setOnClickListener { showThemePicker(activity) }
        }
        val texts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(activity).apply {
            text = L.t("外观", "Appearance"); textSize = 17f
            setTextColor(AppleDialog.titleColor(activity))
        })
        texts.addView(TextView(activity).apply {
            text = themeLabel(activity); textSize = 12.5f
            setTextColor(AppleDialog.mutedColor(activity))
        })
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(TextView(activity).apply {
            text = "›"; textSize = 20f; setTextColor(AppleDialog.mutedColor(activity))
        })
        GlassUi.pressScale(row)
        return row
    }
}
