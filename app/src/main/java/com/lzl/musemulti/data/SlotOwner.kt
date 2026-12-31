package com.lzl.musemulti.data

import com.lzl.musemulti.ui.L
import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 每个槽位的独立归属标记：filesDir/slot_owners/acc<slot>.owner，
 * 标记含账号 ID、分配代次、槽号。新标记另存初始名称、创建时间和站点，
 * 用于在索引和备份都缺少这个账号时恢复。不写入备注、代理或登录凭据。
 *
 * 为什么独立于账号索引：索引里两个合法槽号被对调时，索引自身校验
 * （ID/槽号唯一、范围合法）看不出来，按索引打开就会串到另一个账号的
 * Cookie 目录。标记在分配槽位时单独落盘，打开/恢复/清理前与索引
 * 交叉校验（SlotOwnership.verdict），对不上立即停用该槽、暂停写入。
 *
 * 标记只由主进程的 AccountProvider 创建/删除；账号进程只读校验。
 * 文件读写走同目录临时文件 + 原子替换，失败绝不截断已有标记。
 */
object SlotOwner {

    data class Marker(val accountId: String, val generation: Long, val slot: Int)

    sealed interface ReadResult {
        data class Ok(val marker: Marker, val initial: Account? = null) : ReadResult {
            fun recover(backup: List<Account>): Account? =
                backup.firstOrNull { it.matchesAllocation(marker.accountId, marker.slot, marker.generation) }
                    ?: initial?.takeIf { it.matchesAllocation(marker.accountId, marker.slot, marker.generation) }
        }
        data object Missing : ReadResult
        data class Corrupt(val reason: String) : ReadResult
    }

    private fun dir(context: Context): File = File(context.filesDir, "slot_owners")

    fun markerFile(context: Context, slot: Int): File = File(dir(context), "acc$slot.owner")

    fun read(context: Context, slot: Int, forRecovery: Boolean = false): ReadResult {
        val f = markerFile(context, slot)
        if (!f.exists()) return ReadResult.Missing
        val o = runCatching { JSONObject(f.readText()) }.getOrElse {
            return ReadResult.Corrupt(L.t("槽位 $slot 归属标记损坏", "Slot $slot ownership marker is corrupted"))
        }
        val marker = runCatching {
            Marker(
                accountId = o.getString("id"),
                generation = o.getLong("generation"),
                slot = o.getInt("slot")
            )
        }.getOrElse { return ReadResult.Corrupt(L.t("槽位 $slot 归属标记损坏", "Slot $slot ownership marker is corrupted")) }
        if (marker.accountId.isBlank() || marker.generation == 0L || marker.slot != slot) {
            return ReadResult.Corrupt(L.t("槽位 $slot 归属标记内容不合法", "Slot $slot ownership marker is invalid"))
        }
        // 兼容只有归属字段的旧标记。可选资料无效不能影响标记本身的校验。
        val initial = if (forRecovery && o.has("siteUrl")) runCatching {
            val site = SiteValidator.validate(o.getString("siteUrl")) as? SiteValidator.Result.Ok
                ?: return@runCatching null
            val created = o.getLong("createdAt")
            Account(marker.accountId, o.getString("name"), slot, created, created, marker.generation,
                siteUrl = site.url, siteName = o.getString("siteName"))
        }.getOrNull() else null
        return ReadResult.Ok(marker, initial)
    }

    /** 是否存在任意槽位标记（索引丢失时判断是否还有旧账号数据）。 */
    fun anyMarkerExists(context: Context): Boolean =
        (0 until Account.MAX_ACCOUNTS).any { markerFile(context, it).exists() }

    /**
     * 写入标记。已有标记时绝不覆盖（旧版迁移也不许用索引覆盖已有标记），
     * 返回 false 表示未写入，调用方必须中止分配/迁移。
     */
    fun writeNew(context: Context, marker: Marker, initial: Account? = null): Boolean {
        val target = markerFile(context, marker.slot)
        if (target.exists()) return false
        val data = JSONObject()
            .put("id", marker.accountId)
            .put("generation", marker.generation)
            .put("slot", marker.slot)
        if (initial != null) {
            if (!initial.matchesAllocation(marker.accountId, marker.slot, marker.generation)) return false
            data.put("name", initial.name).put("createdAt", initial.createdAt)
                .put("siteUrl", initial.siteUrl).put("siteName", initial.siteName)
        }
        return writeAtomically(target, data.toString())
    }

