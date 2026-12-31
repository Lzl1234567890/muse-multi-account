package com.lzl.musemulti.ui

import android.content.Context
import com.lzl.musemulti.data.Account
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 单账号加密搬家包（1.7.17）。
 *
 * 安全红线：Cookie 只以加密形式进文件；明文只短暂存在于内存与应用私有目录的
 * 一次性临时文件（导入账号进程读完即删）。绝不显示/复制明文，绝不进日志、
 * 诊断日志、Intent extra。
 *
 * 格式：沿用加密备份的信封（AES-256-GCM + PBKDF2-HmacSHA256 120k +
 * 随机 salt/IV），信封升 v=2 并标 kind="movepack"，明文为单账号元数据 + Cookie 串。
 * 普通备份仍是 v=1，导入时按明文 kind 自动区分，老备份不受影响。
 */
object MovePack {
    const val KIND = "movepack"
    const val MIN_PASSWORD = 8
    /** 写回 Cookie 的有效期：原属性导出时已丢失，给 180 天，过期需重新登录。 */
    const val COOKIE_LIFETIME_DAYS = 180L
    /** 待写回临时文件最长存活：超时视为残留直接删，绝不迟到写回。 */
    const val PENDING_TTL_MS = 10 * 60 * 1000L

    // ---------- 加密信封（与旧备份同一底子，纯 JVM 可测） ----------

    fun encrypt(plaintext: String, password: String, kind: String? = null): ByteArray {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
        val data = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        val kindField = if (kind == null) "" else "\"kind\":\"$kind\","
        val version = if (kind == null) 1 else 2
        return ("{\"v\":$version,$kindField" +
            "\"salt\":\"${enc.encodeToString(salt)}\"," +
            "\"iv\":\"${enc.encodeToString(iv)}\"," +
            "\"data\":\"${enc.encodeToString(data)}\"}")
            .toByteArray(Charsets.UTF_8)
    }

    /**
     * 解密信封。错密码/文件被篡改时 GCM 校验抛异常，调用方统一报错、不回显内容。
     * 信封字段只用正则取 Base64 串，不依赖 org.json，v1 老备份同样可解。
     */
    fun decrypt(bytes: ByteArray, password: String): String {
        val text = String(bytes, Charsets.UTF_8)
        fun field(name: String): ByteArray {
            val m = Regex("\"$name\"\\s*:\\s*\"([A-Za-z0-9+/=]+)\"").find(text)
                ?: throw IllegalArgumentException("bad envelope")
            return Base64.getDecoder().decode(m.groupValues[1])
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(password, field("salt")),
            GCMParameterSpec(128, field("iv")))
        return String(cipher.doFinal(field("data")), Charsets.UTF_8)
    }

    private fun key(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, 120_000, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }

    fun passwordError(password: String, confirm: String): String? = when {
        password.length < MIN_PASSWORD ->
            L.t("密码至少 $MIN_PASSWORD 位", "Password needs at least $MIN_PASSWORD characters")
        password != confirm -> L.t("两次输入的密码不一致", "Passwords do not match")
        else -> null
    }

    // ---------- 搬家包明文（只在内存中短暂存在） ----------

    fun buildPlaintext(account: Account, cookieHeader: String): String = JSONObject()
        .put("v", 2)
        .put("kind", KIND)
        .put("account", JSONObject()
            .put("name", account.name).put("note", account.note)
            .put("pinned", account.pinned).put("quota", account.quota)
            .put("quotaReset", account.quotaReset).put("proxy", account.proxy)
            .put("siteUrl", account.siteUrl).put("siteName", account.siteName))
        .put("cookie", cookieHeader)
        .toString()

    fun isMovePack(plaintext: JSONObject): Boolean = plaintext.optString("kind") == KIND

    // ---------- Cookie 串解析与写回拼法（纯逻辑） ----------

