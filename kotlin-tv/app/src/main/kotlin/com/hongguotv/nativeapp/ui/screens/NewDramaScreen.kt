// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import com.hongguotv.core.CalendarItem
import com.hongguotv.core.NewSeriesGender
import com.hongguotv.core.Series
import com.hongguotv.core.UpcomingItem
import com.hongguotv.nativeapp.ui.components.EmptyState
import com.hongguotv.nativeapp.ui.components.ErrorState
import com.hongguotv.nativeapp.ui.components.LoadingState
import com.hongguotv.nativeapp.ui.components.PosterCard
import com.hongguotv.nativeapp.ui.components.SectionHeader
import com.hongguotv.nativeapp.ui.components.SelectChip
import com.hongguotv.nativeapp.ui.data.AppState
import com.hongguotv.nativeapp.ui.theme.Gold
import com.hongguotv.nativeapp.ui.theme.Paper
import com.hongguotv.nativeapp.ui.theme.Rouge
import com.hongguotv.nativeapp.ui.theme.d

/** 触底续页的提前量：距列表尾部还有这么多项时就发起下一批，滑到底时数据已就位。 */
internal const val PRELOAD_AHEAD = 8

/**
 * 「新剧」页：两个子标签——新剧推荐（按性别筛）+ 上新日历（按剧种筛）。
 *
 * 新剧推荐走官方上新 cell（firstonlinetime_new），性别用 cell_gender 传到上游；
 * 上新日历复用 [CalendarScreen]，剧种筛选在日历内部做本地过滤。
 *
 * 遥控器：左右切子标签 / 筛选签，向下进剧网格；剧卡确定键进详情。
 */
@Composable
fun NewDramaScreen(
    state: AppState,
    entryFocus: FocusRequester? = null,
    upFocus: FocusRequester? = null,
    onSubTab: (Int) -> Unit,
    onGender: (String) -> Unit,
    onDetail: (Series) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    // 日历子标签所需回调
    onSelectDate: (String) -> Unit,
    onOpenCalendarItem: (CalendarItem) -> Unit,
    onReserve: (CalendarItem) -> Unit,
    onLoadMoreCalendar: () -> Unit,
    onGoLogin: () -> Unit,
    onCalendarContentType: (String) -> Unit,
    // 新剧预约（发现）所需回调
    onSelectUpcoming: (String, String) -> Unit,
    onLoadUpcoming: () -> Unit,
    onLoadMoreUpcoming: () -> Unit,
    onOpenUpcomingItem: (UpcomingItem) -> Unit,
    onReserveUpcoming: (UpcomingItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val subTab = state.newDrama.subTab
    val tabFoci = remember { listOf(FocusRequester(), FocusRequester(), FocusRequester()) }
    Column(modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF0E1016))) {
        // 一级子标签：新剧推荐 / 新剧预约 / 上新日历
        Row(
            Modifier
                .fillMaxWidth()
                // 顶部让出和剧场/排行榜一致的导航栏高度（它们用 grid 的 top=d(96)），
                // 否则一级标签会直接顶到 TopBar 下方与之重叠。
                .padding(start = d(32), end = d(32), top = d(96), bottom = d(16)),
            horizontalArrangement = Arrangement.spacedBy(d(14)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf("新剧推荐", "新剧预约", "上新日历").forEachIndexed { index, label ->
                SelectChip(
                    text = label,
                    selected = subTab == index,
                    onClick = { onSubTab(index) },
                    accent = Rouge.Core,
                    focusRequester = if (index == 0) (entryFocus ?: tabFoci[0]) else tabFoci[index],
                    upFocus = upFocus,
                )
            }
        }
        Box(Modifier.fillMaxSize().weight(1f)) {
            when (subTab) {
                0 -> NewSeriesContent(
                    state = state,
                    onGender = onGender,
                    onDetail = onDetail,
                    onLoadMore = onLoadMore,
                    onRetry = onRetry,
                    upFocus = upFocus,
                )
                1 -> UpcomingContent(
                    state = state,
                    onSelect = onSelectUpcoming,
                    onLoad = onLoadUpcoming,
                    onLoadMore = onLoadMoreUpcoming,
                    onOpenItem = onOpenUpcomingItem,
                    onReserve = onReserveUpcoming,
                    onGoLogin = onGoLogin,
                    upFocus = upFocus,
                )
                else -> CalendarScreen(
                    state = state.calendar,
                    onSelectDate = onSelectDate,
                    onOpenSeries = onOpenCalendarItem,
                    onReserve = onReserve,
                    onLoadMore = onLoadMoreCalendar,
                    onGoLogin = onGoLogin,
                    onContentType = onCalendarContentType,
                )
            }
        }
    }
}

