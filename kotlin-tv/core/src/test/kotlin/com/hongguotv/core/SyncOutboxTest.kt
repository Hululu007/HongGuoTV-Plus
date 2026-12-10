// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncOutboxTest {

    private fun fav(id: String, add: Boolean, at: Long = 1L) = SyncOp.Favorite(id, add, at)

    private fun prog(id: String, pos: Long, at: Long) =
        SyncOp.Progress(id, "ep-$id", 3, pos, 1_000L, at)

    @Test
    fun `same series favorite collapses to last action`() {
        val box = SyncOutbox.empty()
        box.enqueue(fav("a", true, 1))
        box.enqueue(fav("a", false, 2))
        box.enqueue(fav("a", true, 3))

        assertEquals(1, box.size())
        val only = box.snapshot().single()
        assertEquals(fav("a", true, 3), only)
    }

    @Test
    fun `older progress never overwrites newer one`() {
        val box = SyncOutbox.empty()
        box.enqueue(prog("a", pos = 900, at = 200))
        box.enqueue(prog("a", pos = 100, at = 100)) // 迟到的旧进度

        val only = box.snapshot().single() as SyncOp.Progress
        assertEquals(900L, only.position)
        assertEquals(200L, only.updatedAt)
    }

    @Test
    fun `different kinds of the same series are kept apart`() {
        val box = SyncOutbox.empty()
        box.enqueue(fav("a", false, 1))
        box.enqueue(prog("a", pos = 500, at = 2))
        box.enqueue(SyncOp.HistoryDelete("a", "ep-a", 3))

        assertEquals(3, box.size())
    }

    @Test
    fun `remove only drops the exact entry that was uploaded`() {
        val box = SyncOutbox.empty()
        val first = prog("a", pos = 500, at = 100)
        box.enqueue(first)
        box.enqueue(prog("a", pos = 900, at = 200))

        box.remove(first) // 上传期间又前进了，旧那份的成功回调不能清掉新那份

        val only = box.snapshot().single() as SyncOp.Progress
        assertEquals(900L, only.position)

        box.remove(only)
        assertTrue(box.isEmpty())
    }

    @Test
    fun `encode and decode round trip`() {
        val box = SyncOutbox.empty()
        box.enqueue(fav("a", true, 11))
        box.enqueue(prog("b", pos = 700, at = 22))
        box.enqueue(SyncOp.HistoryDelete("c", "ep-c", 33))

        val restored = SyncOutbox.decode(box.encode())

        assertEquals(box.snapshot(), restored.snapshot())
    }

    @Test
    fun `overflow drops oldest progress but keeps intents`() {
        val box = SyncOutbox.empty(limit = 3)
        box.enqueue(fav("keep", true, 1))
        box.enqueue(SyncOp.HistoryDelete("keep2", "ep", 2))
        box.enqueue(prog("p1", pos = 1, at = 10))
        box.enqueue(prog("p2", pos = 2, at = 20))

        assertEquals(3, box.size())
        val keys = box.snapshot().map { it.key }.toSet()
        assertTrue("收藏不能被淘汰", "f:keep" in keys)
        assertTrue("删除意图不能被淘汰", "h:keep2" in keys)
        assertTrue("应淘汰最旧的进度", "p:p1" !in keys)
    }

    @Test
    fun `corrupted payload yields empty queue instead of throwing`() {
        assertTrue(SyncOutbox.decode("{not json}").isEmpty())
        assertTrue(SyncOutbox.decode(null).isEmpty())
    }

    /**
     * 审计发现的场景：取消收藏与重新收藏几乎同时发生，两个动作的入队顺序可能与点击顺序相反。
     * 若只按「后到者覆盖」，迟到的 `add=false` 会把用户最后一次「收藏」顶掉，
     * 而墓碑已经被那次收藏清掉 —— 云端删了、本机留着，两端长期不一致。
     */
    @Test
    fun `stale favorite arriving late cannot undo the newest click`() {
        val box = SyncOutbox.empty()
        box.enqueue(fav("a", true, at = 200))   // 用户最后点的是「收藏」
        box.enqueue(fav("a", false, at = 100))  // 更早的「取消」迟到

        assertEquals(fav("a", true, 200), box.snapshot().single())
    }

    /** 同一毫秒内的连点没有先后可分，按「最后一次点击说了算」处理。 */
    @Test
    fun `same timestamp keeps the later click`() {
        val box = SyncOutbox.empty()
        box.enqueue(fav("a", true, at = 100))
        box.enqueue(fav("a", false, at = 100))

        assertEquals(fav("a", false, 100), box.snapshot().single())
    }

    /**
     * 队列里全是收藏、一条进度都没有时也必须能裁剪。
     * 旧实现只淘汰 Progress，这种账号会让队列永久超过上限、prefs 里的 JSON 一路涨。
     */
    @Test
    fun `trim still bounds the queue when there is no progress to drop`() {
        val box = SyncOutbox.empty(limit = 3)
        repeat(5) { i -> box.enqueue(fav("f$i", true, at = (i + 1).toLong())) }

        assertEquals(3, box.size())
        val kept = box.snapshot().map { (it as SyncOp.Favorite).seriesId }.toSet()
        assertEquals(setOf("f2", "f3", "f4"), kept)
    }

    /** 解码后仍然保持时间单调：先到的旧动作不会因为落盘顺序变化而复活。 */
    @Test
    fun `decode preserves the newest action per key`() {
        val box = SyncOutbox.empty()
        box.enqueue(fav("a", true, at = 300))
        val restored = SyncOutbox.decode(box.encode())

        assertEquals(box.snapshot(), restored.snapshot())
        assertEquals(1, restored.size())
    }
}
