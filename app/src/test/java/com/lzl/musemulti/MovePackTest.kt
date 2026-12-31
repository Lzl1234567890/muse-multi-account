package com.lzl.musemulti

import com.lzl.musemulti.ui.MovePack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 搬家包逻辑层测试：全部用假 Cookie，绝不碰真实登录态。
 */
class MovePackTest {

    private val fakePlaintext =
        """{"v":2,"kind":"movepack","account":{"name":"测试号"},"cookie":"fake_session=FAKEVALUE123; csrf=FAKECSRF456"}"""

    @Test
    fun `encrypt decrypt roundtrip with fake cookie`() {
        val bytes = MovePack.encrypt(fakePlaintext, "correct horse", kind = MovePack.KIND)
        val text = String(bytes, Charsets.UTF_8)
        // 信封里绝不能出现明文 Cookie。
        assertFalse(text.contains("FAKEVALUE123"))
        assertTrue(text.contains("\"kind\":\"movepack\""))
        assertEquals(fakePlaintext, MovePack.decrypt(bytes, "correct horse"))
    }

    @Test
    fun `wrong password fails gcm and reveals nothing`() {
        val bytes = MovePack.encrypt(fakePlaintext, "correct horse", kind = MovePack.KIND)
        try {
            MovePack.decrypt(bytes, "wrong password")
            fail("wrong password must throw")
        } catch (e: Exception) {
            assertFalse(e.message.orEmpty().contains("FAKEVALUE123"))
        }
    }

    @Test
    fun `tampered file fails gcm`() {
        val bytes = MovePack.encrypt(fakePlaintext, "correct horse", kind = MovePack.KIND)
        val text = String(bytes, Charsets.UTF_8)
        // 翻转 data 里一个 Base64 字符，模拟文件被改。
        val dataStart = text.indexOf("\"data\":\"") + 8
        val flipped = if (text[dataStart] == 'A') 'B' else 'A'
        val tampered = text.substring(0, dataStart) + flipped + text.substring(dataStart + 1)
        try {
            MovePack.decrypt(tampered.toByteArray(Charsets.UTF_8), "correct horse")
            fail("tampered file must throw")
        } catch (e: Exception) {
            // 预期：GCM 校验失败
        }
    }

    @Test
    fun `v1 backup envelope from old version still decrypts`() {
        // 旧版（android.util.Base64 + 同算法）生成的 v1 备份样本，密码只有 8 位以下也须可解：
        // 导入不设长度下限，老备份不能被新版锁死。
        val v1 = """{"v":1,"salt":"AQIDBAUGBwgJCgsMDQ4PEA==","iv":"FRYXGBkaGxwdHh8g","data":"9dH9DYXxA4B5mzHw9FyaZtyHxulZ6/Vi1rTpjJsjemtuE4k671utCe9sWximqjYXKaWUjZXWANbky+sApavxqfMA0N7vN4Yh5KCyCCFwEEyn/3NWEyZUHWJhWsGMjwztWynhviqaN289hEQV89aA/cHqY4z83Mc5R/8lNd4FPOow9qXohw=="}"""
        val plain = MovePack.decrypt(v1.toByteArray(Charsets.UTF_8), "oldpass4")
        assertTrue(plain.contains("\"accounts\""))
        assertTrue(plain.contains("old-account"))
        assertFalse(plain.contains("movepack"))
    }

    @Test
    fun `backup export stays v1 envelope without kind`() {
        val bytes = MovePack.encrypt("""{"v":1,"accounts":[],"tasks":[]}""", "backup-password")
        val text = String(bytes, Charsets.UTF_8)
        assertTrue(text.contains("\"v\":1"))
        assertFalse(text.contains("kind"))
        assertEquals(
            """{"v":1,"accounts":[],"tasks":[]}""",
            MovePack.decrypt(bytes, "backup-password")
        )
    }

    @Test
    fun `password rules - min 8 and confirm match`() {
        assertTrue(MovePack.passwordError("short", "short") != null)
        assertTrue(MovePack.passwordError("1234567", "1234567") != null)
        assertTrue(MovePack.passwordError("12345678", "12345679") != null)
        assertNull(MovePack.passwordError("12345678", "12345678"))
    }

    @Test
    fun `cookie header parsing keeps pairs and drops junk`() {
        val pairs = MovePack.parseCookieHeader(
            "fake_session=FAKEVALUE123; csrf=FAKECSRF456; broken; =noname; spaced = ok ; eq=a=b=c"
        )
        assertEquals(
            listOf(
                "fake_session" to "FAKEVALUE123",
                "csrf" to "FAKECSRF456",
                "spaced" to "ok",
                "eq" to "a=b=c"
            ),
            pairs
        )
        assertTrue(MovePack.parseCookieHeader("").isEmpty())
        // 名字带空白的注入式条目必须丢弃，防拼写回串时注入属性。
        assertTrue(MovePack.parseCookieHeader("bad name=1").isEmpty())
    }

    @Test
    fun `set cookie string has conservative attributes`() {
        val now = 1_767_000_000_000L // 2026-01-01 前后
        val session = MovePack.buildSetCookie("fake_session", "FAKEVALUE123", now)
        assertTrue(session.startsWith("fake_session=FAKEVALUE123;"))
        assertTrue(session.contains("Domain=muse.ai"))
        assertTrue(session.contains("Path=/"))
        assertTrue(session.contains("Secure"))
        assertTrue(session.contains("SameSite=Lax"))
        assertTrue(session.contains("HttpOnly")) // 会话类名字加 HttpOnly
        assertTrue(session.contains("Expires="))
        assertTrue(session.endsWith("GMT"))

        val csrf = MovePack.buildSetCookie("csrf_token_hint", "x", now)
        // 名字含 token 按会话类处理；普通功能 Cookie 不加 HttpOnly，免得前端 JS 读不到。
        val plain = MovePack.buildSetCookie("locale", "zh", now)
        assertFalse(plain.contains("HttpOnly"))
        assertTrue(csrf.contains("HttpOnly"))
    }

    @Test
    fun `expires format is rfc1123 gmt`() {
        // 2026-01-01T00:00:00Z
        assertEquals("Thu, 01 Jan 2026 00:00:00 GMT", MovePack.formatExpires(1767225600000L))
    }

    @Test
    fun `unique name never overwrites existing account`() {
        assertEquals("大号", MovePack.uniqueName("大号", setOf("小号")))
        assertEquals("大号（搬家）", MovePack.uniqueName("大号", setOf("大号")))
        assertEquals("大号（搬家2）", MovePack.uniqueName("大号", setOf("大号", "大号（搬家）")))
        val long = "x".repeat(30)
        val renamed = MovePack.uniqueName(long, setOf(long))
        assertTrue(renamed.length <= 30)
        assertTrue(renamed.endsWith("（搬家）"))
    }
}
