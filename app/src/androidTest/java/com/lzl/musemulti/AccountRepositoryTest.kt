package com.lzl.musemulti

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lzl.musemulti.data.AccountRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 仪器测试（需真机/模拟器）：验证元数据经 ContentProvider 的增删与槽位复用。
 * 真实网站登录隔离无法可靠自动化，见 README 人工验收清单。
 */
@RunWith(AndroidJUnit4::class)
class AccountRepositoryTest {

    @Test
    fun addListRemove_andSlotReuse() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = AccountRepository(context)
        val before = repo.list().size

        val a = repo.add("测试A")!!
        val b = repo.add("测试B")!!
        assertTrue(a.slot != b.slot)
        assertEquals(before + 2, repo.list().size)

        repo.remove(a.id)
        val c = repo.add("测试C")!!
        assertEquals("删除后槽位应被复用", a.slot, c.slot)

        repo.remove(b.id)
        repo.remove(c.id)
        assertEquals(before, repo.list().size)
    }
}