@Composable
private fun NewSeriesContent(
    state: AppState,
    onGender: (String) -> Unit,
    onDetail: (Series) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    upFocus: FocusRequester?,
) {
    val s = state.newDrama
    val activeGender = NewSeriesGender.of(s.genderLabel)
    val genderFoci = remember { NewSeriesGender.entries.associateWith { FocusRequester() } }
    // 无限滚动：监听布局里「可见末项是否接近列表末尾」，只要接近就补一页。
    // 不用「index == size - N」的单点判断——每页返回不足 N 部时触发点会落到屏幕外、
    // 那个 item 永远不会被组合，LaunchedEffect 不执行，表现就是刷一点就再也不加载。
    // 重复触发由 ViewModel 的 loading/loadingMore/hasMore 守卫拦掉。
    val gridState = rememberLazyGridState()
    LaunchedEffect(gridState, s.hasMore, s.items.size, s.genderLabel) {
        if (!s.hasMore) return@LaunchedEffect
        snapshotFlow {
            val info = gridState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: return@snapshotFlow false
            s.items.isNotEmpty() && last >= info.totalItemsCount - PRELOAD_AHEAD
        }.collect { nearEnd -> if (nearEnd) onLoadMore() }
    }
    Box(modifier = Modifier.fillMaxSize()) {
        when {
            s.loading && s.items.isEmpty() -> LoadingState(label = "正在整理新剧")
            s.error != null && s.items.isEmpty() -> ErrorState(s.error, onRetry)
            else -> LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = d(168)),
                modifier = Modifier.fillMaxSize().focusGroup(),
                contentPadding = PaddingValues(start = d(32), end = d(32), top = d(6), bottom = d(48)),
                horizontalArrangement = Arrangement.spacedBy(d(18)),
                verticalArrangement = Arrangement.spacedBy(d(20)),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        Row(horizontalArrangement = Arrangement.spacedBy(d(10))) {
                            NewSeriesGender.entries.forEach { gender ->
                                SelectChip(
                                    text = gender.label,
                                    selected = gender == activeGender,
                                    onClick = { onGender(gender.label) },
                                    accent = Gold.Core,
                                    focusRequester = genderFoci[gender],
                                    upFocus = upFocus,
                                )
                            }
                        }
                        Spacer(Modifier.height(d(14)))
                        Text(
                            "最近上架的新剧 · 按受众挑选",
                            style = MaterialTheme.typography.bodySmall,
                            color = Paper.Tertiary,
                        )
                        Spacer(Modifier.height(d(8)))
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SectionHeader(title = "新剧推荐")
                }
                itemsIndexed(s.items, key = { _, item -> item.id }) { _, item ->
                    PosterCard(series = item, onClick = { onDetail(item) }, width = d(168))
                }
            }
        }
    }
}

/**
 * 新剧预约（发现）：三组筛选（体裁/受众/排序）由官方面板动态下发，
 * 剧卡带期待值与预计上线，待上线剧可一键预约。空 id 的「全部」选项高亮默认态。
 */
