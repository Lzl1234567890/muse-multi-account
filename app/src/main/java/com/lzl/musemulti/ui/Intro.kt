package com.lzl.musemulti.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.lzl.musemulti.R
import kotlin.math.min

/**
 * 苹果式手写 hello：逐字母设计的连笔贝塞尔中心线，
 * 用 PathMeasure 按真实弧长描绘，像一支笔顺滑写出来。
 * 白底、大留白、细描边、圆头笔触，笔尖带一点微光。
 */
class HelloHandwritingView(context: android.content.Context) : View(context) {

    // 每段：起点、控制点1、控制点2、终点。坐标系 100 x 50，基线 y≈41。
    private val segments = arrayOf(
        floatArrayOf(5f,42f, 6f,28f, 8f,12f, 11f,6f),
        floatArrayOf(11f,6f, 13.5f,3.5f, 14f,8f, 12f,16f),
        floatArrayOf(12f,16f, 10.5f,24f, 8.5f,34f, 8f,42f),
        floatArrayOf(8f,42f, 10f,34f, 13f,29f, 16.5f,29.5f),
        floatArrayOf(16.5f,29.5f, 19.5f,30f, 20f,36f, 20f,42f),
        floatArrayOf(20f,42f, 22f,36f, 24f,31f, 27f,30f),
        floatArrayOf(27f,30f, 30f,29f, 31f,32f, 28.5f,34.5f),
        floatArrayOf(28.5f,34.5f, 26f,36.5f, 23.5f,37f, 24f,40f),
        floatArrayOf(24f,40f, 24.5f,43f, 29f,42.5f, 33f,39f),
        floatArrayOf(33f,39f, 36f,27f, 39f,13f, 42f,6f),
        floatArrayOf(42f,6f, 44f,3f, 45f,7f, 43.5f,15f),
        floatArrayOf(43.5f,15f, 42f,24f, 40f,35f, 40f,42f),
        floatArrayOf(40f,42f, 43f,30f, 46f,14f, 50f,6.5f),
        floatArrayOf(50f,6.5f, 52f,4f, 53f,8f, 51.5f,16f),
        floatArrayOf(51.5f,16f, 50f,25f, 48.5f,36f, 48.5f,42f),
        floatArrayOf(48.5f,42f, 52f,38f, 55f,33f, 58f,30.5f),
        floatArrayOf(58f,30.5f, 62f,27.5f, 67f,29f, 67.5f,34f),
        floatArrayOf(67.5f,34f, 68f,39.5f, 63f,43f, 59f,42f),
        floatArrayOf(59f,42f, 55.5f,41f, 55f,35f, 58f,30.5f),
        floatArrayOf(58f,30.5f, 62f,34f, 66f,36.5f, 71f,35f),
        floatArrayOf(71f,35f, 76f,33.5f, 81f,29f, 86f,25f)
    )

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val tipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private var fullPath: Path? = null
    private var measure: PathMeasure? = null
    private var fraction = 0f
    private var animator: ValueAnimator? = null
    var onFinished: (() -> Unit)? = null

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w == 0 || h == 0) return
        val sx = w / 92f
        val sy = h / 50f
        val path = Path()
        segments.forEachIndexed { i, s ->
            if (i == 0) path.moveTo(s[0] * sx, s[1] * sy)
            path.cubicTo(s[2] * sx, s[3] * sy, s[4] * sx, s[5] * sy, s[6] * sx, s[7] * sy)
        }
        fullPath = path
        measure = PathMeasure(path, false)
        strokePaint.strokeWidth = h * 0.052f
        strokePaint.shader = LinearGradient(
            0f, 0f, w.toFloat(), 0f,
            intArrayOf(0xFF00CFFF.toInt(), 0xFF7CFF4F.toInt(), 0xFFFFE600.toInt(),
                0xFFFF9500.toInt(), 0xFFFF2D78.toInt(), 0xFF8B5CFF.toInt(), 0xFF3B82F6.toInt()),
            floatArrayOf(0f, 0.2f, 0.32f, 0.48f, 0.64f, 0.84f, 1f), Shader.TileMode.CLAMP
        )
    }

    fun start() {
        animator?.cancel()
        fraction = 0f
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2600
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { fraction = it.animatedValue as Float; invalidate() }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) { onFinished?.invoke() }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() { animator?.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val m = measure ?: return
        if (fraction <= 0f) return
        val segment = Path()
        m.getSegment(0f, m.length * fraction, segment, true)
        // 霓虹光晕：宽而淡的外辉光 + 中层 + 明亮核心
        val coreWidth = strokePaint.strokeWidth
        strokePaint.alpha = 46; strokePaint.strokeWidth = coreWidth * 3.4f
        strokePaint.maskFilter = android.graphics.BlurMaskFilter(coreWidth * 1.6f, android.graphics.BlurMaskFilter.Blur.NORMAL)
        canvas.drawPath(segment, strokePaint)
        strokePaint.alpha = 110; strokePaint.strokeWidth = coreWidth * 1.9f
        strokePaint.maskFilter = android.graphics.BlurMaskFilter(coreWidth * 0.8f, android.graphics.BlurMaskFilter.Blur.NORMAL)
        canvas.drawPath(segment, strokePaint)
        strokePaint.alpha = 255; strokePaint.strokeWidth = coreWidth; strokePaint.maskFilter = null
        canvas.drawPath(segment, strokePaint)
        if (fraction < 1f) {
            val pos = FloatArray(2); val tan = FloatArray(2)
            m.getPosTan(m.length * fraction, pos, tan)
            tipPaint.color = 0x55FFFFFF
            canvas.drawCircle(pos[0], pos[1], strokePaint.strokeWidth * 1.9f, tipPaint)
            tipPaint.color = Color.WHITE
            canvas.drawCircle(pos[0], pos[1], strokePaint.strokeWidth * 0.55f, tipPaint)
        }
    }
}


