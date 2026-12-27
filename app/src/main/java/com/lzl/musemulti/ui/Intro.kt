package com.lzl.musemulti.ui

import android.app.Activity
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.lzl.musemulti.R

/** 液态玻璃小工具：按压缩放、API 31+ 真模糊。 */
object GlassUi {
    fun pressScale(view: View) {
        view.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(120).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(180).start()
            }
            false
        }
    }

    fun blur(view: View, radius: Float = 24f) {
        if (Build.VERSION.SDK_INT >= 31) {
            view.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
        }
    }
}

/**
 * 首次打开的开场：苹果发布式排版，一屏一句话，大字、留白、可跳过，只播一次。
 * 功能与隐私放前面：多账号 / 完全隔离 / 只存本机不上传。
 */
object Intro {
    private val BEATS: List<Pair<String, String>> = listOf(
        "多个账号。\n一部手机。" to "所有 Muse，一处切换",
        "各登各的。\n互不串号。" to "每个账号完全隔离",
        "你的账号。\n只在你的手机里。" to "不上传 · 不追踪 · 无后端\n密码和验证码只在网页里输入"
    )

    fun maybeShow(activity: Activity) {
        // intro_seen 只存主进程自己的文件（AccountState），不与账号进程共写。
        if (com.lzl.musemulti.data.AccountState.introSeen(activity)) return
        // 覆盖安装的老用户（已有账号）不重播开场；索引异常时也不播，先让主界面报错。
        val listed = com.lzl.musemulti.data.AccountRepository(activity).listResult()
        if (listed !is com.lzl.musemulti.data.AccountRepository.ListResult.Ok ||
            listed.accounts.isNotEmpty()
        ) {
            com.lzl.musemulti.data.AccountState.setIntroSeen(activity); return
        }
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val root = activity.findViewById<ViewGroup>(android.R.id.content)

        val overlay = FrameLayout(activity).apply {
            setBackgroundResource(R.drawable.bg_gradient)
            isClickable = true
        }
        // 模糊光晕（真模糊，API 31+；低版本为柔和色块）
        val glow = View(activity).apply {
            background = activity.getDrawable(R.drawable.bg_glass_circle)
            alpha = 0.9f
        }
        overlay.addView(glow, FrameLayout.LayoutParams(dp(260), dp(260), Gravity.CENTER).apply {
            topMargin = -dp(160)
        })
        GlassUi.blur(glow, 60f)

        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(36), 0, dp(36), 0)
        }
        val orb = TextView(activity).apply {
            text = "M"; textSize = 40f; typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(activity.getColor(R.color.primary))
            background = activity.getDrawable(R.drawable.bg_glass_circle)
            elevation = dp(10).toFloat()
        }
        column.addView(orb, LinearLayout.LayoutParams(dp(96), dp(96)))
        val title = TextView(activity).apply {
            textSize = 40f; typeface = android.graphics.Typeface.DEFAULT_BOLD
            letterSpacing = -0.02f; gravity = Gravity.CENTER
            setTextColor(activity.getColor(R.color.on_surface))
            setLineSpacing(0f, 1.12f)
        }
        column.addView(title, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(36) })
        val sub = TextView(activity).apply {
            textSize = 16f; gravity = Gravity.CENTER
            setTextColor(activity.getColor(R.color.muted))
            setLineSpacing(0f, 1.35f)
        }
        column.addView(sub, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
        overlay.addView(column, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        val skip = TextView(activity).apply {
            text = "跳过"; textSize = 15f
            setTextColor(activity.getColor(R.color.muted))
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = activity.getDrawable(R.drawable.bg_glass_bar)
        }
        overlay.addView(skip, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END).apply { topMargin = dp(20); rightMargin = dp(20) })

        val start = TextView(activity).apply {
            text = "开始使用"; textSize = 17f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER; setTextColor(0xFFFFFFFF.toInt())
            background = activity.getDrawable(R.drawable.bg_primary_pill)
            elevation = dp(6).toFloat(); alpha = 0f; visibility = View.INVISIBLE
        }
        overlay.addView(start, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(54), Gravity.BOTTOM).apply {
            leftMargin = dp(24); rightMargin = dp(24); bottomMargin = dp(28)
        })
        GlassUi.pressScale(start); GlassUi.pressScale(skip)
        root.addView(overlay, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val handler = Handler(Looper.getMainLooper())
        var beat = -1
        var done = false
        fun dismiss() {
            if (done) return; done = true
            handler.removeCallbacksAndMessages(null)
            com.lzl.musemulti.data.AccountState.setIntroSeen(activity)
            overlay.animate().alpha(0f).setDuration(320).withEndAction { root.removeView(overlay) }.start()
        }
        fun showBeat() {
            beat++
            if (beat >= BEATS.size) { dismiss(); return }
            title.text = BEATS[beat].first; sub.text = BEATS[beat].second
            listOf(title, sub).forEachIndexed { i, v ->
                v.alpha = 0f; v.translationY = dp(18).toFloat()
                v.animate().alpha(1f).translationY(0f).setStartDelay(i * 90L).setDuration(520).start()
            }
            if (beat == BEATS.lastIndex) {
                start.visibility = View.VISIBLE
                start.animate().alpha(1f).setStartDelay(350).setDuration(420).start()
            } else {
                handler.postDelayed({ showBeat() }, 1250)
            }
        }
        orb.scaleX = 0.7f; orb.scaleY = 0.7f; orb.alpha = 0f
        orb.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(650).start()
        showBeat()
        overlay.setOnClickListener {
            handler.removeCallbacksAndMessages(null)
            if (beat < BEATS.lastIndex) showBeat()
        }
        skip.setOnClickListener { dismiss() }
        start.setOnClickListener { dismiss() }
    }
}
