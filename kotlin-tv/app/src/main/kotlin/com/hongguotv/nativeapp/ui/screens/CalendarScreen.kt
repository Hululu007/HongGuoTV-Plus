// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.text.font.FontWeight
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.hongguotv.core.CalendarDay
import com.hongguotv.core.CalendarItem
import com.hongguotv.nativeapp.ui.components.PosterCard
import com.hongguotv.nativeapp.ui.theme.Gold
import com.hongguotv.nativeapp.ui.theme.Paper
import com.hongguotv.nativeapp.ui.theme.Rouge
import com.hongguotv.nativeapp.ui.theme.d

/**
 * 上新日历的可复用部件：日期滚动容器 + 当日海报卡。
 *
 * 页面结构与排行榜一致——「新剧」页用单一滚动容器，子标签 header 固定在第一个 item，
 * 本文件只提供「日期条」与「当日海报卡」两种 item 内容，不再自带独立 LazyVerticalGrid。
 * 这样切子标签时 header 不重建、gridState 不重建，焦点稳定、不闪「整理页面」。
 */

/** 日期滚动容器一次显示的天数（视窗宽度），选中日居中。 */
internal const val WINDOW_DAYS = 5

/** 中文星期，dayOfWeek.value 为 1(周一)..7(周日)，正好对应下标。 */
private val WEEK_NAMES = arrayOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")

/**
 * 日期条的稳定状态：官方日期序列 + 本地选中索引。
 *
 * 提升为 remember 状态而非在 content 内重算——切子标签时本 composable 仍在组合树，
 * 日期选择保留；左右键连按即时滑动视窗，不等 VM 回写。
 */
internal data class DateStripState(
    val windowDays: List<LocalDate>,
    val centerIndex: Int,
    val windowStart: Int,
    val canGoPrev: Boolean,
    val canGoNext: Boolean,
    val onSelectIndex: (Int) -> Unit,
)

@Composable
internal fun rememberDateStripState(
    days: List<CalendarDay>,
    selectedDate: String,
    onSelectDate: (String) -> Unit,
): DateStripState {
    // 真实内容来自官方 JS 下发的 calendar_schema.date_list（days）。官方固定下发 15 天连续日期，
    // 左右键让 5 天视窗在这条序列上滑动，选中日居中；官方下发多少天就能滚多少天，不自己臆造。
    // 首屏未到达时用一个以今天为中心的 5 天占位，数据到达即替换。
    val allDates = remember(days) {
        val official = days.mapNotNull { day ->
            try { LocalDate.parse(day.date, DateTimeFormatter.BASIC_ISO_DATE) }
            catch (_: Exception) { null }
        }.distinct().sorted()
        if (official.isNotEmpty()) {
            official
        } else {
            val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
            (-WINDOW_DAYS / 2..WINDOW_DAYS / 2).map { today.plusDays(it.toLong()) }
        }
    }
    val windowSize = WINDOW_DAYS.coerceAtMost(allDates.size)
    val vmIndex = remember(selectedDate, allDates) {
        allDates.indexOfFirst { it.format(DateTimeFormatter.BASIC_ISO_DATE) == selectedDate }
    }
    // 本地即时选中索引：遥控器左右连按时立即滑动视窗和高亮，不等 VM 回写 + 重组。
    val localIndex = remember(allDates) {
        mutableIntStateOf(if (vmIndex >= 0) vmIndex else allDates.size / 2)
    }
    // 外部改动选中日（首次加载、其它入口切日期）时同步本地索引。连按时 VM 回写的
    // 日期与本地一致，不会把本地索引往回拽。
    LaunchedEffect(selectedDate) {
        if (vmIndex >= 0 && vmIndex != localIndex.intValue) localIndex.intValue = vmIndex
    }
    val centerIndex = localIndex.intValue
    val windowStart = (centerIndex - windowSize / 2).coerceIn(0, allDates.size - windowSize)
    val windowDays = allDates.subList(windowStart, windowStart + windowSize)
    val selectIndex: (Int) -> Unit = { abs ->
        if (abs in allDates.indices) {
            localIndex.intValue = abs
            val stamp = allDates[abs].format(DateTimeFormatter.BASIC_ISO_DATE)
            if (stamp != selectedDate) onSelectDate(stamp)
        }
    }
    // 能否继续翻以「选中日是否到序列首尾」为准，而不是视窗是否贴边——视窗为让选中日居中
    // 会提前贴边（前后各留 2 天），据视窗判断会翻不到首尾、今天靠右时无法继续右滚。
    return DateStripState(
        windowDays = windowDays,
        centerIndex = centerIndex,
        windowStart = windowStart,
        canGoPrev = centerIndex > 0,
        canGoNext = centerIndex < allDates.size - 1,
        onSelectIndex = selectIndex,
    )
}