    /**
     * 解析 getCookie 返回的 "a=1; b=2" 串。只保留名字合法的条目：
     * 名字含空白/控制字符/分号等一律丢弃，防止拼写回串时被注入属性。
     */
    fun parseCookieHeader(header: String): List<Pair<String, String>> =
        header.split(';').mapNotNull { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) return@mapNotNull null
            val name = part.substring(0, eq).trim()
            val value = part.substring(eq + 1).trim()
            if (name.isEmpty() || name.any { it.isWhitespace() || it.isISOControl() || it in ";=," }) {
                return@mapNotNull null
            }
            if (value.any { it.isISOControl() || it == ';' }) return@mapNotNull null
            name to value
        }

    /**
     * 写回拼法：导出时 Cookie 的 Domain/Path/Expires/HttpOnly/SameSite 属性已丢失，
     * 只能按保守组合重拼——
     * - Domain=站点 host：原 Cookie 可能是域级（子域请求要带），
     *   host-only 写回会让子域缺 Cookie；范围仍限该站点域内。
     * - Path=/; Secure：登录态只走 https。
     * - Expires=+180 天：原会话可能无过期时间，搬家需要落盘持久化；
     *   代价是会话寿命被拉长，导出警告里已写明。
     * - SameSite=Lax：Chromium 默认值，顶层跳转（OAuth 回跳）可带。
     * - HttpOnly 只给名字像会话凭证的（session/auth/token 等）：全加会让
     *   前端 JS 要读的 CSRF 类 Cookie 读不到、登录流程可能直接坏；
     *   全不加则会话 Cookie 变 JS 可读。按名字分档是两害相权。
     */
    fun buildSetCookie(name: String, value: String, nowMs: Long,
                       domain: String = "muse.ai"): String {
        val expires = formatExpires(nowMs + COOKIE_LIFETIME_DAYS * 24 * 3600 * 1000)
        val httpOnly = if (looksLikeSessionCookie(name)) "; HttpOnly" else ""
        return "$name=$value; Domain=$domain; Path=/; Secure; SameSite=Lax$httpOnly; Expires=$expires"
    }

    private fun looksLikeSessionCookie(name: String): Boolean {
        val n = name.lowercase(Locale.ROOT)
        return listOf("session", "auth", "token", "passport", "login", "sid")
            .any { it in n }
    }

    fun formatExpires(epochMs: Long): String =
        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("GMT") }
            .format(Date(epochMs))

    /** 同名不覆盖：自动改名「原名（搬家）」「原名（搬家2）」…，并守 30 字上限。 */
    fun uniqueName(base: String, existing: Set<String>): String {
        val clean = base.trim().ifEmpty { "账号" }
        if (clean !in existing) return clean.take(30)
        var i = 1
        while (true) {
            val suffix = if (i == 1) "（搬家）" else "（搬家$i）"
            val candidate = clean.take(30 - suffix.length) + suffix
            if (candidate !in existing) return candidate
            i++
        }
    }

    // ---------- 待写回临时文件（私有目录，一次性） ----------

    private fun pendingFile(context: Context, slot: Int) =
        File(context.filesDir, "movepack_pending_acc$slot.json")

    /**
     * 主界面导入后写待写回文件，再启动账号进程。文件含明文 Cookie，
     * 只放在应用私有目录，账号进程读完即删；超时残留由 cleanupStale 清掉。
     */
    fun writePending(context: Context, slot: Int, accountId: String, cookieHeader: String): Boolean =
        runCatching {
            pendingFile(context, slot).writeText(
                JSONObject()
                    .put("accountId", accountId)
                    .put("createdAt", System.currentTimeMillis())
                    .put("cookie", cookieHeader)
                    .toString()
            )
            true
        }.getOrDefault(false)

    /**
     * 账号进程启动时取待写回 Cookie：无论成败先删文件。
     * 账号 ID 对不上或已超时一律不写回（防槽位复用后迟到写进别人 Profile）。
     */
    fun takePending(context: Context, slot: Int, accountId: String): String? {
        val file = pendingFile(context, slot)
        if (!file.exists()) return null
        val text = runCatching { file.readText() }.getOrNull()
        runCatching { file.delete() }
        if (text == null) return null
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return null
        if (o.optString("accountId") != accountId) return null
        val createdAt = o.optLong("createdAt", 0L)
        if (createdAt <= 0 || System.currentTimeMillis() - createdAt > PENDING_TTL_MS) return null
        return o.optString("cookie").takeIf { it.isNotBlank() }
    }

    /** 清理超时未消费的待写回残留（主界面启动时调用）。 */
    fun cleanupStale(context: Context) {
        runCatching {
            context.filesDir.listFiles { f -> f.name.startsWith("movepack_pending_acc") }
                ?.forEach { f ->
                    if (System.currentTimeMillis() - f.lastModified() > PENDING_TTL_MS) {
                        runCatching { f.delete() }
                    }
                }
        }
    }
}
