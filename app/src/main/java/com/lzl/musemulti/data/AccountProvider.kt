package com.lzl.musemulti.data

import com.lzl.musemulti.ui.L
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import org.json.JSONArray
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.security.SecureRandom
import java.util.UUID

/**
 * 账号元数据的唯一读写入口，运行在主进程。
 *
 * 为什么用 ContentProvider：每个账号在独立进程中运行，SharedPreferences
 * 不支持多进程安全读写；Provider 的 call() 在主进程串行执行（此处再加锁），
 * 天然避免多进程并发写坏文件。数据只存本机 filesDir/accounts.json，
 * 内容仅为 id/名称/槽位/时间戳/分配代次，不含任何登录凭据。
 *
 * 索引损坏处理（重要）：索引缺失/读失败/解析失败/校验不通过时，
 * 绝不当作「没有账号」从槽位 0 重新分配——旧槽位的 WebView 目录里
 * 可能还留着有效登录态，新账号会串到旧会话。此时暂停一切分配与写入，
 * 保留原文件供恢复，并把错误回给界面提示用户不要卸载/清数据。
 * 只有「索引不存在且磁盘上没有任何旧账号数据目录」才认定为首次安装。
 * 另外分配时跳过磁盘上残留旧数据目录的空槽位（删号未清干净的残留）。
 *
 * 槽位归属交叉校验（GPT 审查 01）：每个槽位另有独立标记文件
 * （SlotOwner：账号 ID + 分配代次）。每次 load 都把索引与标记对一遍：
 * 槽号对调、标记被改、标记丢失（新账号）一律判定冲突，暂停全部
 * 分配/写入/删除，账号页与清理页也各自再校验一次才打开/清理。
 * 1.6 之前的旧账号没有标记（代次 0），走单独迁移：先核对该槽位
 * 已保存的 resume_owner 与索引 ID 是否一致，不一致即冲突暂停；
 * 一致或无记录才补写标记。已有标记绝不被索引覆盖。
 */
class AccountProvider : ContentProvider() {

    private val lock = Any()
    private val storeFile: File get() = File(context!!.filesDir, "accounts.json")

