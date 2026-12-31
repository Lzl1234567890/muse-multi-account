package com.lzl.musemulti.data

import com.lzl.musemulti.ui.L
import org.json.JSONObject

/** 一个 Muse 账号的本地元数据。注意：这里绝不保存密码/Cookie/Token。 */
data class Account(
    val id: String,
    val name: String,
    /** 槽位 0..MAX_ACCOUNTS-1，决定独立进程 :acc<slot> 与 WebView 数据目录后缀。 */
    val slot: Int,
    val createdAt: Long,
    val lastUsedAt: Long,
    /**
     * 分配代次：每次把槽位分配给账号时生成的随机数，与槽位独立标记文件
     * （SlotOwner）里的代次交叉校验。0 表示 1.6 之前创建的旧账号，
     * 首次升级时单独迁移补标记（见 AccountProvider），之后不再为 0。
     */
    val generation: Long = 0L,
    val note: String = "",
    val pinned: Boolean = false,
    /** 手动记录的剩余额度与重置时间（纯显示）。 */
    val quota: String = "",
    val quotaReset: String = "",
    /** 本账号独立代理 协议://主机:端口，空=直连。 */
    val proxy: String = "",
    /** 是否已在该账号里登录成功。新添加=false（未登录），登录成功后自动标记；旧数据无此字段按已登录处理。 */
    val loggedIn: Boolean = false,
    /** 站点（1.8.0 自定义隔离站点）：建好锁死，UI 不提供修改。旧数据无字段默认 Muse。 */
    val siteUrl: String = Site.DEFAULT_URL,
    val siteName: String = Site.DEFAULT_NAME
) {
    /** 恢复浏览历史和账号元数据都要核实同一次分配。 */
    fun matchesAllocation(ownerId: String?, ownerSlot: Int, ownerGeneration: Long): Boolean =
        generation != 0L && id == ownerId && slot == ownerSlot && generation == ownerGeneration

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("slot", slot)
        .put("createdAt", createdAt).put("lastUsedAt", lastUsedAt)
        .put("generation", generation).put("note", note).put("pinned", pinned)
        .put("quota", quota).put("quotaReset", quotaReset).put("proxy", proxy).put("loggedIn", loggedIn)
        .put("siteUrl", siteUrl).put("siteName", siteName)

    companion object {
        const val MAX_ACCOUNTS = 20
        fun fromJson(o: JSONObject) = Account(
            id = o.getString("id"),
            name = o.getString("name"),
            slot = o.getInt("slot"),
            createdAt = o.optLong("createdAt"),
            lastUsedAt = o.optLong("lastUsedAt"),
            generation = if (o.has("generation")) o.getLong("generation") else 0L,
            note = o.optString("note", ""),
            pinned = o.optBoolean("pinned", false),
            quota = o.optString("quota", ""),
            quotaReset = o.optString("quotaReset", ""),
            proxy = o.optString("proxy", ""),
            loggedIn = o.optBoolean("loggedIn", true),
            siteUrl = o.optString("siteUrl", Site.DEFAULT_URL).ifBlank { Site.DEFAULT_URL },
            siteName = o.optString("siteName", Site.DEFAULT_NAME).ifBlank { Site.DEFAULT_NAME }
        )
    }
}

/** 纯逻辑：名称校验。便于单元测试。 */
object NameValidator {
    const val MAX_LENGTH = 30
    sealed interface Result {
        data class Ok(val name: String) : Result
        data class Error(val message: String) : Result
    }

    fun validate(raw: String?): Result {
        val name = raw?.trim().orEmpty()
        if (name.isEmpty()) return Result.Error(L.t("账号名称不能为空", "Account name cannot be empty"))
        if (name.length > MAX_LENGTH) return Result.Error(L.t("名称最多 $MAX_LENGTH 个字", "Name is at most $MAX_LENGTH characters"))
        if (name.any { it.isISOControl() }) return Result.Error(L.t("名称含有非法字符", "Name contains invalid characters"))
        return Result.Ok(name)
    }
}

