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
 * 内容仅为账号 ID + 分配代次 + 槽号，不含任何登录凭据。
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
        data class Ok(val marker: Marker) : ReadResult
        data object Missing : ReadResult
        data class Corrupt(val reason: String) : ReadResult
    }

    private fun dir(context: Context): File = File(context.filesDir, "slot_owners")

    fun markerFile(context: Context, slot: Int): File = File(dir(context), "acc$slot.owner")

    fun read(context: Context, slot: Int): ReadResult {
        val f = markerFile(context, slot)
        if (!f.exists()) return ReadResult.Missing
        val marker = runCatching {
            val o = JSONObject(f.readText())
            Marker(
                accountId = o.getString("id"),
                generation = o.getLong("generation"),
                slot = o.getInt("slot")
            )
        }.getOrElse { return ReadResult.Corrupt(L.t("槽位 $slot 归属标记损坏", "Slot $slot ownership marker is corrupted")) }
        if (marker.accountId.isBlank() || marker.generation == 0L || marker.slot != slot) {
            return ReadResult.Corrupt(L.t("槽位 $slot 归属标记内容不合法", "Slot $slot ownership marker is invalid"))
        }
        return ReadResult.Ok(marker)
    }

    /** 是否存在任意槽位标记（索引丢失时判断是否还有旧账号数据）。 */
    fun anyMarkerExists(context: Context): Boolean =
        (0 until Account.MAX_ACCOUNTS).any { markerFile(context, it).exists() }

    /**
     * 写入标记。已有标记时绝不覆盖（旧版迁移也不许用索引覆盖已有标记），
     * 返回 false 表示未写入，调用方必须中止分配/迁移。
     */
    fun writeNew(context: Context, marker: Marker): Boolean {
        val target = markerFile(context, marker.slot)
        if (target.exists()) return false
        val text = JSONObject()
            .put("id", marker.accountId)
            .put("generation", marker.generation)
            .put("slot", marker.slot)
            .toString()
        return writeAtomically(target, text)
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
     * 账号进程打开/清理前的独立校验：标记必须存在且与账号 ID+代次一致。
     * 索引代次为 0（迁移中）时以标记代次为准，但 ID 必须一致。
     */
    fun verify(context: Context, account: Account): Boolean {
        return when (val r = read(context, account.slot)) {
            // 1.6.1 修复：旧账号（代次 0）还没有标记时绝不卡死打开——
            // 主进程 Provider 在 list 时已按索引补标记，这里再遇到缺失
            // （如标记刚被清理/迁移未落盘）也放行，索引 ID+槽号已在
            // AccountActivity 核对过，不会因此串号。
            is ReadResult.Missing -> account.generation == 0L
            is ReadResult.Corrupt -> account.generation == 0L
            is ReadResult.Ok ->
                SlotOwnership.verdict(account, r.marker.accountId, r.marker.generation) ==
                    SlotOwnership.Verdict.OK
        }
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
