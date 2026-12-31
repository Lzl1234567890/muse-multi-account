package com.lzl.musemulti.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 精简扁平弹窗（1.8.0 换皮）：纯平实色卡 + 发丝线，无玻璃无模糊无阴影，
 * 低配机零负担。标题/正文/按钮三级字阶，按钮区发丝线分隔，入场淡入上移。
 * glassBackground 保留旧签名作全应用样式总开关，内部已是纯平实现。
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

    fun accent(context: Context): Int =
        if (isDark(context)) 0xFF0A84FF.toInt() else 0xFF0071E3.toInt()

    fun cardColor(context: Context): Int =
        if (isDark(context)) 0xFF1C1C1E.toInt() else 0xFFFFFFFF.toInt()

    fun hairlineColor(context: Context): Int =
        if (isDark(context)) 0x1FFFFFFF else 0x1F3C3C43

    /**
     * 纯平背景：实色填充 + 1px 发丝线描边。
     * alpha 忽略（改不透明）；tint 改纯色填充；圆角封顶 16dp，
     * 半径够大时保持正圆（圆按钮）。radii 单侧圆角同样封顶。
     */
    fun glassBackground(context: Context, radiusDp: Int, alpha: Int = 0xE6,
                        radii: FloatArray? = null, tint: Int? = null): Drawable =
        FlatDrawable(context.resources.displayMetrics.density,
            radiusDp.toFloat(), isDark(context), radii, tint)

    class FlatDrawable(
        private val density: Float, radiusDp: Float,
        private val dark: Boolean,
        private val radii: FloatArray? = null,
        private val tint: Int? = null
    ) : Drawable() {
        private val radius = radiusDp * density
        private val maxRadius = 16f * density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val rect = RectF()

        private fun effectiveRadii(w: Int, h: Int): FloatArray {
            if (radii != null) return FloatArray(8) { radii[it].coerceAtMost(maxRadius) }
            val half = minOf(w, h) / 2f
            val r = if (radius >= half) half else radius.coerceAtMost(maxRadius)
            return FloatArray(8) { r }
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.width() == 0 || b.height() == 0) return
            rect.set(b)
            val r = effectiveRadii(b.width(), b.height())
            path.reset()
            path.addRoundRect(rect, r, Path.Direction.CW)
            paint.style = Paint.Style.FILL
            paint.color = tint ?: if (dark) 0xFF1C1C1E.toInt() else 0xFFFFFFFF.toInt()
            canvas.drawPath(path, paint)
            if (tint == null) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1f
                paint.color = if (dark) 0x1FFFFFFF else 0x1F3C3C43
                val inset = 0.5f
                val edge = RectF(rect).apply { inset(inset, inset) }
                val edgePath = Path()
                edgePath.addRoundRect(edge,
                    FloatArray(8) { (r[it] - inset).coerceAtLeast(0f) }, Path.Direction.CW)
                canvas.drawPath(edgePath, paint)
            }
        }

        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(cf: android.graphics.ColorFilter?) { paint.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.OPAQUE
        override fun getOutline(outline: android.graphics.Outline) {
            val b = bounds
            val r = effectiveRadii(b.width(), b.height())
            outline.setRoundRect(b, r.maxOrNull() ?: 0f)
        }
    }

    fun titleColor(context: Context) = if (isDark(context)) Color.WHITE else 0xFF1D1D1F.toInt()
    fun bodyColor(context: Context) = if (isDark(context)) 0xFFD1D1D6.toInt() else 0xFF3A3A3C.toInt()
    fun mutedColor(context: Context) = if (isDark(context)) 0xFFAEAEB2.toInt() else 0xFF6E6E73.toInt()

    /**
     * @param content 自定义内容区（输入框/列表等），放在正文下方
     * @param buttons 1~2 个横排，3 个以上竖排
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
            background = glassBackground(activity, 16)
            clipToOutline = true
        }
        val head = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(22), dp(24), dp(18))
        }
        if (title != null) head.addView(TextView(activity).apply {
            text = title; textSize = 17f; typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER; setTextColor(titleColor(activity))
        })
        if (message != null) head.addView(TextView(activity).apply {
            text = message; textSize = 14f; gravity = Gravity.CENTER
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
            setBackgroundColor(hairlineColor(activity))
            layoutParams = if (horizontal) LinearLayout.LayoutParams(-1, 1)
                else LinearLayout.LayoutParams(1, -1)
        }
        fun buttonView(b: Button): TextView = TextView(activity).apply {
            text = b.text; textSize = 17f; gravity = Gravity.CENTER
            typeface = if (b.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            setTextColor(when {
                b.destructive -> 0xFFFF3B30.toInt()
                dark -> 0xFF0A84FF.toInt()
                else -> 0xFF0071E3.toInt()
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
        }
        dialog.show()
        // 入场：200ms 淡入 + 上移 8dp，无弹性
        card.alpha = 0f; card.translationY = dp(8).toFloat()
        card.animate().alpha(1f).translationY(0f).setDuration(200)
            .setInterpolator(DecelerateInterpolator()).start()
        return dialog
    }
}
