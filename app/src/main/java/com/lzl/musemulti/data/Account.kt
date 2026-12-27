package com.lzl.musemulti.data

import org.json.JSONObject

/** 一个 Muse 账号的本地元数据。注意：这里绝不保存密码/Cookie/Token。 */
data class Account(
    val id: String,
    val name: String,
    /** 槽位 0..MAX_ACCOUNTS-1，决定独立进程 :acc<slot> 与 WebView 数据目录后缀。 */
    val slot: Int,
    val createdAt: Long,
    val lastUsedAt: Long
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("slot", slot)
        .put("createdAt", createdAt).put("lastUsedAt", lastUsedAt)

    companion object {
        const val MAX_ACCOUNTS = 12
        fun fromJson(o: JSONObject) = Account(
            id = o.getString("id"),
            name = o.getString("name"),
            slot = o.getInt("slot"),
            createdAt = o.optLong("createdAt"),
            lastUsedAt = o.optLong("lastUsedAt")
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
        if (name.isEmpty()) return Result.Error("账号名称不能为空")
        if (name.length > MAX_LENGTH) return Result.Error("名称最多 $MAX_LENGTH 个字")
        if (name.any { it.isISOControl() }) return Result.Error("名称含有非法字符")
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
        if (accounts.size > Account.MAX_ACCOUNTS) return "账号数量超过上限"
        val ids = HashSet<String>()
        val slots = HashSet<Int>()
        for (a in accounts) {
            if (a.id.isBlank()) return "存在空账号 ID"
            if (!ids.add(a.id)) return "账号 ID 重复"
            if (a.slot !in 0 until Account.MAX_ACCOUNTS) return "槽位越界：${a.slot}"
            if (!slots.add(a.slot)) return "槽位重复：${a.slot}"
        }
        return null
    }
}