/**
 * 日期滚动容器：长日期序列的一个 5 天视窗，选中日（序列 centerIndex）居中。
 * 整个容器是一个焦点节点，左右键/箭头把视窗沿序列滑动 ±1 天；内部元素不可聚焦。
 * 选中格放大并带呼吸光晕，两端若有更多日期则做渐隐暗示可继续滚。
 * [windowStart] 是视窗首格在长序列中的下标，点击某格即跳到那个绝对位置。
 */
@Composable
internal fun DateScroller(
    days: List<LocalDate>,
    centerIndex: Int,
    windowStart: Int,
    canGoPrev: Boolean,
    canGoNext: Boolean,
    onSelectIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()

    // 容器整体：聚焦时背景/描边渐变到金色，避免生硬跳变。
    val bg by animateColorAsState(
        if (focused) Color(0x16FFFFFF) else Color(0x09FFFFFF), tween(200), label = "date-bg",
    )
    val borderColor by animateColorAsState(
        if (focused) Gold.Core.copy(alpha = 0.85f) else Color(0x24FFFFFF), tween(200), label = "date-border",
    )

    Box(
        modifier
            .clip(RoundedCornerShape(d(22)))
            .background(bg)
            .border(d(if (focused) 1.8f else 1f), borderColor, RoundedCornerShape(d(22)))
            .focusable(interactionSource = interaction)
            .onKeyEvent { event ->
                // 遥控器一次按手会产生 KeyDown + KeyUp 两个事件；只认 KeyDown，
                // 否则按一次滑动两格（用户实测「按一次滚几下」）。左右键始终消费，
                // 避免事件继续传给外层网格。
                if (event.nativeKeyEvent.action != android.view.KeyEvent.ACTION_DOWN) {
                    return@onKeyEvent event.key == Key.DirectionLeft || event.key == Key.DirectionRight
                }
                when (event.key) {
                    Key.DirectionLeft -> { if (canGoPrev) onSelectIndex(centerIndex - 1); true }
                    Key.DirectionRight -> { if (canGoNext) onSelectIndex(centerIndex + 1); true }
                    else -> false
                }
            }
            .padding(horizontal = d(12), vertical = d(14)),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SolidTriangle(pointLeft = true, enabled = canGoPrev) { onSelectIndex(centerIndex - 1) }
            Spacer(Modifier.width(d(8)))
            days.forEachIndexed { index, date ->
                val absIndex = windowStart + index
                DateCell(
                    date = date,
                    selected = absIndex == centerIndex,
                    // 两端还有更多日期时渐隐，暗示可继续左右滚。
                    dimmed = (index == 0 && canGoPrev) || (index == days.lastIndex && canGoNext),
                    onClick = { onSelectIndex(absIndex) },
                )
            }
            Spacer(Modifier.width(d(8)))
            SolidTriangle(pointLeft = false, enabled = canGoNext) { onSelectIndex(centerIndex + 1) }
        }
    }
}