@Composable
private fun UpcomingContent(
    state: AppState,
    onSelect: (String, String) -> Unit,
    onLoad: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenItem: (UpcomingItem) -> Unit,
    onReserve: (UpcomingItem) -> Unit,
    onGoLogin: () -> Unit,
    upFocus: FocusRequester?,
) {
    val u = state.upcoming
    // 每行一个锚点 requester，只挂在该行第一个选项上（一 requester 一节点，避免行内多个 chip 共用）。
    val rowFoci = remember(u.rows.map { it.key }) {
        u.rows.associate { row -> row.key to FocusRequester() }
    }
    // 面板就绪、筛选已定但列表还没拉过时，主动拉首屏。缺这段会导致首次进入预约页永远「共 0 部」，
    // 只有点了筛选（selectUpcoming→loadUpcoming）才会出数据。
    // 只以「登录态 / 面板就绪 / 筛选组合」为 key，绝不能把 items/loading 放进 key——
    // 否则服务端返回空列表时会陷入「空→加载→仍空→再加载」的死循环。
    // VM 侧有 loading 守卫，切筛选时 selectUpcoming 已发起的加载会挡掉这里的重复调用。
    LaunchedEffect(u.signedIn, u.rows.isEmpty(), u.selected) {
        if (u.signedIn && u.rows.isNotEmpty()) onLoad()
    }
    // 无限滚动：同新剧推荐，用 snapshotFlow 监听可见末项，避免每页不足 PRELOAD_AHEAD 时卡死。
    val gridState = rememberLazyGridState()
    LaunchedEffect(gridState, u.hasMore, u.items.size) {
        if (!u.hasMore) return@LaunchedEffect
        snapshotFlow {
            val info = gridState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: return@snapshotFlow false
            u.items.isNotEmpty() && last >= info.totalItemsCount - PRELOAD_AHEAD
        }.collect { nearEnd -> if (nearEnd) onLoadMore() }
    }
    Box(modifier = Modifier.fillMaxSize()) {
        when {
            !u.signedIn -> ErrorState("预约发现需要登录，请先在账号页登录", onGoLogin)
            u.loading && u.items.isEmpty() -> LoadingState(label = "正在整理新剧预约")
            u.error != null && u.items.isEmpty() -> ErrorState(u.error, onLoad)
            u.rows.isEmpty() && u.items.isEmpty() -> LoadingState(label = "正在读取筛选面板")
            else -> LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = d(168)),
                modifier = Modifier.fillMaxSize().focusGroup(),
                contentPadding = PaddingValues(start = d(32), end = d(32), top = d(6), bottom = d(48)),
                horizontalArrangement = Arrangement.spacedBy(d(18)),
                verticalArrangement = Arrangement.spacedBy(d(20)),
            ) {
                // 三组动态筛选；每组首行 + 选项签，空 id = 全部（默认高亮）。
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        u.rows.forEach { row ->
                            val chosen = u.selected[row.key].orEmpty()
                            Text(
                                row.label,
                                style = MaterialTheme.typography.bodySmall,
                                color = Paper.Tertiary,
                                modifier = Modifier.padding(bottom = d(6)),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(d(10))) {
                                row.options.forEachIndexed { optIndex, opt ->
                                    SelectChip(
                                        text = opt.label,
                                        selected = if (opt.id.isBlank()) chosen.isBlank() else chosen == opt.id,
                                        onClick = { onSelect(row.key, opt.id) },
                                        accent = Gold.Core,
                                        // 只给该行第一个选项挂锚点 requester；其余选项靠同组焦点导航即可。
                                        focusRequester = if (optIndex == 0) rowFoci[row.key] else null,
                                        upFocus = upFocus,
                                    )
                                }
                            }
                            Spacer(Modifier.height(d(10)))
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SectionHeader(title = "新剧预约")
                }
                itemsIndexed(u.items, key = { _, item -> item.show.series.id }) { _, item ->
                    val show = item.show
                    val canReserve = !show.online && show.reservationId.isNotBlank()
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        PosterCard(
                            series = show.series,
                            onClick = { if (canReserve && !show.subscribed) onReserve(item) else onOpenItem(item) },
                            width = d(168),
                            subtitle = when {
                                show.subscribed -> "已预约"
                                show.online -> "已上线 · 点击观看"
                                item.anticipation.isNotBlank() -> item.anticipation
                                item.expectedRelease.isNotBlank() -> item.expectedRelease
                                else -> "即将上线"
                            },
                        )
                        if (item.expectedRelease.isNotBlank()) {
                            Text(
                                item.expectedRelease,
                                style = MaterialTheme.typography.labelSmall,
                                color = Paper.Tertiary,
                                modifier = Modifier.padding(top = d(4)),
                            )
                        }
                    }
                }
            }
        }
    }
}
