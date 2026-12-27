package com.lzl.musemulti

import com.lzl.musemulti.data.Account
import com.lzl.musemulti.data.IndexValidator
import com.lzl.musemulti.data.NameValidator
import com.lzl.musemulti.data.SlotAllocator
import org.junit.Assert.assertEquals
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
        assertNull(SlotAllocator.firstFreeSlot((0 until 12).toList()))
    }

    @Test
    fun `orphaned slot with leftover data is never allocated`() {
        // 槽位 0 索引里没人占，但磁盘留有旧数据：必须跳过，防新账号串旧会话。
        assertEquals(1, SlotAllocator.firstFreeSlot(emptyList(), blockedSlots = setOf(0)))
        assertNull(SlotAllocator.firstFreeSlot(listOf(1), blockedSlots = (0 until 12).toSet()))
    }

    @Test
    fun `corrupt index detected - duplicate slot or id, out of range, blank id`() {
        fun acc(id: String, slot: Int) = Account(id, "n", slot, 0, 0)
        assertNull(IndexValidator.validate(listOf(acc("a", 0), acc("b", 1))))
        assertNull(IndexValidator.validate(emptyList()))
        assertTrue(IndexValidator.validate(listOf(acc("a", 0), acc("b", 0))) != null)
        assertTrue(IndexValidator.validate(listOf(acc("a", 0), acc("a", 1))) != null)
        assertTrue(IndexValidator.validate(listOf(acc("a", 12))) != null)
        assertTrue(IndexValidator.validate(listOf(acc("a", -1))) != null)
        assertTrue(IndexValidator.validate(listOf(acc("", 0))) != null)
    }
}
