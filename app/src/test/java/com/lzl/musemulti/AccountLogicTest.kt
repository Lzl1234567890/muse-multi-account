package com.lzl.musemulti

import com.lzl.musemulti.data.Account
import com.lzl.musemulti.data.IndexValidator
import com.lzl.musemulti.data.NameValidator
import com.lzl.musemulti.data.ExternalUrlPolicy
import com.lzl.musemulti.data.SlotAllocator
import com.lzl.musemulti.data.SlotOwnership
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountLogicTest {

    @Test
    fun `empty and blank names rejected`() {
        assertTrue(NameValidator.validate("") is NameValidator.Result.Error)
        assertTrue(NameValidator.validate("   ") is NameValidator.Result.Error)
        assertTrue(NameValidator.validate(null) is NameValidator.Result.Error)
    }

    @Test
    fun `name trimmed and length limited`() {
        val ok = NameValidator.validate("  主号  ") as NameValidator.Result.Ok
        assertEquals("主号", ok.name)
        assertTrue(NameValidator.validate("x".repeat(31)) is NameValidator.Result.Error)
        assertTrue(NameValidator.validate("x".repeat(30)) is NameValidator.Result.Ok)
    }

    @Test
    fun `duplicate names allowed - identity is by id not name`() {
        assertTrue(NameValidator.validate("同名") is NameValidator.Result.Ok)
        assertTrue(NameValidator.validate("同名") is NameValidator.Result.Ok)
    }

    @Test
    fun `slot allocation picks first free and reports full`() {
        assertEquals(0, SlotAllocator.firstFreeSlot(emptyList()))
        assertEquals(1, SlotAllocator.firstFreeSlot(listOf(0, 2)))
        assertEquals(2, SlotAllocator.firstFreeSlot(listOf(0, 1)))
        assertNull(SlotAllocator.firstFreeSlot((0 until 20).toList()))
    }

    @Test
    fun `orphaned slot with leftover data is never allocated`() {
        // 槽位 0 索引里没人占，但磁盘留有旧数据：必须跳过，防新账号串旧会话。
        assertEquals(1, SlotAllocator.firstFreeSlot(emptyList(), blockedSlots = setOf(0)))
        assertNull(SlotAllocator.firstFreeSlot(listOf(1), blockedSlots = (0 until 20).toSet()))
    }

    @Test
    fun `corrupt index detected - duplicate slot or id, out of range, blank id`() {
        fun acc(id: String, slot: Int) = Account(id, "n", slot, 0, 0)
        assertNull(IndexValidator.validate(listOf(acc("a", 0), acc("b", 1))))
        assertNull(IndexValidator.validate(emptyList()))
        assertTrue(IndexValidator.validate(listOf(acc("a", 0), acc("b", 0))) != null)
        assertTrue(IndexValidator.validate(listOf(acc("a", 0), acc("a", 1))) != null)
        assertTrue(IndexValidator.validate(listOf(acc("a", 20))) != null)
        assertTrue(IndexValidator.validate(listOf(acc("a", -1))) != null)
        assertTrue(IndexValidator.validate(listOf(acc("", 0))) != null)
    }

    @Test
    fun `swapped slots detected by ownership marker`() {
        // GPT 审查 01：A、B 槽号对调后索引校验看不出，标记校验必须报冲突。
        val a = Account("a", "n", slot = 1, 0, 0, generation = 111L)
        val b = Account("b", "n", slot = 0, 0, 0, generation = 222L)
        // 槽位 0 的标记仍是 A（代次 111），索引却说槽位 0 是 B。
        assertEquals(
            SlotOwnership.Verdict.CONFLICT,
            SlotOwnership.verdict(b, markerId = "a", markerGeneration = 111L)
        )
        assertEquals(
            SlotOwnership.Verdict.CONFLICT,
            SlotOwnership.verdict(a, markerId = "b", markerGeneration = 222L)
        )
        // 正常对应与代次不符。
        assertEquals(
            SlotOwnership.Verdict.OK,
            SlotOwnership.verdict(a, markerId = "a", markerGeneration = 111L)
        )
        assertEquals(
            SlotOwnership.Verdict.CONFLICT,
            SlotOwnership.verdict(a, markerId = "a", markerGeneration = 999L)
        )
    }

    @Test
    fun `legacy account without marker migrates, new account missing marker conflicts`() {
        val legacy = Account("a", "n", slot = 0, 0, 0, generation = 0L)
        assertEquals(
            SlotOwnership.Verdict.LEGACY_MISSING,
            SlotOwnership.verdict(legacy, markerId = null, markerGeneration = 0L)
        )
        // 迁移已写标记、索引代次未落盘：以标记为准。
        assertEquals(
            SlotOwnership.Verdict.OK,
            SlotOwnership.verdict(legacy, markerId = "a", markerGeneration = 555L)
        )
        val fresh = Account("a", "n", slot = 0, 0, 0, generation = 555L)
        assertEquals(
            SlotOwnership.Verdict.CONFLICT,
            SlotOwnership.verdict(fresh, markerId = null, markerGeneration = 0L)
        )
    }

    @Test
    fun `external url only for main frame user gesture necessary schemes`() {
        // GPT 审查 04。
        assertTrue(ExternalUrlPolicy.isAllowed("tel", isForMainFrame = true, hasGesture = true))
        assertTrue(ExternalUrlPolicy.isAllowed("mailto", isForMainFrame = true, hasGesture = true))
        assertFalse(ExternalUrlPolicy.isAllowed("tel", isForMainFrame = true, hasGesture = false))
        assertFalse(ExternalUrlPolicy.isAllowed("tel", isForMainFrame = false, hasGesture = true))
        assertFalse(ExternalUrlPolicy.isAllowed("intent", isForMainFrame = true, hasGesture = true))
        assertFalse(ExternalUrlPolicy.isAllowed("file", isForMainFrame = true, hasGesture = true))
        assertFalse(ExternalUrlPolicy.isAllowed("javascript", isForMainFrame = true, hasGesture = true))
        assertFalse(ExternalUrlPolicy.isAllowed(null, isForMainFrame = true, hasGesture = true))
    }
}
