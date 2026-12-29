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
import android.view.animation.OvershootInterpolator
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

/** 1.7.4 新增：检查更新 / 丝绸昼夜开关 / 关于页。UI 全苹果液态玻璃。 */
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
            setBackgroundColor(if (dark) 0xE6000000.toInt() else 0xF2F2F2F7.toInt())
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
            background = AppleDialog.glassBackground(activity, 26, alpha = 0xD9)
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
            background = AppleDialog.glassBackground(activity, 28, alpha = 0xD9)
        }
        card.addView(TextView(activity).apply {
            text = "◉"; textSize = 44f; gravity = Gravity.CENTER
            setTextColor(if (dark) 0xFF0A84FF.toInt() else 0xFF007AFF.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (dark) 0x33FFFFFF else 0x14007AFF)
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
                background = AppleDialog.glassBackground(activity, 18, alpha = 0xB3)
                isClickable = true
            }
            r.addView(TextView(activity).apply {
                text = icon; textSize = 19f; gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (dark) 0x33FFFFFF else 0x14007AFF)
                }
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
            val texts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(TextView(activity).apply {
                text = title; textSize = 16f; typeface = Typeface.DEFAULT_BOLD
                setTextColor(AppleDialog.titleColor(activity))
            })
            texts.addView(TextView(activity).apply {
                text = desc; textSize = 12.5f
                setTextColor(if (dark) 0xFFE5E5EA.toInt() else 0xFF3C3C43.toInt())
            })
            r.addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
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
            v.alpha = 0f; v.translationY = dp(18).toFloat()
            v.animate().alpha(1f).translationY(0f).setStartDelay(80L + i * 60L)
                .setDuration(420).setInterpolator(OvershootInterpolator(1.3f)).start()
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
        card.alpha = 0f; card.translationY = dp(24).toFloat()
        card.animate().alpha(1f).translationY(0f).setDuration(460)
            .setInterpolator(OvershootInterpolator(1.15f)).start()
    }

    // ---------- 丝绸质感昼夜开关 ----------
    /** 菜单里的外观行：左边文字（点开选跟随系统/浅/深），右边点阵弯月玻璃开关直接拨；黑/白切换只放这里，首页不放。 */
    fun themeRow(activity: Activity): View {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val dark = AppleDialog.isDark(activity)
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = AppleDialog.glassBackground(activity, 18, alpha = 0xB3)
        }
        row.addView(TextView(activity).apply {
            text = if (dark) "🌙" else "☀"; textSize = 20f; gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (dark) 0x33FFFFFF else 0x14007AFF)
            }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        val texts = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; isClickable = true
            setOnClickListener { showThemePicker(activity) }
        }
        texts.addView(TextView(activity).apply {
            text = L.t("外观", "Appearance"); textSize = 16f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(AppleDialog.titleColor(activity))
        })
        texts.addView(TextView(activity).apply {
            text = themeLabel(activity) + L.t(" · 拨开关切昼夜", " · Flip for day/night")
            textSize = 12.5f
            setTextColor(if (dark) 0xFFE5E5EA.toInt() else 0xFF3C3C43.toInt())
        })
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        val sw = SilkDayNightSwitch(activity, dark)
        sw.setOnToggle { toDark ->
            activity.getSharedPreferences("theme", Context.MODE_PRIVATE).edit()
                .putString("mode", if (toDark) "dark" else "light").apply()
            // 等丝绸滑动动画播完再重建界面，不然动画被 recreate 掐断
            sw.postDelayed({ applyTheme(activity); activity.recreate() }, 420)
        }
        row.addView(sw, LinearLayout.LayoutParams(dp(84), dp(44)))
        return row
    }

    /**
     * 深色圆角开关：黑灰轨道，玻璃凸透滑块，滑块内点阵弯月，
     * 蓝白光沿下缘溢出。黑/灰/蓝/白克制配色，无文字。
     * （轨道保留极淡丝光波纹，呼应丝绸质感。）
     */
    class SilkDayNightSwitch(context: Context, startDark: Boolean) : View(context) {
        private var t = if (startDark) 1f else 0f // 0=白天 1=夜晚
        private var dark = startDark
        private var onToggle: ((Boolean) -> Unit)? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val clip = Path()

        init {
            isClickable = true
            contentDescription = L.t("深色模式开关", "Dark mode switch")
            setOnClickListener {
                dark = !dark
                val from = t; val to = if (dark) 1f else 0f
                ValueAnimator.ofFloat(from, to).apply {
                    duration = 420
                    interpolator = OvershootInterpolator(1.15f)
                    addUpdateListener { t = it.animatedValue as Float; invalidate() }
                    start()
                }
                GlassUi.pressScale(this)
                onToggle?.invoke(dark)
            }
        }

        fun setOnToggle(cb: (Boolean) -> Unit) { onToggle = cb }

        private fun lerpColor(a: Int, b: Int, f: Float): Int {
            fun ch(shift: Int): Int {
                val x = (a shr shift) and 0xFF; val y = (b shr shift) and 0xFF
                return (x + (y - x) * f).toInt().coerceIn(0, 255)
            }
            return Color.argb(ch(24), ch(16), ch(8), ch(0))
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat(); val h = height.toFloat()
            if (w == 0f || h == 0f) return
            val f = t.coerceIn(0f, 1f)
            val density = resources.displayMetrics.density
            // 轨道上下留边，给下缘溢光留位置
            val inset = 3f * density
            rect.set(1f, inset, w - 1f, h - inset - 2f * density)
            val trackH = rect.height()
            clip.reset(); clip.addRoundRect(rect, trackH / 2f, trackH / 2f, Path.Direction.CW)

            // 下缘蓝白溢光：沿底边多层描边向外衰减，夜晚更亮
            paint.style = Paint.Style.STROKE
            for (i in 4 downTo 1) {
                paint.strokeWidth = i * 1.6f * density
                paint.color = Color.argb((f * 26 + 8).toInt() / i + 4, 120, 180, 255)
                val glow = RectF(rect).apply { inset(-i * 0.8f * density, -i * 0.8f * density) }
                val gp = Path(); gp.addRoundRect(glow, trackH / 2f, trackH / 2f, Path.Direction.CW)
                canvas.save()
                canvas.clipRect(0f, rect.centerY(), w, h) // 只让下半溢出
                canvas.drawPath(gp, paint)
                canvas.restore()
            }

            canvas.save(); canvas.clipPath(clip)
            // 深色轨道：黑灰蓝克制渐变
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(0f, rect.top, w, rect.bottom,
                intArrayOf(
                    lerpColor(0xFF3A3F47.toInt(), 0xFF0A0E18.toInt(), f),
                    lerpColor(0xFF22262E.toInt(), 0xFF101827.toInt(), f),
                    lerpColor(0xFF14171D.toInt(), 0xFF0D1526.toInt(), f)),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            canvas.drawRect(rect, paint)
            paint.shader = null
            // 极淡丝光波纹
            for (i in -2..6) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = trackH * 0.13f
                paint.color = Color.argb(if (i % 2 == 0) 14 else 10, 190, 215, 255)
                val baseX = i * w * 0.17f + t * w * 0.22f
                val path = Path()
                path.moveTo(baseX, rect.top - trackH * 0.2f)
                path.cubicTo(baseX + w * 0.09f, rect.top + trackH * 0.3f,
                    baseX - w * 0.05f, rect.top + trackH * 0.7f, baseX + w * 0.07f, rect.bottom + trackH * 0.2f)
                canvas.drawPath(path, paint)
            }
            // 顶部内高光 + 底部蓝白光沿下缘漫入
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(0f, rect.top, 0f, rect.top + trackH * 0.5f,
                intArrayOf(Color.argb(52, 255, 255, 255), Color.argb(0, 255, 255, 255)),
                null, Shader.TileMode.CLAMP)
            canvas.drawRect(rect.left, rect.top, rect.right, rect.top + trackH * 0.5f, paint)
            paint.shader = LinearGradient(0f, rect.bottom - trackH * 0.45f, 0f, rect.bottom,
                intArrayOf(Color.argb(0, 110, 170, 255),
                    Color.argb((30 + f * 95).toInt(), 140, 195, 255)),
                null, Shader.TileMode.CLAMP)
            canvas.drawRect(rect.left, rect.bottom - trackH * 0.45f, rect.right, rect.bottom, paint)
            paint.shader = null
            canvas.restore()

            // 轨道描边：上缘灰白、下缘蓝白
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.1f * density
            paint.shader = LinearGradient(0f, rect.top, 0f, rect.bottom,
                intArrayOf(Color.argb(110, 230, 235, 245),
                    Color.argb(45, 160, 170, 190),
                    Color.argb((90 + f * 130).toInt(), 150, 200, 255)),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, paint)
            paint.shader = null

            // 玻璃凸透滑块：照视频是大圆角方形玻璃块（不是圆钮），
            // 块内点阵弯月+少量消散圆点，蓝白光沿下缘/侧缘溢出。
            val knobH = trackH - 5f * density
            val knobW = knobH * 1.08f
            val knobR = knobH * 0.34f
            val cx = rect.left + knobW / 2f + 3f * density +
                (rect.width() - knobW - 6f * density) * f
            val cy = rect.centerY()
            val knob = RectF(cx - knobW / 2f, cy - knobH / 2f, cx + knobW / 2f, cy + knobH / 2f)
            // 滑块下/侧蓝白溢光：多层衰减，只往下半溢
            paint.style = Paint.Style.STROKE
            for (i in 4 downTo 1) {
                paint.strokeWidth = i * 1.7f * density
                paint.color = Color.argb(((f * 70 + 18).toInt()) / i, 120, 185, 255)
                val glow = RectF(knob).apply { inset(-i * 0.7f * density, -i * 0.7f * density) }
                canvas.save()
                canvas.clipRect(0f, cy, w, h)
                canvas.drawRoundRect(glow, knobR, knobR, paint)
                canvas.restore()
            }
            // 凸透镜面：径向渐变，高光偏左上，边缘收暗沉入暗部
            paint.style = Paint.Style.FILL
            paint.shader = RadialGradient(cx - knobW * 0.30f, cy - knobH * 0.34f, knobW * 1.05f,
                intArrayOf(
                    lerpColor(0xFF3D4657.toInt(), 0xFF2B3B58.toInt(), f),
                    lerpColor(0xFF232A38.toInt(), 0xFF16233C.toInt(), f),
                    lerpColor(0xFF12161F.toInt(), 0xFF0A1220.toInt(), f)),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            canvas.drawRoundRect(knob, knobR, knobR, paint)
            paint.shader = null
            // 顶部镜面高光斜扫
            canvas.save()
            val knobPath = Path(); knobPath.addRoundRect(knob, knobR, knobR, Path.Direction.CW)
            canvas.clipPath(knobPath)
            paint.shader = LinearGradient(knob.left, knob.top, knob.right, knob.bottom,
                intArrayOf(Color.argb(96, 255, 255, 255), Color.argb(0, 255, 255, 255)),
                floatArrayOf(0f, 0.5f), Shader.TileMode.CLAMP)
            canvas.drawRect(knob, paint)
            // 下缘蓝白光漫入块内
            paint.shader = LinearGradient(0f, knob.bottom - knobH * 0.5f, 0f, knob.bottom,
                intArrayOf(Color.argb(0, 110, 170, 255),
                    Color.argb((36 + f * 110).toInt(), 150, 200, 255)),
                null, Shader.TileMode.CLAMP)
            canvas.drawRect(knob.left, knob.bottom - knobH * 0.5f, knob.right, knob.bottom, paint)
            paint.shader = null
            canvas.restore()

            // 点阵弯月：圆点阵列裁出月牙，白天灰点、夜晚蓝白亮点
            val moonCx = cx - knobW * 0.06f
            val moonR = knobH * 0.30f
            val cutCx = moonCx + moonR * 0.52f; val cutCy = cy - moonR * 0.34f
            val cutR = moonR * 0.88f
            val step = knobH * 0.115f
            paint.style = Paint.Style.FILL
            var gy = cy - moonR
            while (gy <= cy + moonR) {
                var gx = moonCx - moonR
                while (gx <= moonCx + moonR) {
                    val inOuter = (gx - moonCx) * (gx - moonCx) + (gy - cy) * (gy - cy) <= moonR * moonR
                    val inCut = (gx - cutCx) * (gx - cutCx) + (gy - cutCy) * (gy - cutCy) <= cutR * cutR
                    if (inOuter && !inCut) {
                        paint.color = lerpColor(
                            Color.argb(170, 150, 165, 190),
                            Color.argb(250, 215, 235, 255), f)
                        canvas.drawCircle(gx, gy, knobH * 0.030f, paint)
                    }
                    gx += step
                }
                gy += step
            }
            // 消散圆点：月牙右上飘散、渐小渐淡
            val dissipate = arrayOf(
                floatArrayOf(0.30f, -0.30f, 1.0f), floatArrayOf(0.42f, -0.18f, 0.8f),
                floatArrayOf(0.50f, -0.02f, 0.62f), floatArrayOf(0.40f, 0.16f, 0.5f),
                floatArrayOf(0.55f, -0.34f, 0.55f), floatArrayOf(0.62f, -0.14f, 0.38f))
            for (dpt in dissipate) {
                paint.color = lerpColor(
                    Color.argb((110 * dpt[2]).toInt(), 150, 165, 190),
                    Color.argb((220 * dpt[2]).toInt(), 190, 220, 255), f)
                canvas.drawCircle(cx + knobW * dpt[0] * 0.62f, cy + knobH * dpt[1],
                    knobH * 0.030f * dpt[2], paint)
            }
            // 凸透高光点 + 边缘折射亮边（下缘最亮蓝白）
            paint.color = Color.argb(200, 255, 255, 255)
            canvas.drawCircle(cx - knobW * 0.30f, cy - knobH * 0.32f, knobH * 0.07f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.3f * density
            paint.shader = LinearGradient(0f, knob.top, 0f, knob.bottom,
                intArrayOf(Color.argb(170, 255, 255, 255),
                    Color.argb(36, 200, 215, 240),
                    Color.argb((130 + f * 125).toInt(), 160, 205, 255)),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            val edge = RectF(knob).apply { inset(paint.strokeWidth / 2f, paint.strokeWidth / 2f) }
            canvas.drawRoundRect(edge, knobR, knobR, paint)
            paint.shader = null
        }
    }
}
