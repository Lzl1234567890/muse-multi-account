package com.lzl.musemulti

import com.lzl.musemulti.data.Account
import com.lzl.musemulti.data.AccountState
import com.lzl.musemulti.data.Site
import com.lzl.musemulti.data.SiteRules
import com.lzl.musemulti.data.SiteValidator
import com.lzl.musemulti.ui.DashboardLogic
import com.lzl.musemulti.ui.MovePack
import com.lzl.musemulti.ui.PromptLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.8.0：自定义站点 / 看板 / Prompt 纯逻辑测试，全部假数据。 */
class SiteAndFeaturesTest {
    @Test
    fun `origin label reflects current page without path or login parameters`() {
        assertEquals("login.example.org", Site.displayOrigin("https://Login.Example.org:443/path?q=abc#fragment"))
        assertEquals("example.org:8443", Site.displayOrigin("https://example.org:8443/login"))
        assertEquals("http://example.org", Site.displayOrigin("http://example.org"))
        assertEquals("example.org", Site.displayOrigin("https://user@example.org/"))
    }

    @Test
    fun `unconfirmed pages cannot retain a trusted host label`() {
        for (value in listOf(null, "", "about:blank", "file:///readme", "not a URL", "//example.org")) {
            assertNull(Site.displayOrigin(value))
        }
    }


    @Test
    fun `site validator accepts https and normalizes`() {
        val r = SiteValidator.validate("https://Example.COM/chat/")
        assertTrue(r is SiteValidator.Result.Ok)
        r as SiteValidator.Result.Ok
        assertEquals("https://example.com/chat", r.url)
        assertEquals("example.com", r.host)
        val preset = SiteValidator.validate("https://chatgpt.com")
        assertTrue(preset is SiteValidator.Result.Ok)
    }

    @Test
    fun `site validator rejects http private userinfo port junk`() {
        listOf(
            "http://example.com", "https://localhost", "https://127.0.0.1",
            "https://192.168.1.1", "https://10.0.0.5", "https://172.16.0.1",
            "https://user:pass@example.com", "https://example.com:8080",
            "https://example", "not a url", "", "https://exa mple.com",
            "https://foo.local", "javascript:alert(1)"
        ).forEach {
            assertTrue("should reject: $it", SiteValidator.validate(it) is SiteValidator.Result.Error)
        }
        assertTrue(SiteValidator.validate("https://example.com:443") is SiteValidator.Result.Ok)
    }

    @Test
    fun `login verdict per site`() {
        val v = SiteRules.Verdict.LOGGED_IN
        val out = SiteRules.Verdict.LOGGED_OUT
        val unk = SiteRules.Verdict.UNKNOWN
        // Muse 沿用旧行为：非登录页+任意 Cookie
        assertEquals(v, SiteRules.verdict("https://muse.ai", "https://muse.ai/chat", setOf("a")))
        assertEquals(out, SiteRules.verdict("https://muse.ai", "https://muse.ai/login", setOf("a")))
        assertEquals(unk, SiteRules.verdict("https://muse.ai", "https://muse.ai/chat", emptySet()))
        // ChatGPT 要会话 Cookie 名，匿名 Cookie 不算
        assertEquals(unk, SiteRules.verdict("https://chatgpt.com", "https://chatgpt.com/", setOf("oai-did")))
        assertEquals(v, SiteRules.verdict("https://chatgpt.com", "https://chatgpt.com/",
            setOf("__secure-next-auth.session-token")))
        assertEquals(out, SiteRules.verdict("https://chatgpt.com", "https://chatgpt.com/auth/login",
            setOf("__secure-next-auth.session-token")))
        // Claude
        assertEquals(v, SiteRules.verdict("https://claude.ai", "https://claude.ai/new", setOf("sessionkey")))
        assertEquals(out, SiteRules.verdict("https://claude.ai", "https://claude.ai/login", setOf("sessionkey")))
        // Gemini 只认 /app 落地
        assertEquals(v, SiteRules.verdict("https://gemini.google.com", "https://gemini.google.com/app", setOf("sid")))
        assertEquals(unk, SiteRules.verdict("https://gemini.google.com", "https://gemini.google.com/", setOf("sid")))
        // 异域（OAuth 中）不误判
        assertEquals(unk, SiteRules.verdict("https://gemini.google.com",
            "https://accounts.google.com/signin", setOf("sid")))
        // 自定义站：不自动标已登录，只在登录路径标未登录
        assertEquals(unk, SiteRules.verdict("https://example.com", "https://example.com/home", setOf("session")))
        assertEquals(out, SiteRules.verdict("https://example.com", "https://example.com/login", setOf("session")))
    }