/** 苹果激活式多语言问候：渐变字从左到右逐笔描出（clip 揭示+笔尖光点）。 */
class GreetingView(context: android.content.Context) : View(context) {
    var text: String = ""
    var fraction = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (text.isEmpty() || fraction <= 0f) return
        paint.textSize = height * 0.52f
        val tw = paint.measureText(text)
        if (tw > width * 0.92f) paint.textSize *= (width * 0.92f / tw)
        val w2 = paint.measureText(text)
        paint.shader = LinearGradient(width/2f-w2/2, 0f, width/2f+w2/2, 0f,
            intArrayOf(0xFF00CFFF.toInt(), 0xFF7CFF4F.toInt(), 0xFFFFE600.toInt(),
                0xFFFF9500.toInt(), 0xFFFF2D78.toInt(), 0xFF8B5CFF.toInt()),
            floatArrayOf(0f,0.2f,0.4f,0.6f,0.8f,1f), Shader.TileMode.CLAMP)
        val fm = paint.fontMetrics
        val y = height/2f - (fm.ascent+fm.descent)/2f
        canvas.save()
        canvas.clipRect(width/2f-w2/2-4, 0f, width/2f-w2/2 + w2*fraction + 4, height.toFloat())
        canvas.drawText(text, width/2f, y, paint)
        canvas.restore()
        if (fraction < 1f) {
            val tip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF7D2AE8.toInt() }
            canvas.drawCircle(width/2f-w2/2 + w2*fraction, y - paint.textSize*0.35f, height*0.035f, tip)
        }
    }
    fun reveal(done: () -> Unit) {
        ValueAnimator.ofFloat(0f,1f).apply {
            duration = 750; interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { fraction = it.animatedValue as Float; invalidate() }
            addListener(object: AnimatorListenerAdapter(){
                override fun onAnimationEnd(a: Animator) { done() }
            }); start()
        }
    }
}

/** 弹性动效（抖音弹性那套）：果冻挤压拉伸 + 物理弹簧回弹。
 * 按下横向拉、纵向压（squash & stretch），松手用阻尼振荡弹簧
 * 过冲回弹几次再稳住，带入手势速度感；不是固定时长淡入淡出。 */
