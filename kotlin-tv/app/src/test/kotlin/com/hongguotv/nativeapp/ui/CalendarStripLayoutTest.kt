package com.hongguotv.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import com.hongguotv.nativeapp.ui.screens.DateScroller
import com.hongguotv.nativeapp.ui.theme.HongguoTheme
import com.hongguotv.nativeapp.ui.theme.Ink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * 日期滑轨的布局回归：选中格必须落在 5 格视窗的正中，且不能被推到视窗外。
 *
 * 这里用真实 Compose 布局取每格 bounds 来断言，而不是看代码——之前 `wrapContentWidth` 默认的
 * 居中对齐会把 15 天的整条带子塞进 404 视窗时悄悄左移 410dp，位移却按「内容左缘 = 0」算，
 * 两者叠加后选中格刚好落在视窗左侧外面，表现就是「选中日期的框不见了」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp-mdpi")
class CalendarStripLayoutTest {

    @get:Rule
    val compose = createAndroidComposeRule<PreviewActivity>()

    private val dates: List<LocalDate> =
        (0 until 15).map { LocalDate.of(2026, 12, 5).plusDays(it.toLong()) }

    private fun label(date: LocalDate) = "%02d-%02d".format(date.monthValue, date.dayOfMonth)

    @Composable
    private fun strip(center: Int) {
        HongguoTheme {
            Box(Modifier.fillMaxSize().background(Ink.Deep)) {
                DateScroller(
                    dates = dates,
                    centerIndex = center,
                    canGoPrev = center > 0,
                    canGoNext = center < dates.lastIndex,
                    onSelectIndex = {},
                    modifier = Modifier.width(504.dp),
                )
            }
        }
    }

    /** 视窗内可见的日期（按 x 排序）；被裁掉的格子 bounds 宽高为 0。 */
    private fun visibleDates(): List<Pair<LocalDate, androidx.compose.ui.geometry.Rect>> =
        dates.mapNotNull { date ->
            val node = compose.onAllNodesWithText(label(date)).fetchSemanticsNodes()
                .firstOrNull { it.boundsInRoot.width > 0f }
                ?: return@mapNotNull null
            date to node.boundsInRoot
        }.sortedBy { it.second.left }

    @Test
    fun selectedCellStaysAtWindowCenter() {
        compose.setContent { strip(center = 7) }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1500)
        compose.waitForIdle()

        val visible = visibleDates()
        assertEquals("视窗应只露出 5 格", 5, visible.size)
        assertEquals("选中日应为第 7 个（12-12）", dates[7], visible[2].first)

        val windowLeft = visible.first().second.left
        val windowRight = visible.last().second.right
        val selected = visible[2].second
        assertEquals(
            "选中格中心应等于视窗中心",
            (windowLeft + windowRight) / 2f,
            (selected.left + selected.right) / 2f,
            1f,
        )
    }

    @Test
    fun selectedCellVisibleAtBothEnds() {
        var center by mutableIntStateOf(0)
        compose.setContent { strip(center = center) }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1500)
        compose.waitForIdle()
        assertTrue(
            "到头的选中日也必须留在视窗内（center=0）",
            visibleDates().any { it.first == dates[0] },
        )

        compose.runOnUiThread { center = dates.lastIndex }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1500)
        compose.waitForIdle()
        assertTrue(
            "到头的选中日也必须留在视窗内（center=${dates.lastIndex}）",
            visibleDates().any { it.first == dates[dates.lastIndex] },
        )
    }
}
