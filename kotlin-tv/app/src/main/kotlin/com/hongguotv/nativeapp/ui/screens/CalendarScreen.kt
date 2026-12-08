// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.hongguotv.core.CalendarContentType
import com.hongguotv.core.CalendarDay
import com.hongguotv.core.CalendarItem
import com.hongguotv.nativeapp.ui.components.EmptyState
import com.hongguotv.nativeapp.ui.components.LoadingState
import com.hongguotv.nativeapp.ui.components.PosterCard
import com.hongguotv.nativeapp.ui.components.SelectChip
import com.hongguotv.nativeapp.ui.components.SectionHeader
import com.hongguotv.nativeapp.ui.theme.d
import com.hongguotv.nativeapp.ui.data.CalendarState
import com.hongguotv.nativeapp.ui.theme.Gold
import com.hongguotv.nativeapp.ui.theme.Paper
import com.hongguotv.nativeapp.ui.theme.Rouge

/**
 * 上新日历：横向日期条 + 当日剧列表。待上线的剧在海报下方显示「预约」按钮，
 * 已上线的显示「已上线 · 点击观看」。需要登录；未登录时给出明确引导而不是空白。
 *
 * 遥控器：左右切日期，向下进当日剧网格；剧卡聚焦后按确定进入详情，待上线剧按确定发起预约。
 */
@Composable
fun CalendarScreen(
    state: CalendarState,
    onSelectDate: (String) -> Unit,
    onOpenSeries: (CalendarItem) -> Unit,
    onReserve: (CalendarItem) -> Unit,
    onLoadMore: () -> Unit,
    onGoLogin: () -> Unit,
    /** 内容类型筛选（全部类型/真人剧/漫剧）。 */
    onContentType: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // 首次进入拉一次默认日期；state.selectedDate 为空说明还没加载过。
    LaunchedEffect(Unit) {
        if (state.selectedDate.isBlank()) onSelectDate("")
    }

    Box(modifier.fillMaxSize().background(Color(0xFF0E1016))) {
        when {
            !state.signedIn && !state.loading -> {
                EmptyState(
                    title = "登录后查看上新日历",
                    subtitle = "手机端预约的作品也会同步到这里，待上线剧可直接预约。",
                    modifier = Modifier.align(Alignment.Center),
                    action = {
                        Text(
                            "去登录",
                            style = MaterialTheme.typography.labelLarge,
                            color = Paper.Pure,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(d(999)))
                                .background(Rouge.Deep)
                                .clickable { onGoLogin() }
                                .padding(horizontal = d(28), vertical = d(12)),
                        )
                    },
                )
            }
            state.error != null && state.items.isEmpty() -> {
                EmptyState(
                    title = "日历加载失败",
                    subtitle = state.error.orEmpty().ifBlank { "请稍后重试" },
                    modifier = Modifier.align(Alignment.Center),
                    action = {
                        Text(
                            "重试",
                            style = MaterialTheme.typography.labelLarge,
                            color = Paper.Pure,
                            modifier = Modifier
                                .clip(RoundedCornerShape(d(999)))
                                .background(Rouge.Deep)
                                .clickable { onSelectDate(state.selectedDate) }
                                .padding(horizontal = d(28), vertical = d(12)),
                        )
                    },
                )
            }
            else -> CalendarContent(
                state = state,
                onSelectDate = onSelectDate,
                onOpenSeries = onOpenSeries,
                onReserve = onReserve,
                onLoadMore = onLoadMore,
                onContentType = onContentType,
            )
        }
    }
}

