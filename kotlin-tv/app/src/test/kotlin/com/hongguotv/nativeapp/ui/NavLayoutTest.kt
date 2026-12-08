// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui

import com.hongguotv.nativeapp.ui.nav.NavLayout
import org.junit.Assert.assertEquals
import org.junit.Test

/** 顶栏顺序迁移：新增内置页要对老用户可见，且不能打乱用户自定义顺序。 */
class NavLayoutTest {

    @Test
    fun `默认顺序含新剧且紧跟排行榜`() {
        val order = NavLayout.DEFAULT_ORDER
        assertEquals(order.indexOf("NEW_DRAMA"), order.indexOf("RANK") + 1)
    }

    @Test
    fun `老顺序缺新剧时补到排行榜后`() {
        val old = listOf("HOME", "THEATER", "RANK", "LIBRARY", "SETTINGS")
        val normalized = NavLayout.normalizeOrder(old)
        assertEquals(listOf("HOME", "THEATER", "RANK", "NEW_DRAMA", "LIBRARY", "SETTINGS"), normalized)
    }

    @Test
    fun `含快捷方式的用户顺序只插入缺失项`() {
        // 真实老用户顺序含全部旧内置页、只缺新增的 NEW_DRAMA；快捷方式夹在中间不能被打乱。
        val custom = listOf("HOME", "THEATER", "RANK", "shortcut:1", "LIBRARY", "SETTINGS")
        val normalized = NavLayout.normalizeOrder(custom)
        assertEquals(listOf("HOME", "THEATER", "RANK", "NEW_DRAMA", "shortcut:1", "LIBRARY", "SETTINGS"), normalized)
    }

    @Test
    fun `已含全部内置页时原样返回`() {
        val full = NavLayout.DEFAULT_ORDER + "shortcut:2"
        assertEquals(full, NavLayout.normalizeOrder(full))
    }
}
