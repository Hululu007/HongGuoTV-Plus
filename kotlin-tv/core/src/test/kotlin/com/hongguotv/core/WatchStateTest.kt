// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「已看完」判定的回归测试。
 *
 * 现场问题：看到最后一集最后一秒按返回，历史页仍挂着进度、详情页仍写「继续第 N 集」。
 * 根因是只看播放器 STATE_ENDED，片尾几秒退出时那个回调还没来；这里把判据钉在时间上。
 */
class WatchStateTest {

    private fun progress(
        position: Long,
        duration: Long = 100_000L,
        completed: Boolean = false,
        index: Int = 0,
        count: Int = 10,
    ) = BackupProgress(
        series = Series("1", "测试剧"),
        episodeId = "ep-$index",
        episodeIndex = index,
        position = position,
        duration = duration,
        completed = completed,
        updatedAt = 1L,
        episodeCount = count,
    )

    @Test
    fun `停在片尾余量内算看完`() {
        // 剩 2 秒退出：ENDED 不会来，但这就是看完了。
        assertTrue(WatchState.isFinished(98_500L, 100_000L))
        assertTrue(WatchState.isFinished(99_999L, 100_000L))
    }

    @Test
    fun `片源时长高报时按比例兜底`() {
        // 实际画面 100 秒、上报 104 秒：进度最多到 100/104 = 96%，靠剩余时间判不出来。
        assertTrue(WatchState.isFinished(102_000L, 104_000L))
    }

    @Test
    fun `中段退出不算看完`() {
        assertFalse(WatchState.isFinished(50_000L, 100_000L))
        assertFalse(WatchState.isFinished(95_000L, 100_000L))
    }

    @Test
    fun `时长未知时只认显式标记`() {
        assertFalse(WatchState.isFinished(90_000L, 0L))
        assertTrue(WatchState.isFinished(completed = true, position = 90_000L, duration = 0L))
    }

    @Test
    fun `整部剧看完要求最后一集`() {
        assertTrue(WatchState.isSeriesFinished(completed = true, episodeIndex = 23, episodeCount = 24, position = 0L, duration = 100_000L))
        // 第 5 集看完只是「这一集看完了」，整剧还有得看。
        assertFalse(WatchState.isSeriesFinished(completed = true, episodeIndex = 4, episodeCount = 24, position = 0L, duration = 100_000L))
        // 总集数未知时退化成「这条进度已看完」。
        assertTrue(WatchState.isSeriesFinished(completed = true, episodeIndex = 4, episodeCount = 0, position = 0L, duration = 100_000L))
    }

    @Test
    fun `旧备份没有集数时用剧集对象兜底`() {
        // 只存了 series、没存 episodeCount 的老记录：series.episodes 里有 24 集，
        // 那么「看完第 5 集」仍然是没看完，不能因为缺字段就报已看完。
        val old = BackupProgress(
            series = Series("1", "测试剧", episodes = List(24) { "ep-$it" }),
            episodeId = "ep-4",
            episodeIndex = 4,
            position = 0L,
            duration = 100_000L,
            completed = true,
            updatedAt = 1L,
            episodeCount = 0,
        )
        assertFalse(WatchState.isSeriesFinished(old))
        assertTrue(WatchState.isSeriesFinished(old.copy(episodeIndex = 23)))
    }

    @Test
    fun `短视频的片尾余量按时长收敛`() {
        // 20 秒的预告：留 3 秒等于「播了 85% 就算看完」，要按 1/8 收敛到 2.5 秒。
        assertFalse(WatchState.isFinished(16_000L, 20_000L))
        assertTrue(WatchState.isFinished(18_000L, 20_000L))
        // 正片仍是完整的 3 秒。
        assertTrue(WatchState.isFinished(97_500L, 100_000L))
    }

    @Test
    fun `settle 把片尾进度收敛成已看完并归零`() {
        val settled = WatchState.settle(progress(position = 99_500L))
        assertTrue(settled.completed)
        assertEquals(0L, settled.position)
    }

    @Test
    fun `settle 不碰没看完的进度`() {
        val midway = progress(position = 42_000L)
        assertSame(midway, WatchState.settle(midway))
    }

    @Test
    fun `settle 对已规范的数据原样返回`() {
        // 每次心跳都会走一遍 settle，已经收敛过的对象不能再复制一次，避免无谓写盘与重组。
        val done = progress(position = 0L, completed = true)
        assertSame(done, WatchState.settle(done))
    }
}
