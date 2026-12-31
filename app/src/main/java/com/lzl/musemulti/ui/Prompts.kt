package com.lzl.musemulti.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.os.PersistableBundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

/** Prompt 模板纯逻辑：上限与校验，可单测（JSON 读写在 UI 层）。 */
object PromptLogic {
    const val MAX_ITEMS = 50
    const val MAX_BODY = 4000
    const val MAX_TITLE = 60

    data class Item(val id: String, val title: String, val body: String, val updatedAt: Long)

    /** 返回错误文案，null 表示可保存。 */
    fun validate(title: String, body: String, currentCount: Int, isNew: Boolean): String? = when {
        title.isBlank() -> L.t("标题不能为空", "Title cannot be empty")
        title.trim().length > MAX_TITLE -> L.t("标题最多 $MAX_TITLE 个字", "Title is at most $MAX_TITLE characters")
        body.isBlank() -> L.t("内容不能为空", "Body cannot be empty")
        body.length > MAX_BODY -> L.t("内容最多 $MAX_BODY 字", "Body is at most $MAX_BODY characters")
        isNew && currentCount >= MAX_ITEMS -> L.t("最多 $MAX_ITEMS 条模板", "At most $MAX_ITEMS templates")
        else -> null
    }

    fun presets(now: Long): List<Item> = listOf(
        Item("preset-1", L.t("总结要点", "Summarize"), L.t("把下面内容总结成要点，每条一行，先结论后理由：\n", "Summarize the following into bullet points, conclusion first:\n"), now),
        Item("preset-2", L.t("改写润色", "Rewrite"), L.t("把下面这段话改得更通顺自然，不改变原意：\n", "Rewrite the following to be clearer and more natural, keeping the meaning:\n"), now),
        Item("preset-3", L.t("翻译成英文", "Translate to English"), L.t("把下面内容翻译成自然的英文：\n", "Translate the following into natural English:\n"), now),
        Item("preset-4", L.t("列大纲", "Outline"), L.t("围绕下面主题列一个大纲，分三级，每级不超过五条：\n", "Make a three-level outline on the following topic, at most five items per level:\n"), now)
    )
}

/**
 * Prompt 快捷模板（1.8.0）：本地存常用话术，点按复制到剪贴板。
 * 只复制、不填入网页（零自动化风控）。入口只在主界面菜单：
 * 多进程 SharedPreferences 不可靠，账号页不放。
 */
object Prompts {
    private const val PREFS = "prompts"
    private const val KEY_ITEMS = "items"
    private const val KEY_SEEDED = "seeded"
    private var overlay: View? = null

    fun close(): Boolean {
        val o = overlay ?: return false
        overlay = null
        (o.parent as? ViewGroup)?.removeView(o)
        return true
    }

