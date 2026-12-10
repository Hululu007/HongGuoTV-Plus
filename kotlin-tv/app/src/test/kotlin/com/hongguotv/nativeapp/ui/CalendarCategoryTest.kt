// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui

import com.hongguotv.nativeapp.ui.screens.calendarCategory
import org.junit.Assert.assertEquals
import org.junit.Test

/** 上新日历左上角标签：实测接口的 1002 是真人剧、1007 是漫剧，别再按旧文档改回去。 */
class CalendarCategoryTest {
    @Test
    fun `content 1002 is labeled 真人剧`() {
        assertEquals("真人剧", calendarCategory(1002))
    }

    @Test
    fun `content 1007 is labeled 漫剧`() {
        assertEquals("漫剧", calendarCategory(1007))
    }

    @Test
    fun `unknown content type has no label`() {
        assertEquals("", calendarCategory(0))
        assertEquals("", calendarCategory(1004))
    }
}