object GlassUi {
    fun pressScale(view: View) {
        var spring: ValueAnimator? = null
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    spring?.cancel(); v.animate().cancel()
                    // 果冻挤压：压扁纵向、横向鼓出
                    v.animate().scaleX(1.03f).scaleY(0.92f)
                        .setDuration(110).setInterpolator(DecelerateInterpolator()).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel(); spring?.cancel()
                    val fromX = v.scaleX; val fromY = v.scaleY
                    spring = ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = 520
                        addUpdateListener { a ->
                            val t = a.animatedValue as Float
                            // 阻尼振荡：e^-5t * cos(2π·2t)，过冲后衰减落回 1
                            val k = kotlin.math.exp(-5.0 * t) *
                                kotlin.math.cos(2.0 * Math.PI * 2.0 * t)
                            v.scaleX = (1.0 + (fromX - 1.0) * k).toFloat()
                            v.scaleY = (1.0 + (fromY - 1.0) * k).toFloat()
                        }
                        start()
                    }
                }
            }
            false
        }
    }

    /** 入场弹簧弹出：从小到大过冲回弹，交错延迟用。 */
    fun popIn(view: View, delayMs: Long = 0) {
        view.scaleX = 0.6f; view.scaleY = 0.6f; view.alpha = 0f
        view.animate().alpha(1f).setDuration(160).setStartDelay(delayMs).start()
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 620; startDelay = delayMs
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                val k = kotlin.math.exp(-4.5 * t) *
                    kotlin.math.cos(2.0 * Math.PI * 1.8 * t)
                val s = (1.0 + (0.6 - 1.0) * k).toFloat()
                view.scaleX = s; view.scaleY = s
            }
            start()
        }
    }
}

/** 指引遮罩：暗色蒙版挖出高亮洞，洞外一圈呼吸光环。 */
private class TourScrimView(context: android.content.Context) : View(context) {
    var hole: RectF = RectF()
    var holeOval: Boolean = false
    var pulse = 0f
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB3000000.toInt() }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.WHITE
    }
    private var pulseAnimator: ValueAnimator? = null

    fun startPulse() {
        pulseAnimator?.cancel()
        pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1400
            repeatCount = ValueAnimator.INFINITE
            interpolator = DecelerateInterpolator()
            addUpdateListener { pulse = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() { pulseAnimator?.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val d = resources.displayMetrics.density
        // 圆圈按钮的高亮洞必须是正圆；方形圆角洞会把圆按钮衬成方形大白块
        val radius = if (holeOval) min(hole.width(), hole.height()) / 2f else 20f * d
        val path = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
            if (holeOval) addOval(hole, Path.Direction.CW)
            else addRoundRect(hole, radius, radius, Path.Direction.CW)
        }
        canvas.drawPath(path, scrimPaint)
        // 呼吸光环：向外扩散并淡出
        val grow = pulse * 10f * d
        ringPaint.strokeWidth = 2.5f * d
        ringPaint.alpha = (200 * (1f - pulse)).toInt()
        val grown = RectF(hole.left - grow, hole.top - grow, hole.right + grow, hole.bottom + grow)
        if (holeOval) canvas.drawOval(grown, ringPaint)
        else canvas.drawRoundRect(grown, radius + grow, radius + grow, ringPaint)
        // 贴边白描边
        ringPaint.alpha = 255
        ringPaint.strokeWidth = 2f * d
        if (holeOval) canvas.drawOval(hole, ringPaint)
        else canvas.drawRoundRect(hole, radius, radius, ringPaint)
    }
}

/**
 * 首次引导：先白底手写 hello，再在真实主界面上分步高亮指引每个区域。
 * 老用户升级到新版引导后也会看一次；之后主界面「使用说明 ›」随时重看。
 */
object Intro {

    private data class Step(
        val targetId: Int, val title: String, val desc: String,
        val maxHeightDp: Int = 0, val skipIfHidden: Boolean = false,
        val circular: Boolean = false
    )

    private fun steps() = listOf(
        Step(R.id.btn_add, L.t("① 添加账号", "① Add account"),
            L.t("中间这个按钮，起个名字就能登录一个新号。最多放 20 个号。", "This button in the middle: name it and sign in to a new account. Up to 20 accounts.")),
        Step(R.id.btn_menu, L.t("② 左边圆圈菜单", "② Circle menu on the left"),
            L.t("其余功能全收在这里：指挥官、支持作者、使用说明。点圆圈从左边滑出来。", "Everything else lives here: Commander, Support, Guide. Tap the circle and it slides in from the left."),
            circular = true),
        Step(R.id.account_list, L.t("③ 点名字切换", "③ Tap a name to switch"),
            L.t("点哪一行就进哪个号，不用退出重登。长按一行可备注、置顶、清缓存、删除。\n各号完全隔离不串号，登录态只存本机。进账号后，底部磨砂透镜可以横着拖。", "Tap a row to enter that account — no sign-out needed. Long-press for note, pin, clear cache, delete.\nAccounts are fully isolated; logins stay on this device. Inside an account, drag the frosted lens at the bottom sideways."),
            maxHeightDp = 210)
    )

