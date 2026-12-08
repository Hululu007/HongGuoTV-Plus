// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「新剧」页两个筛选维度的回归测试。
 *
 * 新剧推荐按受众筛（走官方 cell_gender），上新日历按内容类型筛（本地按 content_type）。
 * 二者参数口径不同，最容易出错的是把标签写成对方的值（比如把「男生」映射成 2）。
 */
class NewDramaFilterTest {

    @Test
    fun `新剧推荐性别映射官方 cell_gender`() {
        // 官方口径：2=全部（默认）/ 1=男频 / 0=女频。
        assertEquals("2", NewSeriesGender.ALL.jsValue)
        assertEquals("1", NewSeriesGender.MALE.jsValue)
        assertEquals("0", NewSeriesGender.FEMALE.jsValue)
    }

    @Test
    fun `未知性别标签回落全部`() {
        assertEquals(NewSeriesGender.ALL, NewSeriesGender.of(null))
        assertEquals(NewSeriesGender.ALL, NewSeriesGender.of("未知"))
        assertEquals(NewSeriesGender.MALE, NewSeriesGender.of("男生"))
    }

    @Test
    fun `日历内容类型按官方 content_type 过滤`() {
        val real = 1004   // 真人短剧
        val comic = 1     // 漫剧 / AI
        val unknown = 0   // 未标注
        assertTrue(CalendarContentType.ALL.matches(real))
        assertTrue(CalendarContentType.ALL.matches(comic))
        assertTrue(CalendarContentType.ALL.matches(unknown))
        assertTrue(CalendarContentType.REAL.matches(real))
        assertFalse(CalendarContentType.REAL.matches(comic))
        assertTrue(CalendarContentType.COMIC.matches(comic))
        assertFalse(CalendarContentType.COMIC.matches(real))
        // 未标注只归入「全部」，不误标成真人剧或漫剧。
        assertFalse(CalendarContentType.REAL.matches(unknown))
        assertFalse(CalendarContentType.COMIC.matches(unknown))
    }

    @Test
    fun `未知内容类型标签回落全部`() {
        assertEquals(CalendarContentType.ALL, CalendarContentType.of(null))
        assertEquals(CalendarContentType.ALL, CalendarContentType.of("AI剧"))
        assertEquals(CalendarContentType.COMIC, CalendarContentType.of("漫剧"))
    }
}
