// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 续播起算口径回归测试。放映刷剧切到看过/看完的剧、接着看、详情页续播共用这一套。
 */
class ResumePolicyTest {

    @Test
    fun `该集看完且后面还有集 从下一集开头播`() {
        // 第 2 集（index=1）看完，全 10 集 → 从第 3 集（index=2）0 秒起。
        assertEquals(2 to 0L, ResumePolicy.pointOf(true, 1, 12345L, 10))
    }

    @Test
    fun `该集看完但已是最后一集 停在末集不越界`() {
        // 最后一集（index=9）看完 → 不能进 index=10，停在末集原位置。
        assertEquals(9 to 0L, ResumePolicy.pointOf(true, 9, 0L, 10))
    }

    @Test
    fun `看一半的剧 停在原集原位置续播`() {
        assertEquals(3 to 42_000L, ResumePolicy.pointOf(false, 3, 42_000L, 10))
    }

    @Test
    fun `集号越界夹到合法范围`() {
        // 进度里集号超过当前剧集数（剧集列表变短）→ 夹到末集。
        assertEquals(4 to 7_000L, ResumePolicy.pointOf(false, 99, 7_000L, 5))
        // 负集号 → 夹到第 1 集。
        assertEquals(0 to 0L, ResumePolicy.pointOf(false, -3, 0L, 5))
    }

    @Test
    fun `负位置归零`() {
        assertEquals(1 to 0L, ResumePolicy.pointOf(false, 1, -500L, 8))
    }

    @Test
    fun `单集剧看完不越界`() {
        assertEquals(0 to 0L, ResumePolicy.pointOf(true, 0, 0L, 1))
    }
}