    fun maybeShow(activity: Activity) {
        // 像苹果激活：只有第一次用的人必须走完 hello + 一步步指引，
        // 不能跳过、不会自动消失，必须点「完成」才进主界面。
        // 本版引导版本升到 8，老用户升级后强制播一次验收，之后不再播。
        if (com.lzl.musemulti.data.AccountState.introVersion(activity) >= 8) return
        activity.window.decorView.post { show(activity) }
    }

    fun isShowing(activity: Activity): Boolean =
        activity.findViewById<ViewGroup>(android.R.id.content)
            .findViewWithTag<View>("intro_overlay") != null

    /** 展示引导：首次 hello 开场 → 分步高亮指引；重看（replay）不播 hello，直接指引。 */
    fun show(activity: Activity, replay: Boolean = false) {
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        if (root.findViewWithTag<View>("intro_overlay") != null) return
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        // ---------- 第一幕：白底 hello ----------
        val overlay = FrameLayout(activity).apply {
            tag = "intro_overlay"
            setBackgroundColor(Color.BLACK)
            isClickable = true
        }
        val hello = HelloHandwritingView(activity)
        overlay.addView(hello, FrameLayout.LayoutParams(dp(330), dp(165), Gravity.CENTER).apply {
            bottomMargin = dp(90)
        })
        val subtitle = TextView(activity).apply {
            text = L.t("欢迎使用 Muse 多账号", "Welcome to Muse Multi-Account")
            textSize = 17f; gravity = Gravity.CENTER
            setTextColor(0xFFAEAEB2.toInt())
            alpha = 0f
        }
        overlay.addView(subtitle, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER).apply { topMargin = dp(70) })
        val begin = TextView(activity).apply {
            text = L.t("下一步", "Next"); textSize = 17f; typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dp(27).toFloat(); setColor(0xFF0071E3.toInt())
            }
            alpha = 0f; visibility = View.INVISIBLE
        }
        overlay.addView(begin, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(54), Gravity.BOTTOM).apply {
            leftMargin = dp(28); rightMargin = dp(28); bottomMargin = dp(36)
        })
        GlassUi.pressScale(begin)
        // hello 之后选语言：中文 / English，选完副标题和按钮立刻变
        val langRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            alpha = 0f; visibility = View.INVISIBLE
        }
        // 选语言不立刻走：选中高亮打勾，底部出「下一步/Next」确认；
        // 点错了在点下一步之前随时点另一个改回来。
        var selectedEnglish: Boolean? = null
        lateinit var zhBtn: TextView
        lateinit var enBtn: TextView
        fun paintLangButtons() {
            fun paint(btn: TextView, label: String, english: Boolean) {
                val selected = selectedEnglish == english
                btn.text = if (selected) "$label ✓" else label
                btn.background = GradientDrawable().apply {
                    cornerRadius = dp(27).toFloat()
                    setColor(if (selected) 0xFF0071E3.toInt() else 0xFF3A3A3C.toInt())
                    if (selected) setStroke(dp(2), Color.WHITE)
                }
            }
            paint(zhBtn, "中文", false)
            paint(enBtn, "English", true)
        }
        fun langButton(label: String, english: Boolean): TextView = TextView(activity).apply {
            text = label; textSize = 17f; typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            setPadding(dp(34), dp(13), dp(34), dp(13))
            background = GradientDrawable().apply {
                cornerRadius = dp(27).toFloat()
                setColor(0xFF3A3A3C.toInt())
            }
            setOnClickListener {
                selectedEnglish = english
                L.set(activity, english)
                (activity as? MainActivity)?.onLanguageChanged()
                paintLangButtons()
                subtitle.text = L.t("欢迎使用 Muse 多账号", "Welcome to Muse Multi-Account")
                begin.text = L.t("下一步", "Next")
                if (begin.visibility != View.VISIBLE) {
                    begin.visibility = View.VISIBLE
                    begin.alpha = 0f
                    begin.animate().alpha(1f).setDuration(400).start()
                }
            }
        }
        zhBtn = langButton("中文", false); enBtn = langButton("English", true)
        GlassUi.pressScale(zhBtn); GlassUi.pressScale(enBtn)
        langRow.addView(zhBtn)
        langRow.addView(enBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(16) })
        overlay.addView(langRow, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM).apply { bottomMargin = dp(110) })
        root.addView(overlay, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        var finished = false
        fun markSeen() = com.lzl.musemulti.data.AccountState.setIntroSeen(activity)
        fun dismissAll() {
            if (finished) return; finished = true
            markSeen()
            overlay.animate().alpha(0f).setDuration(280)
                .withEndAction { root.removeView(overlay) }.start()
        }

        // ---------- 第二幕：真实界面分步高亮 ----------
        fun startTour() {
            if (finished) return
            val allSteps = steps().filter { step ->
                val v = activity.findViewById<View>(step.targetId)
                v != null && (!step.skipIfHidden || v.visibility == View.VISIBLE)
            }
            if (allSteps.isEmpty()) { dismissAll(); return }

            // 撤掉 hello 层，换上高亮遮罩（不挡真实界面被看见）
            root.removeView(overlay)
            val tour = FrameLayout(activity).apply {
                tag = "intro_overlay"; isClickable = true
            }
            val scrim = TourScrimView(activity)
            tour.addView(scrim, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

            // 指引卡压在暗蒙版上，半透明玻璃会让正文发灰看不清（英文尤其）：
            // 卡面改近乎不透明，正文用最深/最亮一档，拉满对比。
            val dark = AppleDialog.isDark(activity)
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(18), dp(20), dp(14))
                // 指引卡必须实底不透字：液态玻璃渐变的 alpha 打折后仍透，
                // 压在暗蒙版上正文发灰、底下字透出来。改纯实色+发丝描边。
                background = GradientDrawable().apply {
                    cornerRadius = dp(24).toFloat()
                    setColor(if (dark) 0xFF1C1C1E.toInt() else 0xFFFFFFFF.toInt())
                    setStroke(maxOf(1, dp(1) / 2),
                        if (dark) 0xFF48484A.toInt() else 0xFFD1D1D6.toInt())
                }
                elevation = dp(12).toFloat()
            }
            val cardTitle = TextView(activity).apply {
                textSize = 20f; typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (dark) Color.WHITE else 0xFF000000.toInt())
            }
            val cardDesc = TextView(activity).apply {
                textSize = 15.5f
                setTextColor(if (dark) 0xFFF2F2F7.toInt() else 0xFF1D1D1F.toInt())
                setLineSpacing(0f, 1.35f)
            }
            val bottomRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            val back = TextView(activity).apply {
                text = L.t("‹ 返回", "‹ Back")
                textSize = 16f; typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(if (dark) 0xFF0A84FF.toInt() else 0xFF007AFF.toInt())
                setPadding(dp(10), dp(10), dp(14), dp(10))
                visibility = View.GONE
            }
            val dots = TextView(activity).apply {
                textSize = 13f; typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (dark) 0xFFC7C7CC.toInt() else 0xFF48484A.toInt())
            }
            val next = TextView(activity).apply {
                textSize = 16f; typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER; setTextColor(Color.WHITE)
                setPadding(dp(22), dp(10), dp(22), dp(10))
                background = GradientDrawable().apply {
                    cornerRadius = dp(22).toFloat(); setColor(0xFF0071E3.toInt())
                }
            }
            bottomRow.addView(back)
            bottomRow.addView(dots, LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            bottomRow.addView(next)
            card.addView(cardTitle)
            card.addView(cardDesc, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(8) })
            card.addView(bottomRow, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(14) })
            tour.addView(card, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { leftMargin = dp(20); rightMargin = dp(20) })
            GlassUi.pressScale(next)
            root.addView(tour, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            scrim.startPulse()

            var index = -1
            var holeAnimator: ValueAnimator? = null
            fun endTour() {
                if (finished) return; finished = true
                markSeen()
                (activity as? MainActivity)?.onLanguageChanged()
                holeAnimator?.cancel()
                tour.animate().alpha(0f).setDuration(280)
                    .withEndAction { root.removeView(tour) }.start()
            }
            fun rectOf(step: Step): RectF {
                val target = activity.findViewById<View>(step.targetId)
                val tLoc = IntArray(2); val rLoc = IntArray(2)
                target.getLocationOnScreen(tLoc); root.getLocationOnScreen(rLoc)
                val pad = dp(8).toFloat()
                var height = target.height.toFloat()
                if (step.maxHeightDp > 0) height = min(height, dp(step.maxHeightDp).toFloat())
                // 列表为空时 ListView 可能被 GONE，改高亮空状态卡片区域
                if (target.visibility != View.VISIBLE || target.height == 0) {
                    val empty = activity.findViewById<View>(R.id.empty_view)
                    if (empty != null) {
                        empty.getLocationOnScreen(tLoc)
                        height = min(empty.height.toFloat(), dp(210).toFloat())
                        return RectF(
                            tLoc[0] - rLoc[0] - pad, tLoc[1] - rLoc[1] - pad,
                            tLoc[0] - rLoc[0] + empty.width + pad,
                            tLoc[1] - rLoc[1] + height + pad)
                    }
                }
                return RectF(
                    tLoc[0] - rLoc[0] - pad, tLoc[1] - rLoc[1] - pad,
                    tLoc[0] - rLoc[0] + target.width + pad,
                    tLoc[1] - rLoc[1] + height + pad)
            }
            fun showStep() {
                index++
                if (index >= allSteps.size) { endTour(); return }
                val step = allSteps[index]
                cardTitle.text = step.title
                cardDesc.text = step.desc
                dots.text = allSteps.indices.joinToString(" ") { if (it == index) "●" else "○" } +
                    "  ${index + 1}/${allSteps.size}"
                next.text = if (index == allSteps.lastIndex) L.t("完成", "Done") else L.t("下一步", "Next")
                // 第一步可返回语言页重选（误点选错语言不用走完）；重看指引不播 hello，不给返回
                back.visibility = if (index == 0 && !replay) View.VISIBLE else View.GONE
                scrim.holeOval = step.circular
                val targetRect = rectOf(step)
                // 卡片放高亮区上方还是下方：高亮在下半屏就放上面，反之放下面
                card.post {
                    val lp = card.layoutParams as FrameLayout.LayoutParams
                    val gap = dp(18)
                    lp.topMargin = if (targetRect.centerY() > root.height * 0.52f) {
                        (targetRect.top - gap - card.height).toInt()
                            .coerceAtLeast(dp(24))
                    } else {
                        (targetRect.bottom + gap).toInt()
                            .coerceAtMost(root.height - card.height - dp(24))
                    }
                    card.layoutParams = lp
                }
                // 高亮框平滑滑到下一个区域
                val from = RectF(scrim.hole)
                if (from.isEmpty) {
                    scrim.hole = targetRect; scrim.invalidate()
                } else {
                    holeAnimator?.cancel()
                    holeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = 380
                        interpolator = DecelerateInterpolator()
                        addUpdateListener {
                            val t = it.animatedValue as Float
                            scrim.hole = RectF(
                                from.left + (targetRect.left - from.left) * t,
                                from.top + (targetRect.top - from.top) * t,
                                from.right + (targetRect.right - from.right) * t,
                                from.bottom + (targetRect.bottom - from.bottom) * t)
                            scrim.invalidate()
                        }
                        start()
                    }
                }
                card.alpha = 0f; card.translationY = dp(14).toFloat()
                card.animate().alpha(1f).translationY(0f).setDuration(360)
                    .setInterpolator(DecelerateInterpolator()).start()
            }
            next.setOnClickListener { showStep() }
            GlassUi.pressScale(back)
            back.setOnClickListener {
                // 回到语言选择页重选，选完点「下一步/Next」再进指引
                holeAnimator?.cancel()
                root.removeView(tour)
                subtitle.text = "选择语言 · Choose language"
                subtitle.alpha = 1f
                langRow.visibility = View.VISIBLE
                langRow.alpha = 1f
                begin.text = L.t("下一步", "Next")
                begin.visibility = View.VISIBLE
                begin.alpha = 1f
                if (overlay.parent == null) root.addView(overlay, ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
            tour.post { showStep() }
        }

        hello.onFinished = {
            // 只播英文 hello 一遍，写完先选语言，选完出现「开始指引」。
            if (!finished) {
                subtitle.text = "选择语言 · Choose language"
                subtitle.animate().alpha(1f).setDuration(500).start()
                langRow.visibility = View.VISIBLE
                langRow.animate().alpha(1f).setDuration(500).start()
            }
        }
        begin.setOnClickListener { startTour() }
        if (replay) {
            // 再次指引不用再看 hello，只有第一次看。
            root.removeView(overlay)
            root.post { startTour() }
        } else {
            // 强制观看：点空白不跳过，必须等 hello 写完点「开始指引」。
            hello.post { hello.start() }
        }
    }
}