@Composable
private fun CalendarContent(
    state: CalendarState,
    onSelectDate: (String) -> Unit,
    onOpenSeries: (CalendarItem) -> Unit,
    onReserve: (CalendarItem) -> Unit,
    onLoadMore: () -> Unit,
    onContentType: (String) -> Unit,
) {
    val dayFoci = remember(state.days) { state.days.associate { it.date to FocusRequester() } }
    val firstDayFocus = state.days.firstOrNull()?.let { dayFoci[it.date] }
    val activeType = CalendarContentType.of(state.contentTypeLabel)
    val visibleItems = remember(state.items, state.contentTypeLabel) {
        state.items.filter { activeType.matches(it.contentType) }
    }
    // 无限滚动：监听可见末项是否接近末尾。旧写法用「index == size - N」单点判断，
    // 每页返回不足 N 部（或本地过滤后变少）时触发点落到屏幕外，永不触发，刷一点就停。
    val gridState = rememberLazyGridState()
    LaunchedEffect(gridState, state.hasMore, visibleItems.size) {
        if (!state.hasMore) return@LaunchedEffect
        snapshotFlow {
            val info = gridState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: return@snapshotFlow false
            visibleItems.isNotEmpty() && last >= info.totalItemsCount - PRELOAD_AHEAD
        }.collect { nearEnd -> if (nearEnd) onLoadMore() }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = d(32), vertical = d(24))) {
        // 标题
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CalendarMonth, contentDescription = null, tint = Gold.Core, modifier = Modifier.size(d(30)))
            Spacer(Modifier.width(d(12)))
            Text("上新日历", style = MaterialTheme.typography.headlineSmall, color = Paper.Pure, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(d(16)))
            Text("手机端预约同步 · 待上线可直接预约", style = MaterialTheme.typography.bodyMedium, color = Paper.Secondary)
        }
        Spacer(Modifier.height(d(14)))

        // 内容类型筛选：全部类型 / 真人剧 / 漫剧（本地过滤已拉到的日历剧，不重新联网）。
        Row(horizontalArrangement = Arrangement.spacedBy(d(10))) {
            CalendarContentType.entries.forEach { type ->
                SelectChip(
                    text = type.label,
                    selected = type == activeType,
                    onClick = { onContentType(type.label) },
                    accent = Gold.Core,
                )
            }
        }
        Spacer(Modifier.height(d(14)))

        // 日期条：横向可选；选中的高亮。空时给个「今天」占位，避免整个条目消失。
        if (state.days.isNotEmpty()) {
            LazyRow(
                Modifier.focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(d(12)),
                contentPadding = PaddingValues(vertical = d(4)),
            ) {
                items(state.days, key = { it.date }) { day ->
                    DayChip(
                        day = day,
                        selected = day.date == state.selectedDate,
                        focusRequester = dayFoci[day.date],
                        downFocus = firstDayFocus,
                        onClick = { if (day.date != state.selectedDate) onSelectDate(day.date) },
                    )
                }
            }
            Spacer(Modifier.height(d(20)))
        }

        when {
            state.loading && state.items.isEmpty() -> {
                LoadingState(label = "正在加载上新日历")
            }
            visibleItems.isEmpty() -> {
                EmptyState(
                    title = if (state.items.isEmpty()) "这天暂无上新" else "这一天没有${activeType.label}",
                    subtitle = if (state.items.isEmpty()) "换个日期看看，或稍后再来" else "换个类型或日期看看",
                )
            }
            else -> {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(minSize = d(168)),
                    modifier = Modifier.fillMaxSize().focusGroup(),
                    verticalArrangement = Arrangement.spacedBy(d(20)),
                    horizontalArrangement = Arrangement.spacedBy(d(18)),
                    contentPadding = PaddingValues(bottom = d(48)),
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        SectionHeader(title = "当日上新")
                    }
                    itemsIndexed(visibleItems, key = { _, item -> item.series.id }) { _, item ->
                        CalendarPoster(
                            item = item,
                            onOpen = { onOpenSeries(item) },
                            onReserve = { onReserve(item) },
                            showReserve = item.reservationId.isNotBlank() && !item.online,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DayChip(
    day: CalendarDay,
    selected: Boolean,
    focusRequester: FocusRequester?,
    downFocus: FocusRequester?,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val label = day.label.ifBlank { day.date }
    Box(
        Modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clip(RoundedCornerShape(d(14)))
            .background(
                when {
                    selected -> Rouge.Deep
                    focused -> Color(0x2EFFFFFF)
                    else -> Color(0x12FFFFFF)
                },
            )
            .border(
                d(1.4f),
                if (focused) Rouge.Bright else Color.Transparent,
                RoundedCornerShape(d(14)),
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = d(20), vertical = d(10)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected || focused) Paper.Pure else Paper.Secondary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun CalendarPoster(
    item: CalendarItem,
    onOpen: () -> Unit,
    onReserve: () -> Unit,
    showReserve: Boolean,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        PosterCard(
            series = item.series,
            onClick = if (item.online) onOpen else onReserve,
            width = d(168),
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
                    .clickable { onReserve() }
                    .padding(horizontal = d(18), vertical = d(5)),
            )
        }
    }
}