/** 纯逻辑：槽位分配。删除账号并清理数据后槽位才会被释放复用。 */
object SlotAllocator {
    fun firstFreeSlot(usedSlots: Collection<Int>, max: Int = Account.MAX_ACCOUNTS): Int? =
        firstFreeSlot(usedSlots, emptySet(), max)

    /**
     * blockedSlots：索引里没人占、但磁盘上还留着旧 WebView 数据目录的槽位
     * （删号没清干净/索引丢失的残留）。这类槽位绝不分配给新账号，
     * 否则新账号可能直接打开旧账号的登录会话。
     */
    fun firstFreeSlot(
        usedSlots: Collection<Int>,
        blockedSlots: Collection<Int>,
        max: Int = Account.MAX_ACCOUNTS
    ): Int? = (0 until max).firstOrNull { it !in usedSlots && it !in blockedSlots }
}

/**
 * 纯逻辑：账号索引完整性校验。任何一条不合规都判定索引损坏，
 * 调用方必须暂停分配/写入，而不是把损坏当成「没有账号」从槽位 0 重来。
 */
object IndexValidator {
    /** 返回 null 表示索引有效；否则返回损坏原因。 */
    fun validate(accounts: List<Account>): String? {
        if (accounts.size > Account.MAX_ACCOUNTS) return L.t("账号数量超过上限", "Too many accounts")
        val ids = HashSet<String>()
        val slots = HashSet<Int>()
        for (a in accounts) {
            if (a.id.isBlank()) return L.t("存在空账号 ID", "Empty account ID found")
            if (!ids.add(a.id)) return L.t("账号 ID 重复", "Duplicate account ID")
            if (a.slot !in 0 until Account.MAX_ACCOUNTS) return L.t("槽位越界：${a.slot}", "Slot out of range: ${a.slot}")
            if (!slots.add(a.slot)) return L.t("槽位重复：${a.slot}", "Duplicate slot: ${a.slot}")
        }
        return null
    }
}

/**
 * 纯逻辑：槽位归属校验（GPT 审查 01）。
 * 索引里的 slot 只是声明；每个槽位另有一份独立标记（账号 ID + 分配代次），
 * 两者对不上说明索引映射已损坏（如两个合法槽号被对调），必须停用并暂停写入，
 * 绝不能按索引直接打开/清理该槽目录。
 */
object SlotOwnership {
    enum class Verdict { OK, LEGACY_MISSING, CONFLICT }

    /**
     * @param markerId 标记文件里的账号 ID，null 表示标记不存在
     * @param markerGeneration 标记文件里的代次
     */
    fun verdict(account: Account, markerId: String?, markerGeneration: Long): Verdict = when {
        markerId == null ->
            // 旧账号（代次 0）还没有标记：走单独迁移；新账号标记丢失 = 损坏，不许重建掩盖。
            if (account.generation == 0L) Verdict.LEGACY_MISSING else Verdict.CONFLICT
        markerId != account.id -> Verdict.CONFLICT
        // 索引代次为 0 但标记已存在（迁移写了标记、索引还没落盘）：以标记为准补齐。
        account.generation == 0L -> Verdict.OK
        markerGeneration != account.generation -> Verdict.CONFLICT
        else -> Verdict.OK
    }
}

/**
 * 纯逻辑：网页跳外部应用的放行策略（GPT 审查 04）。
 * 只允许用户在主框架里主动点出的必要协议；子框架、无手势跳转、
 * intent/file/content/javascript 等一律拦截。
 */
object ExternalUrlPolicy {
    private val ALLOWED_SCHEMES = setOf("tel", "mailto", "sms", "smsto", "geo")

    fun isAllowed(scheme: String?, isForMainFrame: Boolean, hasGesture: Boolean): Boolean =
        isForMainFrame && hasGesture && scheme?.lowercase() in ALLOWED_SCHEMES
}