/** 单个日期格：上行 MM-dd（如 12-08），下行中文星期（如 星期二）。选中格放大 + 呼吸光晕。 */
@Composable
private fun DateCell(
    date: LocalDate,
    selected: Boolean,
    dimmed: Boolean,
    onClick: () -> Unit,
) {
    val monthDay = "%02d-%02d".format(date.monthValue, date.dayOfMonth)
    val week = WEEK_NAMES.getOrNull(date.dayOfWeek.value - 1).orEmpty()

    // 选中格弹性放大；两端渐隐暗示可继续滚。
    val scale by animateFloatAsState(
        if (selected) 1.06f else 1f, tween(220, easing = FastOutSlowInEasing), label = "date-cell-scale",
    )
    val dimAlpha by animateFloatAsState(if (dimmed) 0.42f else 1f, tween(220), label = "date-dim")
    // 选中格的金色呼吸光晕：alpha 在 0.25~0.7 之间往复。
    val infinite = rememberInfiniteTransition(label = "date-glow")
    val glowAlpha by infinite.animateFloat(
        initialValue = 0.25f, targetValue = 0.7f,
        animationSpec = infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "date-glow-alpha",
    )
    val bg by animateColorAsState(if (selected) Rouge.Deep else Color(0x14FFFFFF), tween(200), label = "date-cell-bg")
    val border by animateColorAsState(if (selected) Gold.Core else Color.Transparent, tween(200), label = "date-cell-border")

    Column(
        Modifier
            .width(d(76))
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = dimAlpha }
            .shadow(
                elevation = if (selected) d(14) else d(0),
                shape = RoundedCornerShape(d(14)),
                clip = false,
                ambientColor = Gold.Core.copy(alpha = if (selected) glowAlpha else 0f),
                spotColor = Gold.Core.copy(alpha = if (selected) glowAlpha else 0f),
            )
            .clip(RoundedCornerShape(d(14)))
            .background(bg)
            .border(d(1.2f), border, RoundedCornerShape(d(14)))
            .focusProperties { canFocus = false }
            .clickable(onClick = onClick)
            .padding(vertical = d(12), horizontal = d(4)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            monthDay,
            style = MaterialTheme.typography.titleMedium,
            color = if (selected) Paper.Pure else Paper.Secondary,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
        Spacer(Modifier.height(d(4)))
        Text(
            week,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) Paper.Pure else Paper.Tertiary,
        )
    }
}

/** 实心三角箭头，用 Canvas 画填充三角形；到头时渐隐。 */
@Composable
private fun SolidTriangle(
    pointLeft: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val alpha by animateFloatAsState(if (enabled) 1f else 0.25f, tween(200), label = "date-arrow")
    Box(
        Modifier
            .size(d(30), d(56))
            .graphicsLayer { this.alpha = alpha }
            .clip(RoundedCornerShape(d(10)))
            .background(Color(0x18FFFFFF))
            .focusProperties { canFocus = false }
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(d(14), d(22))) {
            val path = Path().apply {
                if (pointLeft) {
                    moveTo(size.width, 0f)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height / 2f)
                } else {
                    moveTo(0f, 0f)
                    lineTo(0f, size.height)
                    lineTo(size.width, size.height / 2f)
                }
                close()
            }
            drawPath(path, Gold.Core)
        }
    }
}

@Composable
internal fun CalendarPoster(
    item: CalendarItem,
    onOpen: () -> Unit,
    onReserveRequest: () -> Unit,
    showReserve: Boolean,
) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        PosterCard(
            series = item.series,
            // 已上线直接进详情；未上线（无论是否已预约）都弹确认框，再决定预约/取消。
            onClick = if (item.online) onOpen else onReserveRequest,
            fillWidth = true,
            subtitle = when {
                item.subscribed -> "已预约"
                item.online -> "已上线 · 点击观看"
                showReserve -> "待上线 · 点击预约"
                else -> item.note.ifBlank { "即将上线" }
            },
        )
        if (showReserve) {
            Spacer(Modifier.height(d(6)))
            Text(
                if (item.subscribed) "已预约" else "＋ 预约",
                style = MaterialTheme.typography.labelMedium,
                color = if (item.subscribed) Paper.Secondary else Gold.Core,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(d(999)))
                    .background(if (item.subscribed) Color(0x12FFFFFF) else Color(0x22FFB300))
                    .border(d(1f), if (item.subscribed) Color.Transparent else Color(0x80FFB300), RoundedCornerShape(d(999)))
                    .clickable { onReserveRequest() }
                    .padding(horizontal = d(18), vertical = d(5)),
            )
        }
    }
}