    private fun load(context: Context): MutableList<PromptLogic.Item> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_SEEDED, false)) {
            val seeded = PromptLogic.presets(System.currentTimeMillis())
            save(context, seeded)
            prefs.edit().putBoolean(KEY_SEEDED, true).apply()
            return seeded.toMutableList()
        }
        val arr = runCatching { JSONArray(prefs.getString(KEY_ITEMS, "[]")) }
            .getOrDefault(JSONArray())
        return MutableList(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            PromptLogic.Item(o.optString("id"), o.optString("title"),
                o.optString("body"), o.optLong("updatedAt"))
        }
    }

    private fun save(context: Context, items: List<PromptLogic.Item>) {
        val arr = JSONArray()
        items.forEach {
            arr.put(JSONObject().put("id", it.id).put("title", it.title)
                .put("body", it.body).put("updatedAt", it.updatedAt))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_ITEMS, arr.toString()).apply()
    }

    fun show(activity: Activity) {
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
            text = L.t("Prompt 模板", "Prompt templates"); textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(AppleDialog.titleColor(activity))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        val scroll = ScrollView(activity)
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        fun render() {
            val items = load(activity)
            body.removeAllViews()
            if (items.isEmpty()) {
                body.addView(TextView(activity).apply {
                    text = L.t("还没有模板，点右上添加", "No templates yet — tap Add")
                    textSize = 15f; gravity = Gravity.CENTER
                    setTextColor(AppleDialog.mutedColor(activity))
                    setPadding(0, dp(40), 0, dp(40))
                })
                return
            }
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = AppleDialog.glassBackground(activity, 16)
            }
            items.forEachIndexed { i, item ->
                if (i > 0) card.addView(View(activity).apply {
                    setBackgroundColor(AppleDialog.hairlineColor(activity))
                }, LinearLayout.LayoutParams(-1, 1).apply { marginStart = dp(16) })
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(12), dp(16), dp(12))
                    isClickable = true
                }
                row.addView(TextView(activity).apply {
                    text = item.title; textSize = 17f
                    setTextColor(AppleDialog.titleColor(activity))
                    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                })
                row.addView(TextView(activity).apply {
                    text = item.body.replace("\n", " "); textSize = 13f
                    setTextColor(AppleDialog.mutedColor(activity))
                    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                })
                GlassUi.pressScale(row)
                row.setOnClickListener { copy(activity, item) }
                row.setOnLongClickListener { editDialog(activity, item) { render() }; true }
                card.addView(row)
            }
            body.addView(card)
        }

        header.addView(TextView(activity).apply {
            text = L.t("＋ 添加", "+ Add"); textSize = 15f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(AppleDialog.accent(activity))
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = AppleDialog.glassBackground(activity, 12)
            GlassUi.pressScale(this)
            setOnClickListener { editDialog(activity, null) { render() } }
        })
        col.addView(header)
        col.addView(TextView(activity).apply {
            text = L.t("点按复制到剪贴板 · 长按编辑/删除 · 只存本机",
                "Tap to copy · Long-press to edit/delete · Stored on device only")
            textSize = 12.5f; setTextColor(AppleDialog.mutedColor(activity))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); marginStart = dp(56) })
        scroll.addView(body)
        col.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(16) })
        render()
        ov.addView(col, FrameLayout.LayoutParams(-1, -1))
        root.addView(ov, ViewGroup.LayoutParams(-1, -1))
        ov.alpha = 0f; ov.animate().alpha(1f).setDuration(200).start()
    }

    private fun copy(activity: Activity, item: PromptLogic.Item) {
        val clip = ClipData.newPlainText(item.title, item.body)
        if (Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(clip)
        Toast.makeText(activity, L.t("已复制「${item.title}」，去账号里粘贴",
            "Copied \"${item.title}\" — paste it in the account"), Toast.LENGTH_SHORT).show()
    }

    private fun editDialog(activity: Activity, existing: PromptLogic.Item?, onDone: () -> Unit) {
        val d = activity.resources.displayMetrics.density
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val title = Dialogs.glassInput(activity, L.t("标题", "Title")).apply {
            setText(existing?.title ?: "")
        }
        val bodyInput = Dialogs.glassInput(activity,
            L.t("模板内容（可能含私人内容，只存本机）", "Template body (may be private; stored on device only)"),
            multi = true).apply {
            minLines = 4; setText(existing?.body ?: "")
        }
        box.addView(title)
        box.addView(bodyInput, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * d).toInt() })
        val buttons = mutableListOf(AppleDialog.Button(L.t("取消", "Cancel")))
        if (existing != null) {
            buttons += AppleDialog.Button(L.t("删除", "Delete"), destructive = true) {
                val items = load(activity)
                items.removeAll { it.id == existing.id }
                save(activity, items); onDone()
            }
        }
        buttons += AppleDialog.Button(L.t("保存", "Save"), bold = true) {
            val items = load(activity)
            val error = PromptLogic.validate(title.text.toString(), bodyInput.text.toString(),
                items.size, isNew = existing == null)
            if (error != null) {
                Toast.makeText(activity, error, Toast.LENGTH_SHORT).show()
                return@Button
            }
            val now = System.currentTimeMillis()
            if (existing == null) {
                items += PromptLogic.Item("p$now", title.text.toString().trim(),
                    bodyInput.text.toString(), now)
            } else {
                val idx = items.indexOfFirst { it.id == existing.id }
                if (idx >= 0) items[idx] = existing.copy(
                    title = title.text.toString().trim(),
                    body = bodyInput.text.toString(), updatedAt = now)
            }
            save(activity, items); onDone()
        }
        AppleDialog.show(activity,
            title = if (existing == null) L.t("添加模板", "Add template")
                    else L.t("编辑模板", "Edit template"),
            content = box, buttons = buttons)
    }
}