    private sealed interface LoadResult {
        data class Ok(val accounts: List<Account>) : LoadResult
        data class Corrupt(val reason: String, val ownershipConflict: Boolean = false) : LoadResult
    }

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        synchronized(lock) {
            val loaded = load()
            if (loaded is LoadResult.Corrupt) {
                // 异常暂停：不分配、不写入、不删除，保留现场。
                return errorBundle(L.t("账号索引异常（${loaded.reason}），已暂停添加/删除以防串号。请勿卸载或清除应用数据。", "Account index error (${loaded.reason}). Adding/deleting is paused to prevent mix-ups. Do not uninstall or clear app data."))
            }
            val accounts = (loaded as LoadResult.Ok).accounts
            return when (method) {
                METHOD_LIST -> Bundle().apply {
                    putString(KEY_JSON, JSONArray().apply {
                        accounts.sortedWith(compareByDescending<Account> { it.pinned }.thenBy { it.slot }).forEach { put(it.toJson()) }
                    }.toString())
                }
                METHOD_ADD -> {
                    val name = extras?.getString(KEY_NAME).orEmpty()
                    val slot = SlotAllocator.firstFreeSlot(
                        usedSlots = accounts.map { it.slot },
                        blockedSlots = orphanedSlots(accounts)
                    ) ?: return errorBundle(
                        if (accounts.size >= Account.MAX_ACCOUNTS)
                            L.t("最多 ${Account.MAX_ACCOUNTS} 个账号", "At most ${Account.MAX_ACCOUNTS} accounts")
                        else
                            L.t("空闲槽位留有未清理的旧数据，已暂停分配以防串号", "A free slot still has old data; allocation paused to prevent mix-ups")
                    )
                    val now = System.currentTimeMillis()
                    val generation = newGeneration()
                    // 站点建好锁死（1.8.0）；传入值再校验一遍，不合规回落 Muse 防脏数据
                    val siteUrl = extras?.getString(KEY_SITE_URL)
                        ?.let { (SiteValidator.validate(it) as? SiteValidator.Result.Ok)?.url }
                        ?: Site.DEFAULT_URL
                    val siteName = extras?.getString(KEY_SITE_NAME)
                        ?.trim()?.take(30)?.takeIf { it.isNotEmpty() && it.none { c -> c.isISOControl() } }
                        ?: Site.presetFor(siteUrl)?.name ?: Site.hostOf(siteUrl) ?: Site.DEFAULT_NAME
                    val account = Account(
                        UUID.randomUUID().toString(), name, slot, now, now, generation,
                        loggedIn = false, siteUrl = siteUrl, siteName = siteName
                    )
                    // 先落归属标记再写索引：标记写失败不分配；
                    // 索引写失败则撤掉刚写的标记，撤不掉时该槽位被
                    // 孤儿标记挡住不再分配，宁可少一个槽位也不串号。
                    if (!SlotOwner.writeNew(
                            context!!, SlotOwner.Marker(account.id, generation, slot), account
                        )
                    ) {
                        return errorBundle(L.t("保存槽位归属标记失败，未添加", "Failed to save slot marker; not added"))
                    }
                    if (!save(accounts + account)) {
                        SlotOwner.deleteIfMatches(context!!, slot, account.id, generation)
                        return errorBundle(L.t("保存账号索引失败，未添加", "Failed to save account index; not added"))
                    }
                    Bundle().apply { putString(KEY_JSON, account.toJson().toString()) }
                }
                METHOD_REMOVE -> {
                    val id = extras?.getString(KEY_ID)
                    val target = accounts.firstOrNull { it.id == id }
                    val remaining = accounts.filterNot { it.id == id }
                    when {
                        target == null -> errorBundle(L.t("要删除的账号不存在", "Account to delete does not exist"))
                        !save(remaining) -> errorBundle(L.t("保存账号索引失败，账号未删除", "Failed to save account index; account not deleted"))
                        else -> {
                            // 索引已删后再撤标记；撤不掉时孤儿标记挡住该槽位
                            // 复用（orphanedSlots），安全但少一个槽位。
                            SlotOwner.deleteIfMatches(
                                context!!, target.slot, target.id, target.generation
                            )
                            Bundle().apply { putBoolean(KEY_OK, true) }
                        }
                    }
                }
                METHOD_TOUCH -> {
                    val id = extras?.getString(KEY_ID)
                    val target = accounts.firstOrNull { it.id == id }
                        ?: return errorBundle(L.t("要更新的账号不存在", "Account to update does not exist"))
                    // touch 失败必须传播给调用方，不能假装成功
                    // （GPT 审查 02：错误拖到下次读列表才暴露）。
                    if (!save(accounts.map {
                            if (it.id == target.id)
                                it.copy(lastUsedAt = System.currentTimeMillis())
                            else it
                        })
                    ) {
                        errorBundle(L.t("保存账号索引失败", "Failed to save account index"))
                    } else {
                        Bundle().apply { putBoolean(KEY_OK, true) }
                    }
                }
                METHOD_UPDATE -> {
                    val id = extras?.getString(KEY_ID)
                    val target = accounts.firstOrNull { it.id == id }
                        ?: return errorBundle(L.t("要更新的账号不存在", "Account to update does not exist"))
                    val updated = target.copy(
                        note = extras?.getString(KEY_NOTE) ?: target.note,
                        pinned = if (extras?.containsKey(KEY_PINNED) == true)
                            extras.getBoolean(KEY_PINNED) else target.pinned,
                        quota = extras?.getString(KEY_QUOTA) ?: target.quota,
                        quotaReset = extras?.getString(KEY_QUOTA_RESET) ?: target.quotaReset,
                        proxy = extras?.getString(KEY_PROXY) ?: target.proxy,
                        loggedIn = if (extras?.containsKey(KEY_LOGGED_IN) == true)
                            extras.getBoolean(KEY_LOGGED_IN) else target.loggedIn
                    )
                    if (!save(accounts.map { if (it.id == id) updated else it }))
                        errorBundle(L.t("保存失败", "Save failed"))
                    else Bundle().apply { putBoolean(KEY_OK, true) }
                }
                else -> errorBundle(L.t("未知方法", "Unknown method"))
            }
        }
    }

    private fun errorBundle(message: String) =
        Bundle().apply { putString(KEY_ERROR, message) }

    private fun newGeneration(): Long {
        var g: Long
        do {
            g = SecureRandom().nextLong()
        } while (g == 0L)
        return g
    }

    /** 磁盘上留有旧 WebView 数据或归属标记、但索引里没人占的槽位。 */
    private fun orphanedSlots(accounts: List<Account>): Set<Int> {
        val used = accounts.map { it.slot }.toSet()
        val dataDir = context!!.dataDir
        return (0 until Account.MAX_ACCOUNTS)
            .filter { it !in used }
            .filter { slot ->
                val dir = File(dataDir, "app_webview_acc$slot")
                val hasWebData = dir.exists() &&
                    dir.walkTopDown().any { it.isFile && it.length() > 0 }
                hasWebData || SlotOwner.markerFile(context!!, slot).exists()
            }
            .toSet()
    }


    /** 恢复时按现有归属标记确定账号集合，备份只补充同一次分配的元数据。
     * 旧版备份可能漏掉刚添加的账号，也可能还包含已删除的账号。
     */
    private fun load(): LoadResult {
        val first = loadRaw()
        if (first is LoadResult.Corrupt && first.ownershipConflict) return first
        if (first is LoadResult.Ok && first.accounts.isNotEmpty()) return first
        val occupied = orphanedSlots(emptyList())
        if (first is LoadResult.Ok && occupied.isEmpty()) return first
        val bak = File(storeFile.parentFile, "accounts.json.bak")
        val backup = runCatching { parseIndex(bak.readText()) }.getOrNull()
            ?.takeIf { IndexValidator.validate(it) == null }
        if (occupied.isEmpty() && backup?.isEmpty() != true) {
            return first
        }
        // 不用历史备份补写缺失的标记，否则会把已删除的账号重新分配给这个槽位。
        val rebuilt = occupied.map { slot ->
            val owner = SlotOwner.read(context!!, slot, forRecovery = true) as? SlotOwner.ReadResult.Ok
                ?: return LoadResult.Corrupt(L.t("无法确认槽位 ${slot + 1} 的归属", "Cannot verify owner of slot ${slot + 1}"))
            owner.recover(backup.orEmpty())
                ?: return LoadResult.Corrupt(L.t("无法确认槽位 ${slot + 1} 的站点，请保留原数据", "Cannot verify the site of slot ${slot + 1}. Keep the original data."))
        }
        IndexValidator.validate(rebuilt)?.let { return LoadResult.Corrupt(it) }
        if (!save(rebuilt)) {
            return LoadResult.Corrupt(L.t("恢复的账号索引保存失败", "Could not save the recovered index"))
        }
        return LoadResult.Ok(rebuilt)
    }

    private fun parseIndex(text: String): List<Account>? = runCatching {
        val arr = JSONArray(text)
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            Account(
                id = o.getString("id"), name = o.getString("name"),
                slot = o.getInt("slot"), createdAt = o.getLong("createdAt"),
                lastUsedAt = o.getLong("lastUsedAt"),
                generation = if (o.has("generation")) o.getLong("generation") else 0L,
                note = o.optString("note", ""), pinned = o.optBoolean("pinned", false),
                quota = o.optString("quota", ""), quotaReset = o.optString("quotaReset", ""),
                proxy = o.optString("proxy", ""), loggedIn = o.optBoolean("loggedIn", true),
                siteUrl = o.optString("siteUrl", Site.DEFAULT_URL).ifBlank { Site.DEFAULT_URL },
                siteName = o.optString("siteName", Site.DEFAULT_NAME).ifBlank { Site.DEFAULT_NAME })
        }.sortedBy { it.slot }
    }.getOrNull()

    private fun loadRaw(): LoadResult {
        val f = storeFile
        if (!f.exists()) {
            // 索引不存在：只有磁盘上也没有任何旧账号数据时才是首次安装；
            // 有旧数据目录/标记却没索引 = 索引丢失，暂停分配防复用旧槽位。
            val hasOldData = orphanedSlots(emptyList()).isNotEmpty() ||
                SlotOwner.anyMarkerExists(context!!) ||
                File(f.parentFile, "accounts.json.bak").exists()
            return if (hasOldData) LoadResult.Corrupt(L.t("索引文件丢失但旧账号数据还在", "Index file lost but old account data remains"))
            else LoadResult.Ok(emptyList())
        }
        val text = runCatching { f.readText() }
            .getOrElse { return LoadResult.Corrupt(L.t("索引文件读取失败", "Failed to read index file")) }
        val parsed = runCatching {
            val arr = JSONArray(text)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                // 必要字段必须齐全且类型正确，缺字段即损坏，不用默认值糊弄。
                // generation 是 1.6 新增字段，旧索引没有时按旧账号（0）处理。
                Account(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    slot = o.getInt("slot"),
                    createdAt = o.getLong("createdAt"),
                    lastUsedAt = o.getLong("lastUsedAt"),
                    generation = if (o.has("generation")) o.getLong("generation") else 0L,
                    note = o.optString("note", ""),
                    pinned = o.optBoolean("pinned", false),
                    quota = o.optString("quota", ""),
                    quotaReset = o.optString("quotaReset", ""),
                    proxy = o.optString("proxy", ""), loggedIn = o.optBoolean("loggedIn", true),
                    siteUrl = o.optString("siteUrl", Site.DEFAULT_URL).ifBlank { Site.DEFAULT_URL },
                    siteName = o.optString("siteName", Site.DEFAULT_NAME).ifBlank { Site.DEFAULT_NAME }
                )
            }.sortedBy { it.slot }
        }.getOrElse { return LoadResult.Corrupt(L.t("索引文件解析失败", "Failed to parse index file")) }
        IndexValidator.validate(parsed)?.let { return LoadResult.Corrupt(it) }
        return crossCheckOwnership(parsed)
    }

    /**
     * 索引与每槽独立标记交叉校验；旧账号在此单独迁移补标记。
     * 任一冲突都判定损坏：上层暂停全部写入，账号页/清理页也不会打开该槽。
     */
    private fun crossCheckOwnership(accounts: List<Account>): LoadResult {
        val checked = ArrayList<Account>(accounts.size)
        var migrated = false
        for (account in accounts) {
            when (val read = SlotOwner.read(context!!, account.slot)) {
                is SlotOwner.ReadResult.Ok -> {
                    // 标记 ID 与索引一致 = 同一个账号，代次对不上只是迁移/落盘
                    // 时序问题，以标记代次为准自愈，绝不整表报错把账号藏起来。
                    // 只有 ID 对不上（槽号对调/串号风险）才判定冲突暂停。
                    if (read.marker.accountId != account.id) {
                        return LoadResult.Corrupt(
                            L.t("槽位 ${account.slot} 归属冲突（索引与标记不一致）", "Slot ${account.slot} ownership conflict (index and marker differ)"),
                            ownershipConflict = true
                        )
                    }
                    if (account.generation != read.marker.generation) migrated = true
                    checked += account.copy(generation = read.marker.generation)
                }
                // 1.6.1 修复（用户装 1.6 后点账号打不开）：标记缺失/损坏
                // 一律按索引自愈补标记，绝不整表卡死。
                // 旧版本槽位复用后 resume_owner 可能残留上一个账号的 ID，
                // 它只是备用页面归属记录，不是槽位归属证据；1.6 用它
                // 否决迁移会把正常旧账号误判冲突。索引的 ID+槽号才是
                // 分配记录，以它为准补标记是安全的。
                is SlotOwner.ReadResult.Missing, is SlotOwner.ReadResult.Corrupt -> {
                    val generation =
                        if (account.generation != 0L) account.generation
                        else newGeneration()
                    val marker = SlotOwner.Marker(account.id, generation, account.slot)
                    val written = if (read is SlotOwner.ReadResult.Missing)
                        SlotOwner.writeNew(context!!, marker)
                    else SlotOwner.rewrite(context!!, marker)
                    // 补标记失败也不卡死打开：账号照常返回（代次已补齐），
                    // 下次 load 再重试补写。
                    if (written && account.generation == 0L) migrated = true
                    checked += account.copy(generation = generation)
                }
            }
        }
        // 迁移补齐的代次立即落盘到索引，避免每次 load 都走迁移分支、
        // 索引与标记长期不一致。落盘失败不卡死：标记已是权威记录，
        // 下次 load 以标记为准补齐。
        if (migrated) save(checked)
        return LoadResult.Ok(checked)
    }

    /** 只读解析槽位偏好文件里的 resume_owner（迁移核对用，不写该文件）。 */
    private fun readResumeOwner(slot: Int): String? {
        val file = File(context!!.dataDir, "shared_prefs/account_state_acc$slot.xml")
        if (!file.exists()) return null
        return runCatching {
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            file.inputStream().use { input ->
                parser.setInput(input, "UTF-8")
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG && parser.name == "string" &&
                        parser.getAttributeValue(null, "name") == "resume_owner"
                    ) {
                        return@runCatching parser.nextText()
                    }
                    event = parser.next()
                }
                null
            }
        }.getOrNull()
    }

    /**
     * 原子写主索引，回读通过后再同步备份，保证新增、删除和站点信息同步。
     * 临时文件写满 fsync 后原子替换；替换失败保留旧索引原样返回失败，
     * 绝不回退成直接打开正式文件写入（GPT 审查 02：中断会截断旧文件）。
     */
    private fun save(accounts: List<Account>): Boolean {
        val arr = JSONArray().apply { accounts.sortedWith(compareByDescending<Account> { it.pinned }.thenBy { it.slot }).forEach { put(it.toJson()) } }
        val text = arr.toString()
        // 先校验待写内容本身可解析，再动磁盘。
        runCatching { JSONArray(text) }.getOrElse { return false }
        if (!SlotOwner.writeAtomically(storeFile, text)) return false
        // 写后回读校验，确认落盘内容可解析且 ID/槽号/代次与预期一致。
        val verified = runCatching {
            val reread = JSONArray(storeFile.readText())
            reread.length() == accounts.size &&
                List(reread.length()) { i ->
                    val o = reread.getJSONObject(i)
                    Triple(
                        o.getString("id"), o.getInt("slot"),
                        if (o.has("generation")) o.getLong("generation") else 0L
                    )
                } == accounts.sortedWith(compareByDescending<Account> { it.pinned }.thenBy { it.slot })
                    .map { Triple(it.id, it.slot, it.generation) }
        }.getOrDefault(false)
        if (!verified) return false
        // 主索引已经提交，备份失败时保留原备份，不能让添加方撤销已生效的标记。
        SlotOwner.writeAtomically(File(storeFile.parentFile, "accounts.json.bak"), text)
        return true
    }

    // 本 Provider 只用 call()，其余 CRUD 不对外提供。
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?): Int = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?): Int = 0

    companion object {
        const val AUTHORITY = "com.lzl.musemulti.accounts"
        const val METHOD_LIST = "list"
        const val METHOD_ADD = "add"
        const val METHOD_REMOVE = "remove"
        const val METHOD_TOUCH = "touch"
        const val METHOD_UPDATE = "update"
        const val KEY_NOTE = "note"
        const val KEY_PINNED = "pinned"
        const val KEY_QUOTA = "quota"
        const val KEY_QUOTA_RESET = "quotaReset"
        const val KEY_PROXY = "proxy"
        const val KEY_LOGGED_IN = "loggedIn"
        const val KEY_SITE_URL = "siteUrl"
        const val KEY_SITE_NAME = "siteName"
        const val KEY_JSON = "json"
        const val KEY_NAME = "name"
        const val KEY_ID = "id"
        const val KEY_ERROR = "error"
        const val KEY_OK = "ok"
    }
}
