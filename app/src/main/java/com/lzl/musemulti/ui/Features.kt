package com.lzl.musemulti.ui

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.lzl.musemulti.data.Account
import com.lzl.musemulti.data.AccountRepository
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 1.7 新增：额度手动记录 / 每号独立代理 / 加密备份 / 项目看板。
 * UI 全部走 AppleDialog 液态玻璃。备份只含账号元数据与看板，
 * 不含 Cookie/登录态（导出登录态等于导出账号本身，绝不做）。
 */
object Features {
    private var boardOverlay: View? = null
    fun closeBoard(): Boolean {
        val o = boardOverlay ?: return false
        boardOverlay = null
        (o.parent as? ViewGroup)?.removeView(o)
        return true
    }

    // ---------- 额度手动记录 ----------
    fun showQuota(activity: Activity, account: Account, repo: AccountRepository, onDone: () -> Unit) {
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val quota = Dialogs.glassInput(activity, L.t("剩余额度（如 310亿 / 62%）", "Remaining quota (e.g. 31B / 62%)")).apply { setText(account.quota) }
        val reset = Dialogs.glassInput(activity, L.t("重置时间（如 周日 07:08）", "Reset time (e.g. Sun 07:08)")).apply { setText(account.quotaReset) }
        box.addView(quota); box.addView(reset, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(activity, 10) })
        AppleDialog.show(activity, title = L.t("额度记录「${account.name}」", "Quota note \"${account.name}\""),
            message = L.t("手动记录，显示在账号列表里。", "Manual note, shown in the account list."), content = box,
            buttons = listOf(AppleDialog.Button(L.t("取消", "Cancel")), AppleDialog.Button(L.t("保存", "Save"), bold = true) {
                if (repo.update(account.id, quota = quota.text.toString().trim(),
                        quotaReset = reset.text.toString().trim())) onDone()
                else Toast.makeText(activity, L.t("保存失败", "Save failed"), Toast.LENGTH_SHORT).show()
            }))
    }

    // ---------- 每号独立代理 ----------
    fun showProxy(activity: Activity, account: Account, repo: AccountRepository, onDone: () -> Unit) {
        val input = Dialogs.glassInput(activity, L.t("如 socks5://127.0.0.1:1080，留空直连", "e.g. socks5://127.0.0.1:1080, empty = direct"))
            .apply { setText(account.proxy) }
        AppleDialog.show(activity, title = L.t("独立代理「${account.name}」", "Proxy for \"${account.name}\""),
            message = L.t("只对这个账号生效，保存后重启该账号（划掉重开）后应用。\n支持 http/https/socks5，格式 协议://主机:端口。", "Applies to this account only; restart the account (swipe away and reopen) after saving.\nSupports http/https/socks5, format scheme://host:port."),
            content = input,
            buttons = listOf(AppleDialog.Button(L.t("取消", "Cancel")), AppleDialog.Button(L.t("保存", "Save"), bold = true) {
                val v = input.text.toString().trim()
                if (v.isNotEmpty() && parseProxy(v) == null) {
                    Toast.makeText(activity, L.t("格式不对，应为 协议://主机:端口", "Bad format, expected scheme://host:port"), Toast.LENGTH_LONG).show()
                } else if (repo.update(account.id, proxy = v)) onDone()
                else Toast.makeText(activity, L.t("保存失败", "Save failed"), Toast.LENGTH_SHORT).show()
            }))
    }

    /** 返回 (scheme, host, port)，解析失败 null。 */
    fun parseProxy(raw: String): Triple<String, String, Int>? {
        val m = Regex("""^(https?|socks5)://([^:/\s]+):(\d{1,5})$""").matchEntire(raw.trim()) ?: return null
        val port = m.groupValues[3].toInt()
        if (port !in 1..65535) return null
        return Triple(m.groupValues[1], m.groupValues[2], port)
    }

    /** 账号进程创建 WebView 前调用：把本账号代理写进系统属性。 */
    fun applyProxy(raw: String) {
        val p = parseProxy(raw) ?: return
        val (scheme, host, port) = p
        if (scheme == "socks5") {
            System.setProperty("socksProxyHost", host)
            System.setProperty("socksProxyPort", port.toString())
        } else {
            System.setProperty("http.proxyHost", host); System.setProperty("http.proxyPort", port.toString())
            System.setProperty("https.proxyHost", host); System.setProperty("https.proxyPort", port.toString())
        }
    }

    // ---------- 项目看板 ----------
    private val COLUMNS = listOf(L.t("待办", "To do"), L.t("进行中", "Doing"), L.t("待验收", "Review"), L.t("已完成", "Done"))
    private fun loadTasks(c: Context): JSONArray =
        runCatching { JSONArray(c.getSharedPreferences("board", 0).getString("tasks", "[]")) }
            .getOrDefault(JSONArray())
    private fun saveTasks(c: Context, arr: JSONArray) {
        c.getSharedPreferences("board", 0).edit().putString("tasks", arr.toString()).apply()
    }

    fun showBoard(activity: Activity, accounts: List<Account>) {
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        val dark = AppleDialog.isDark(activity)
        closeBoard()
        val overlay = FrameLayout(activity).apply { isClickable = true }
        boardOverlay = overlay
        overlay.addView(View(activity).apply {
            setBackgroundColor(0x8C000000.toInt())
            setOnClickListener { closeBoard() }
        }, FrameLayout.LayoutParams(-1, -1))
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; isClickable = true
            setPadding(dp(activity, 20), dp(activity, 48), dp(activity, 20), dp(activity, 24))
            background = AppleDialog.glassBackground(activity, 28, alpha = 0xE6,
                radii = floatArrayOf(0f,0f, dp(activity,28).toFloat(),dp(activity,28).toFloat(),
                    dp(activity,28).toFloat(),dp(activity,28).toFloat(), 0f,0f))
        }
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(activity).apply {
            text = "‹"; textSize = 26f; gravity = Gravity.CENTER
            setTextColor(AppleDialog.titleColor(activity))
            background = AppleDialog.glassBackground(activity, 22, alpha = 0xB3)
            GlassUi.pressScale(this)
            setOnClickListener { closeBoard() }
        }, LinearLayout.LayoutParams(dp(activity, 44), dp(activity, 44)))
        header.addView(TextView(activity).apply {
            text = L.t("项目看板", "Project board"); textSize = 26f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(AppleDialog.titleColor(activity))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(activity, 12) })
        header.addView(TextView(activity).apply {
            text = L.t("＋ 新任务", "+ New task"); textSize = 15f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF0A84FF.toInt()); setPadding(dp(activity,12), dp(activity,8), dp(activity,12), dp(activity,8))
            background = AppleDialog.glassBackground(activity, 18, alpha = 0xB3)
            GlassUi.pressScale(this)
            setOnClickListener { addTask(activity, accounts) { renderBoard(activity, panel, accounts, dark) } }
        })
        panel.addView(header)
        panel.addView(TextView(activity).apply {
            text = L.t("点任务推进一列 · 长按删除", "Tap a task to move it · Long-press to delete"); textSize = 12.5f
            setTextColor(AppleDialog.bodyColor(activity))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(activity, 4) })
        val scroll = ScrollView(activity)
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; tag = "board_body" }
        scroll.addView(body)
        panel.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(activity, 14) })
        overlay.addView(panel, FrameLayout.LayoutParams(dp(activity, 330), -1, Gravity.START))
        root.addView(overlay, ViewGroup.LayoutParams(-1, -1))
        renderBoard(activity, panel, accounts, dark)
    }

    private fun renderBoard(activity: Activity, panel: LinearLayout, accounts: List<Account>, dark: Boolean) {
        val body = panel.findViewWithTag<LinearLayout>("board_body") ?: return
        body.removeAllViews()
        val tasks = loadTasks(activity)
        COLUMNS.forEachIndexed { col, name ->
            body.addView(TextView(activity).apply {
                text = name; textSize = 15f; typeface = Typeface.DEFAULT_BOLD
                setTextColor(AppleDialog.titleColor(activity))
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(activity, if (col == 0) 0 else 16); bottomMargin = dp(activity, 8) })
            var any = false
            for (i in 0 until tasks.length()) {
                val t = tasks.getJSONObject(i)
                if (t.optInt("col") != col) continue
                any = true
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(activity, 14), dp(activity, 11), dp(activity, 14), dp(activity, 11))
                    background = AppleDialog.glassBackground(activity, 18, alpha = 0xB3)
                }
                card.addView(TextView(activity).apply {
                    text = t.optString("title"); textSize = 15f
                    setTextColor(AppleDialog.titleColor(activity))
                })
                val who = t.optString("who")
                if (who.isNotBlank()) card.addView(TextView(activity).apply {
                    text = L.t("派给：$who", "Assigned: $who"); textSize = 12f; setTextColor(AppleDialog.bodyColor(activity))
                })
                GlassUi.pressScale(card)
                card.setOnClickListener {
                    if (col < COLUMNS.lastIndex) {
                        t.put("col", col + 1); saveTasks(activity, tasks)
                        renderBoard(activity, panel, accounts, dark)
                    }
                }
                card.setOnLongClickListener {
                    tasks.remove(i); saveTasks(activity, tasks)
                    renderBoard(activity, panel, accounts, dark); true
                }
                body.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(activity, 8) })
            }
            if (!any) body.addView(TextView(activity).apply {
                text = L.t("空", "Empty"); textSize = 12.5f; setTextColor(AppleDialog.mutedColor(activity))
            })
        }
    }

    private fun addTask(activity: Activity, accounts: List<Account>, onDone: () -> Unit) {
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val title = Dialogs.glassInput(activity, L.t("任务内容", "Task"))
        val who = Dialogs.glassInput(activity, L.t("派给哪个账号（可空）", "Assign to account (optional)"))
        box.addView(title); box.addView(who, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(activity, 10) })
        AppleDialog.show(activity, title = L.t("新任务", "New task"), content = box,
            buttons = listOf(AppleDialog.Button(L.t("取消", "Cancel")), AppleDialog.Button(L.t("添加", "Add"), bold = true) {
                val text = title.text.toString().trim()
                if (text.isEmpty()) { Toast.makeText(activity, L.t("任务不能为空", "Task cannot be empty"), Toast.LENGTH_SHORT).show(); return@Button }
                val tasks = loadTasks(activity)
                tasks.put(JSONObject().put("title", text).put("who", who.text.toString().trim()).put("col", 0))
                saveTasks(activity, tasks); onDone()
            }))
    }

    // ---------- 加密备份 ----------
    fun exportPlaintext(context: Context, accounts: List<Account>): String = JSONObject()
        .put("v", 1)
        .put("accounts", JSONArray().apply {
            accounts.forEach { a -> put(JSONObject()
                .put("name", a.name).put("note", a.note).put("pinned", a.pinned)
                .put("quota", a.quota).put("quotaReset", a.quotaReset).put("proxy", a.proxy)) }
        })
        .put("tasks", loadTasks(context)).toString()

    fun encrypt(plaintext: String, password: String): ByteArray {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
        val data = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return JSONObject().put("v", 1)
            .put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            .put("data", Base64.encodeToString(data, Base64.NO_WRAP))
            .toString().toByteArray(Charsets.UTF_8)
    }

    fun decrypt(bytes: ByteArray, password: String): String {
        val o = JSONObject(String(bytes, Charsets.UTF_8))
        val salt = Base64.decode(o.getString("salt"), Base64.NO_WRAP)
        val iv = Base64.decode(o.getString("iv"), Base64.NO_WRAP)
        val data = Base64.decode(o.getString("data"), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(data), Charsets.UTF_8)
    }

    private fun key(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, 120_000, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }

    /** 导入：同名账号跳过，新账号按备份重建元数据（登录需自己重新登）。返回新建数。 */
    fun importPlaintext(activity: Activity, repo: AccountRepository, plaintext: String): Int {
        val o = JSONObject(plaintext)
        val existing = repo.list().map { it.name }.toSet()
        var created = 0
        val arr = o.optJSONArray("accounts") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val a = arr.getJSONObject(i)
            val name = a.optString("name").trim()
            if (name.isEmpty() || name in existing) continue
            val r = repo.addResult(name)
            if (r is AccountRepository.AddResult.Ok) {
                repo.update(r.account.id, note = a.optString("note"),
                    pinned = a.optBoolean("pinned"), quota = a.optString("quota"),
                    quotaReset = a.optString("quotaReset"), proxy = a.optString("proxy"))
                created++
            }
        }
        o.optJSONArray("tasks")?.let { saveTasks(activity, it) }
        return created
    }

    private fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()
}