    /** 只删除与预期 ID+代次完全匹配的标记；不匹配时保留现场返回 false。 */
    fun deleteIfMatches(context: Context, slot: Int, accountId: String, generation: Long): Boolean {
        return when (val r = read(context, slot)) {
            is ReadResult.Missing -> true
            is ReadResult.Corrupt -> false
            is ReadResult.Ok ->
                if (r.marker.accountId == accountId && r.marker.generation == generation) {
                    val f = markerFile(context, slot)
                    f.delete() && !f.exists()
                } else false
        }
    }

    /**
     * 账号进程打开/清理前的独立校验。返回 null = 放行；非 null = 拦截原因
     * （界面必须把原因弹给用户，绝不静默弹回主界面装作点了没反应）。
     *
     * 1.7.9 彻底修复「点账号打不开」：只有标记 ID 与索引 ID 对不上
     * （槽号对调/串号的真风险，GPT 审查 01）才拦截。其余一律自愈放行：
     * - 标记缺失/损坏：按索引重写标记后放行（重写失败也放行，索引的
     *   ID+槽号已在调用方核对过，Provider 下次 list 会再补）；
     * - 代次对不上但 ID 一致：只是迁移/落盘时序问题，标记为准放行，
     *   Provider list 时会把索引代次同步成标记代次。
     * 旧逻辑在标记缺失/损坏且代次非 0 时直接拦截，是 1.6 与本次
     * 「点击打不开」复发的共同根源。
     */
    fun blockedReason(context: Context, account: Account): String? {
        return when (val r = read(context, account.slot)) {
            is ReadResult.Missing, is ReadResult.Corrupt -> {
                val generation =
                    if (account.generation != 0L) account.generation else 1L
                rewrite(context, Marker(account.id, generation, account.slot))
                null
            }
            is ReadResult.Ok ->
                if (r.marker.accountId == account.id) null
                else L.t(
                    "槽位 ${account.slot + 1} 的归属标记与账号记录不一致，已暂停打开以防串号。\n请勿卸载或清除应用数据，账号数据还在本机。",
                    "Slot ${account.slot + 1} ownership marker does not match the account record; opening paused to prevent mix-ups.\nDo not uninstall or clear app data — your data is still on this device."
                )
        }
    }

    /** 删除操作必须有独立归属证据，不能用即将删除的账号记录重写标记。 */
    fun verify(context: Context, account: Account): Boolean {
        val marker = (read(context, account.slot) as? ReadResult.Ok)?.marker ?: return false
        return account.matchesAllocation(marker.accountId, marker.slot, marker.generation)
    }

    /** 标记损坏时按索引重写（仅迁移自愈用，正常分配仍走 writeNew 不覆盖）。 */
    fun rewrite(context: Context, marker: Marker): Boolean {
        val text = JSONObject()
            .put("id", marker.accountId)
            .put("generation", marker.generation)
            .put("slot", marker.slot)
            .toString()
        return writeAtomically(markerFile(context, marker.slot), text)
    }

    /**
     * 原子写：同目录临时文件写满并 fsync 后原子替换。
     * 替换失败保留原文件并返回 false，绝不回退成直接截断目标文件
     * （GPT 审查 02：回退写入中断会把可读文件变成空文件/半段 JSON）。
     */
    fun writeAtomically(target: File, text: String): Boolean {
        val parent = target.parentFile ?: return false
        if (!parent.exists() && !parent.mkdirs()) return false
        val tmp = File(parent, target.name + ".tmp")
        return runCatching {
            FileOutputStream(tmp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
                out.channel.force(true)
            }
            Files.move(
                tmp.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING
            )
            true
        }.getOrElse {
            tmp.delete()
            false
        }
    }
}