    @Test
    fun `safe restore url respects allowed host`() {
        assertEquals("https://muse.ai/chat", AccountState.safeRestoreUrl("https://muse.ai/chat?x=1"))
        assertNull(AccountState.safeRestoreUrl("https://chatgpt.com/"))
        assertEquals("https://chatgpt.com/c/1",
            AccountState.safeRestoreUrl("https://chatgpt.com/c/1?y=2", "chatgpt.com"))
        assertNull(AccountState.safeRestoreUrl("https://evil-chatgpt.com/", "chatgpt.com"))
        assertEquals("https://sub.example.com/a",
            AccountState.safeRestoreUrl("https://sub.example.com/a", "example.com"))
    }

    @Test
    fun `old account json without site defaults to Muse`() {
        // Account.fromJson 依赖 org.json，JVM 单测里 org.json 是 stub；
        // 这里只验默认值常量与构造默认，JSON 兼容靠 optString 默认参数（代码审查）。
        val a = Account("id1", "旧号", 0, 0, 0)
        assertEquals(Site.DEFAULT_URL, a.siteUrl)
        assertEquals(Site.DEFAULT_NAME, a.siteName)
        assertTrue(Site.isMuse(a.siteUrl))
    }

    @Test
    fun `movepack set cookie domain parameterizes`() {
        val now = 1_700_000_000_000L
        assertTrue(MovePack.buildSetCookie("fake_session", "V", now).contains("Domain=muse.ai"))
        assertTrue(MovePack.buildSetCookie("fake_session", "V", now, "chatgpt.com")
            .contains("Domain=chatgpt.com"))
    }

    @Test
    fun `dashboard sort pinned first then recent and summary`() {
        fun acc(name: String, slot: Int, pinned: Boolean, used: Long,
                loggedIn: Boolean, site: String = Site.DEFAULT_URL) =
            Account("id$slot", name, slot, 0, used, pinned = pinned,
                loggedIn = loggedIn, siteUrl = site)
        val list = listOf(
            acc("a", 0, false, 100, true),
            acc("b", 1, true, 50, false),
            acc("c", 2, false, 200, false, "https://example.com")
        )
        assertEquals(listOf("b", "c", "a"), DashboardLogic.sorted(list).map { it.name })
        val (inC, outC, unk) = DashboardLogic.summary(list)
        assertEquals(1, inC); assertEquals(1, outC); assertEquals(1, unk)
        assertEquals(DashboardLogic.Status.UNKNOWN, DashboardLogic.statusOf(list[2]))
    }

    @Test
    fun `prompt limits enforced`() {
        assertNull(PromptLogic.validate("标题", "内容", 0, isNew = true))
        assertTrue(PromptLogic.validate("", "内容", 0, true) != null)
        assertTrue(PromptLogic.validate("标题", "", 0, true) != null)
        assertTrue(PromptLogic.validate("标题", "x".repeat(4001), 0, true) != null)
        assertTrue(PromptLogic.validate("标题", "内容", 50, isNew = true) != null)
        assertNull(PromptLogic.validate("标题", "内容", 50, isNew = false))
        assertEquals(4, PromptLogic.presets(0L).size)
    }
}
