package com.hongguotv.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务并发档位表的回归测试。
 *
 * 设置页直接按 [JsConcurrency.entries] 渲染选项，所以这张表同时是「产品文案」和
 * 「运行时许可数」。四个不变量必须成立，否则会出现用户能选、但设置项错位或无效的情况：
 *  - 许可严格递增（选项从稳到快，符合直觉）；
 *  - key 唯一且稳定（历史版本存过 key，改 key 会让老用户的档位静默回落到默认）；
 *  - 未知/空 key 回落默认档（旧版本写入的脏值不能让 App 起不来）；
 *  - 许可不超过 runtime 池大小 8（超过的部分拿不到实例，属无效配置）。
 */
class JsConcurrencyTest {

    @Test
    fun `许可按档位严格递增`() {
        val permits = JsConcurrency.entries.map { it.permits }
        assertEquals(permits.sorted(), permits)
        assertEquals(permits.distinct(), permits)
    }

    @Test
    fun `key 唯一`() {
        val keys = JsConcurrency.entries.map { it.key }
        assertEquals(keys.size, keys.distinct().size)
    }

    @Test
    fun `历史 key 仍然可用`() {
        // 这三个 key 是旧版本写入 SharedPreferences 的值，不能改名。
        assertEquals(JsConcurrency.CONSERVATIVE, JsConcurrency.of("conservative"))
        assertEquals(JsConcurrency.BALANCED, JsConcurrency.of("balanced"))
        assertEquals(JsConcurrency.EXTREME, JsConcurrency.of("extreme"))
        assertEquals(JsConcurrency.ADVANCED, JsConcurrency.of("advanced"))
    }

    @Test
    fun `未知 key 回落均衡档`() {
        assertEquals(JsConcurrency.BALANCED, JsConcurrency.of(null))
        assertEquals(JsConcurrency.BALANCED, JsConcurrency.of(""))
        assertEquals(JsConcurrency.BALANCED, JsConcurrency.of("ultra"))
    }

    @Test
    fun `进阶档位于均衡与极致之间`() {
        assertEquals(6, JsConcurrency.ADVANCED.permits)
        val order = JsConcurrency.entries
        assertTrue(order.indexOf(JsConcurrency.ADVANCED) > order.indexOf(JsConcurrency.BALANCED))
        assertTrue(order.indexOf(JsConcurrency.ADVANCED) < order.indexOf(JsConcurrency.EXTREME))
    }

    @Test
    fun `许可不超过 runtime 池上限`() {
        // MAX_POOL_SIZE = 8，超过的许可会在 pool.receive() 处挂起，等于无效。
        JsConcurrency.entries.forEach { assertTrue("${it.key} 的许可超过池大小", it.permits <= 8) }
    }

    @After
    fun resetReserve() {
        // 预留是全局单例状态，用例之间必须复位，否则后续用例看到的是别人留下的值。
        JsConcurrencySettings.setInteractiveReserve(false)
        JsConcurrencySettings.set(JsConcurrency.BALANCED.key)
    }

    @Test
    fun `预留只在三路及以上档位生效`() {
        // 保守档 2 路：预留 1 个会把后台砍到 1 路，收益（少等一个任务）远小于吞吐损失。
        JsConcurrencySettings.set(JsConcurrency.CONSERVATIVE.key)
        JsConcurrencySettings.setInteractiveReserve(true)
        assertEquals(0, JsConcurrencySettings.interactiveReserve())

        // 均衡及以上：生效 1 个专属位。
        JsConcurrencySettings.set(JsConcurrency.BALANCED.key)
        assertEquals(1, JsConcurrencySettings.interactiveReserve())
        JsConcurrencySettings.set(JsConcurrency.ADVANCED.key)
        assertEquals(1, JsConcurrencySettings.interactiveReserve())
        JsConcurrencySettings.set(JsConcurrency.EXTREME.key)
        assertEquals(1, JsConcurrencySettings.interactiveReserve())

        // 关掉请求后立刻归零，与档位无关。
        JsConcurrencySettings.setInteractiveReserve(false)
        assertEquals(0, JsConcurrencySettings.interactiveReserve())
    }

    @Test
    fun `播放中改档位预留即时跟着变`() {
        // 场景：在推荐放映里把档位从均衡降到保守——预留必须同时失效，否则后台只剩 1 路。
        JsConcurrencySettings.set(JsConcurrency.BALANCED.key)
        JsConcurrencySettings.setInteractiveReserve(true)
        assertEquals(1, JsConcurrencySettings.interactiveReserve())

        JsConcurrencySettings.set(JsConcurrency.CONSERVATIVE.key)
        assertEquals(0, JsConcurrencySettings.interactiveReserve())

        // 再升回进阶：请求还在，预留自动恢复，不需要重进播放器。
        JsConcurrencySettings.set(JsConcurrency.ADVANCED.key)
        assertEquals(1, JsConcurrencySettings.interactiveReserve())
    }

    @Test
    fun `设置项落到全局配置`() {
        JsConcurrencySettings.set(JsConcurrency.ADVANCED.key)
        assertEquals(6, JsConcurrencySettings.get().permits)
        // 恢复默认，避免影响同 JVM 内的其它用例。
        JsConcurrencySettings.set(JsConcurrency.BALANCED.key)
    }
}
