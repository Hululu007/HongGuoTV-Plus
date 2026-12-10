// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui

import com.hongguotv.nativeapp.ui.screens.calendarCategory
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 上新日历左上角标签，两套编码并存（真机 100+ 部以详情页演员表为判据实跑）：
 *  - 未上线 detail_schema：1002=真人剧、1007=漫剧；
 *  - 已上线 content_type：1=真人剧、1004=漫剧（有演员全是 1，无演员全是 1004）。
 * 旧实现把 1004 当未知、把 1 当漫剧，整片标错，已按实测纠正。
 */
class CalendarCategoryTest {
    @Test
    fun `未上线 content 1002 is labeled 真人剧`() {
        assertEquals("真人剧", calendarCategory(1002))
    }

    @Test
    fun `未上线 content 1007 is labeled 漫剧`() {
        assertEquals("漫剧", calendarCategory(1007))
    }

    @Test
    fun `已上线行的 content 1 is labeled 真人剧`() {
        assertEquals("真人剧", calendarCategory(1))
    }

    @Test
    fun `已上线行的 content 1004 is labeled 漫剧`() {
        // 沙箱前两天已上线抽 50 部：1004 的 33 部演员表全空（漫剧），零反例。
        assertEquals("漫剧", calendarCategory(1004))
    }

    @Test
    fun `unknown content type has no label`() {
        assertEquals("", calendarCategory(0))
        assertEquals("", calendarCategory(9999))
    }
}
