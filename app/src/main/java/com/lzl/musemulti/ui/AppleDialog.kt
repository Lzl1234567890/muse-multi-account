package com.lzl.musemulti.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 苹果风液态玻璃弹窗：半透明渐变玻璃 + 高光描边 + 背景模糊（API 31+），
 * 标题/正文/按钮三级字阶，按钮区发丝线分隔，入场弹性缩放。
 * 替代系统 AlertDialog 的廉价默认样式，全应用弹窗统一走这里。
 */
object AppleDialog {

    data class Button(
        val text: String,
        val destructive: Boolean = false,
        val bold: Boolean = false,
        val action: (() -> Unit)? = null
    )

    fun isDark(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    /**
     * 苹果液态玻璃：不是一块半透明白——
     * 透光填充（上亮下透）+ 左上镜面高光斜扫 + 边缘折射亮边
     * （顶边最亮、两侧渐弱、底边微光）+ 内侧第二道高光 + 底部透光带。
     */
    fun glassBackground(context: Context, radiusDp: Int, alpha: Int = 0xE6,
                        radii: FloatArray? = null, tint: Int? = null): Drawable =
        LiquidGlassDrawable(context.resources.displayMetrics.density,
            radiusDp.toFloat(), alpha, isDark(context), radii, tint)

    class LiquidGlassDrawable(
        private val density: Float, radiusDp: Float,
        private val fillAlpha: Int, private val dark: Boolean,
        private val radii: FloatArray? = null,
        private val tint: Int? = null
    ) : Drawable() {
        private val radius = radiusDp * density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val rect = RectF()

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.width() == 0 || b.height() == 0) return
            rect.set(b)
            path.reset()
            if (radii != null) path.addRoundRect(rect, radii, Path.Direction.CW)
            else path.addRoundRect(rect, radius, radius, Path.Direction.CW)

            canvas.save()
            canvas.clipPath(path)
            // 1) 透光填充：顶部更实、底部更透，带一点冷色调
            fun tinted(factor: Float, a: Int): Int {
                val c = tint ?: return Color.WHITE
                fun ch(shift: Int) = (((c shr shift) and 0xFF) * factor).toInt().coerceIn(0, 255)
                // 向白色提亮一点，保持同色半透明
                fun mix(shift: Int) = (ch(shift) + (255 - ch(shift)) * 0.18f).toInt().coerceIn(0, 255)
                return Color.argb(a, mix(16), mix(8), mix(0))
            }
            paint.shader = LinearGradient(0f, b.top.toFloat(), 0f, b.bottom.toFloat(),
                if (tint != null) intArrayOf(
                    tinted(1.12f, fillAlpha),
                    tinted(1.0f, (fillAlpha * 0.88f).toInt()),
                    tinted(0.82f, (fillAlpha * 0.96f).toInt()))
                else if (dark) intArrayOf(
                    Color.argb(fillAlpha, 72, 72, 78),
                    Color.argb((fillAlpha * 0.82f).toInt(), 40, 40, 44),
                    Color.argb((fillAlpha * 0.92f).toInt(), 56, 56, 62))
                else intArrayOf(
                    Color.argb(fillAlpha, 255, 255, 255),
                    Color.argb((fillAlpha * 0.80f).toInt(), 244, 246, 252),
                    Color.argb((fillAlpha * 0.94f).toInt(), 252, 252, 255)),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            paint.style = Paint.Style.FILL
            canvas.drawRect(rect, paint)
            // 2) 镜面高光：左上斜扫一道光，45% 处消失
            paint.shader = LinearGradient(b.left.toFloat(), b.top.toFloat(),
                b.right.toFloat(), b.bottom.toFloat(),
                intArrayOf(Color.argb(if (dark) 0x40 else 0x8C, 255, 255, 255),
                    Color.argb(0x00, 255, 255, 255)),
                floatArrayOf(0f, 0.45f), Shader.TileMode.CLAMP)
            canvas.drawRect(rect, paint)
            // 3) 底部透光带：光从下边缘透进来
            val bandH = (b.height() * 0.16f).coerceAtMost(36f * density)
            paint.shader = LinearGradient(0f, b.bottom - bandH, 0f, b.bottom.toFloat(),
                intArrayOf(Color.argb(0, 255, 255, 255),
                    Color.argb(if (dark) 0x26 else 0x59, 255, 255, 255)),
                null, Shader.TileMode.CLAMP)
            canvas.drawRect(b.left.toFloat(), b.bottom - bandH,
                b.right.toFloat(), b.bottom.toFloat(), paint)
            // 3b) 底部内阴影渐变（高光/阴影三层里的阴影层）
            val shadowH = (b.height() * 0.42f).coerceAtMost(64f * density)
            paint.shader = LinearGradient(0f, b.bottom - shadowH, 0f, b.bottom.toFloat(),
                intArrayOf(Color.argb(0, 0, 0, 0),
                    Color.argb(if (dark) 0x59 else 0x2E, 10, 16, 40)),
                null, Shader.TileMode.CLAMP)
            canvas.drawRect(b.left.toFloat(), b.bottom - shadowH,
                b.right.toFloat(), b.bottom.toFloat(), paint)
            paint.shader = null
            // 3c) 微磨砂纹理：确定性细噪点（同位置每次一致，不闪烁）
            paint.style = Paint.Style.FILL
            val step = 5f * density
            var gy = b.top + step * 0.5f
            var row = 0
            while (gy < b.bottom) {
                var gx = b.left + step * 0.5f + (row % 2) * step * 0.5f
                var col = 0
                while (gx < b.right) {
                    val hash = ((row * 73856093) xor (col * 19349663) xor (b.width() * 83492791))
                    val jitter = ((hash ushr 8) % 100) / 100f - 0.5f
                    val brightDot = (hash and 1) == 0
                    paint.color = if (brightDot)
                        Color.argb(if (dark) 26 else 34, 255, 255, 255)
                    else Color.argb(if (dark) 30 else 18, 20, 28, 48)
                    canvas.drawCircle(gx + jitter * step * 0.5f, gy - jitter * step * 0.4f,
                        0.75f * density, paint)
                    gx += step; col++
                }
                gy += step; row++
            }
            canvas.restore()

            // 4) 边缘折射亮边：顶边最亮、向两侧和底部渐弱
            paint.shader = LinearGradient(0f, b.top.toFloat(), 0f, b.bottom.toFloat(),
                // 浅色下纯白亮边在浅底上等于没边（圆圈按钮白成一片），改灰边定形
                if (dark) intArrayOf(Color.argb(0xB3, 255, 255, 255),
                    Color.argb(0x4D, 255, 255, 255),
                    Color.argb(0x66, 255, 255, 255))
                else intArrayOf(Color.argb(0x59, 60, 60, 67),
                    Color.argb(0x33, 60, 60, 67),
                    Color.argb(0x40, 60, 60, 67)),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.4f * density
            val inset = paint.strokeWidth / 2f
            val edge = RectF(rect).apply { inset(inset, inset) }
            val edgePath = Path()
            if (radii != null) {
                val r2 = FloatArray(8) { (radii[it] - inset).coerceAtLeast(0f) }
                edgePath.addRoundRect(edge, r2, Path.Direction.CW)
            } else edgePath.addRoundRect(edge,
                (radius - inset).coerceAtLeast(0f), (radius - inset).coerceAtLeast(0f),
                Path.Direction.CW)
            canvas.drawPath(edgePath, paint)
            // 5) 内侧第二道高光（玻璃厚度感），只在上半部
            paint.shader = LinearGradient(0f, b.top.toFloat(), 0f,
                b.top + b.height() * 0.5f,
                intArrayOf(Color.argb(if (dark) 0x59 else 0x99, 255, 255, 255),
                    Color.argb(0, 255, 255, 255)), null, Shader.TileMode.CLAMP)
            paint.strokeWidth = 1f * density
            val inner = RectF(rect).apply { inset(2.2f * density, 2.2f * density) }
            val innerPath = Path()
            if (radii != null) {
                val r3 = FloatArray(8) { (radii[it] - 2.2f * density).coerceAtLeast(0f) }
                innerPath.addRoundRect(inner, r3, Path.Direction.CW)
            } else innerPath.addRoundRect(inner,
                (radius - 2.2f * density).coerceAtLeast(0f),
                (radius - 2.2f * density).coerceAtLeast(0f), Path.Direction.CW)
            canvas.drawPath(innerPath, paint)
            paint.shader = null
        }

        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(cf: android.graphics.ColorFilter?) { paint.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        override fun getOutline(outline: android.graphics.Outline) {
            outline.setRoundRect(bounds, radius)
        }
    }

    fun titleColor(context: Context) = if (isDark(context)) Color.WHITE else 0xFF1D1D1F.toInt()
    fun bodyColor(context: Context) = if (isDark(context)) 0xFFD1D1D6.toInt() else 0xFF3A3A3C.toInt()
    fun mutedColor(context: Context) = if (isDark(context)) 0xFFAEAEB2.toInt() else 0xFF6E6E73.toInt()

    /**
     * @param content 自定义内容区（输入框/列表等），放在正文下方
     * @param buttons 1~2 个横排，3 个以上竖排（苹果 action sheet 式）
     */
    fun show(
        activity: Activity,
        title: String? = null,
        message: String? = null,
        messageColor: Int? = null,
        content: View? = null,
        buttons: List<Button>
    ): Dialog {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val dark = isDark(activity)

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = glassBackground(activity, 28)
            elevation = dp(24).toFloat()
            clipToOutline = true
        }
        val head = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(22), dp(24), dp(18))
        }
        if (title != null) head.addView(TextView(activity).apply {
            text = title; textSize = 19f; typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER; setTextColor(titleColor(activity))
            letterSpacing = -0.01f
        })
        if (message != null) head.addView(TextView(activity).apply {
            text = message; textSize = 14.5f; gravity = Gravity.CENTER
            setTextColor(messageColor ?: bodyColor(activity))
            setLineSpacing(0f, 1.4f)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (title != null) dp(8) else 0 })
        if (content != null) head.addView(content,
            LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = if (title != null || message != null) dp(14) else 0
            })
        card.addView(head)

        val dialog = Dialog(activity)
        fun hairline(horizontal: Boolean) = View(activity).apply {
            setBackgroundColor(if (dark) 0x33FFFFFF else 0x1F000000)
            layoutParams = if (horizontal) LinearLayout.LayoutParams(-1, 1)
                else LinearLayout.LayoutParams(1, -1)
        }
        fun buttonView(b: Button): TextView = TextView(activity).apply {
            text = b.text; textSize = 17f; gravity = Gravity.CENTER
            typeface = if (b.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            setTextColor(when {
                b.destructive -> 0xFFFF3B30.toInt()
                dark -> 0xFF0A84FF.toInt()
                else -> 0xFF007AFF.toInt()
            })
            setPadding(dp(12), dp(15), dp(12), dp(15))
            isClickable = true
            GlassUi.pressScale(this)
            setOnClickListener { dialog.dismiss(); b.action?.invoke() }
        }
        if (buttons.size <= 2) {
            card.addView(hairline(true))
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            buttons.forEachIndexed { i, b ->
                if (i > 0) row.addView(hairline(false))
                row.addView(buttonView(b), LinearLayout.LayoutParams(0, -2, 1f))
            }
            card.addView(row)
        } else {
            buttons.forEach { b ->
                card.addView(hairline(true))
                card.addView(buttonView(b), LinearLayout.LayoutParams(-1, -2))
            }
        }

        dialog.setContentView(card)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout((activity.resources.displayMetrics.widthPixels * 0.86f).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            attributes = attributes.apply { dimAmount = 0.32f }
            if (Build.VERSION.SDK_INT >= 31) {
                addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                setBackgroundBlurRadius(dp(28))
            }
        }
        dialog.show()
        // 液态入场：小幅过冲缩放+淡入
        card.alpha = 0f; card.scaleX = 0.92f; card.scaleY = 0.92f
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(380)
            .setInterpolator(OvershootInterpolator(1.6f)).start()
        return dialog
    }
}
