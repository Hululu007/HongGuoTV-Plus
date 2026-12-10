// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.screens

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hongguotv.core.BackupProgress
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.ui.components.ErrorState
import com.hongguotv.nativeapp.ui.components.HeroBanner
import com.hongguotv.nativeapp.ui.components.LoadingState
import com.hongguotv.nativeapp.ui.components.PosterCard
import com.hongguotv.nativeapp.ui.components.ResumeCard
import com.hongguotv.nativeapp.ui.components.SectionHeader
import com.hongguotv.nativeapp.ui.components.TvButton
import com.hongguotv.nativeapp.ui.components.tryRequestFocus
import com.hongguotv.nativeapp.ui.components.ButtonTone
import com.hongguotv.nativeapp.ui.components.genreLabel
import com.hongguotv.nativeapp.ui.data.HomeState
import com.hongguotv.nativeapp.ui.data.Shelf
import com.hongguotv.nativeapp.ui.data.ShelfStyle
import com.hongguotv.nativeapp.ui.nav.CollectionKind
import com.hongguotv.nativeapp.ui.theme.Gold
import com.hongguotv.nativeapp.ui.theme.Paper
import com.hongguotv.nativeapp.ui.theme.Rouge
import com.hongguotv.nativeapp.ui.theme.d
import com.hongguotv.nativeapp.ui.theme.ui
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    posterColumns: Int = 0,
    state: HomeState,
    favoriteIds: Set<String>,
    progressById: Map<String, BackupProgress>,
    onPlay: (Series) -> Unit,
    onDetail: (Series) -> Unit,
    /** 「接着看」卡片：按上次进度直接起播，不经过详情页。 */
    onResume: (Series) -> Unit,
    onFavorite: (Series) -> Unit,
    onCollection: (CollectionKind) -> Unit,
    onRefresh: () -> Unit,
    onHeroIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
    entryFocus: FocusRequester? = null,
    /** 内容区最上行的「上」目标：本页导航项，避免几何搜索跑到别页/工具位。 */
    upFocus: FocusRequester? = null,
    /** 焦点回到顶栏时递增：把列表滚回顶部，让 hero 完整显示、顶栏按下可重新进 hero。 */
    returnToTopTick: Int = 0,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // 按确定从 Hero 浏览锚点跳到底部按钮时，临时让 bringIntoView 的滚动距离为 0：
    // 焦点照常移动，但容器不滚动，Hero 画面纹丝不动。其余时间委托给 Compose 默认 spec，
    // 片单之间的焦点浏览、回顶等滚动全部不受影响。
    val suppressHeroScroll = remember { mutableStateOf(false) }
    val ambientBringIntoViewSpec = LocalBringIntoViewSpec.current
    val heroBringIntoViewSpec = remember(ambientBringIntoViewSpec) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(
                offset: Float,
                size: Float,
                containerSize: Float,
            ): Float = if (suppressHeroScroll.value) 0f
            else ambientBringIntoViewSpec.calculateScrollDistance(offset, size, containerSize)
        }
    }
    val hero = state.hero
    // Hero 分成两个遥控器焦点层：浏览层负责左右切换海报，确定键进入按钮层。
    // 导航栏下移优先落在稳定的浏览焦点；海报为空时才回退到第一排内容。
    // 注意：这个锚点挂在 LazyColumn 的 item("hero") 上，滚到深处片单时会被回收 dispose。
    // 因此绝不能让下方片单的 focusProperties{up} 指回它——否则焦点引擎请求一个已解绑的
    // requester，抛 "FocusRequester is not initialized"（从深处海报快速上移必然闪退）。
    val heroBrowseFocus = remember(entryFocus) { entryFocus ?: FocusRequester() }
    // 只有第一排片单真实存在时才创建下移目标；没有片单时不能把一个未挂载的
    // FocusRequester 塞进 focusProperties，否则按下可能请求一个不存在的焦点节点。
    val firstShelfFocus = remember(state.visibleShelves.isNotEmpty()) {
        if (state.visibleShelves.isEmpty()) null else FocusRequester()
    }
    val playFocus = remember { FocusRequester() }
    val favoriteFocus = remember { FocusRequester() }
    val detailFocus = remember { FocusRequester() }
    var heroBrowseFocused by remember { mutableStateOf(false) }
    // 光标停在主视觉（播放/详情/收藏按钮）时暂停轮播：换图会重建 AnimatedContent 子树，
    // 正在聚焦的按钮被销毁，焦点就会掉到顶栏。
    var heroFocused by remember { mutableStateOf(false) }
    // 回顶滚动去重：快速向上移动焦点时，焦点反复进出 hero 组会连发多次 onFocusChanged，
    // 每次都 launch 一个 scrollToItem 会与焦点自动滚动（bringIntoView）打架导致闪退。
    // 先取消上一次未完成的回顶，只保留最后一次请求。
    var heroScrollJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // 焦点回到顶栏时把列表滚回顶部，让 hero 完整显示。
    // 复用 heroScrollJob 去重：与 hero 自身 onFocusChanged 的回顶共用，同一时刻只留一个滚动。
    // 只在确实偏离顶部时滚，避免每次回顶都无谓触发滚动。
    LaunchedEffect(returnToTopTick) {
        if (returnToTopTick > 0 &&
            (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0)
        ) {
            heroScrollJob?.cancel()
            heroScrollJob = launch { listState.scrollToItem(0) }
        }
    }
    // 主视觉自动轮播：7 秒换一张，用户从详情返回时仍停留在原来的位置。
    LaunchedEffect(hero.map { it.id }, heroFocused, state.heroIndex) {
        if (hero.size <= 1 || heroFocused) return@LaunchedEffect
        while (true) {
            delay(7000)
            onHeroIndex((hero.indexOfFirst { it.id == hero.getOrNull(state.heroIndex)?.id }.coerceAtLeast(0) + 1) % hero.size)
        }
    }

    CompositionLocalProvider(LocalBringIntoViewSpec provides heroBringIntoViewSpec) {
    Box(modifier.fillMaxSize()) {
        when {
            state.loading && state.shelves.isEmpty() -> LoadingState(label = "正在为你准备片单")
            state.error != null && state.shelves.isEmpty() -> ErrorState(
                state.error,
                onRefresh,
                focusRequester = entryFocus,
            )
            else -> LazyColumn(
                state = listState,
                // 数据刷新时把焦点还给同一分组的邻居，避免焦点被顶栏抢走。
                modifier = Modifier.fillMaxSize().focusGroup().focusRestorer(),
                verticalArrangement = Arrangement.spacedBy(d(34)),
                contentPadding = PaddingValues(bottom = d(56)),
            ) {
                item(key = "hero") {
                    val current = hero.getOrNull(state.heroIndex) ?: hero.firstOrNull()
                    if (current != null) {
                      val context = LocalContext.current
                      // 提前把下一张海报解到内存里：否则切换瞬间新图还没就绪，
                      // 画面会先退回深色占位再亮起来，看起来就是「抖一下」。
                      val density = LocalDensity.current
                      val heroWidthPx = with(density) {
                          LocalConfiguration.current.screenWidthDp.dp.roundToPx()
                      }
                      val heroHeightPx = with(density) { d(452).roundToPx() }
                      LaunchedEffect(current.id, hero.size) {
                          if (hero.size <= 1) return@LaunchedEffect
                          val at = hero.indexOfFirst { it.id == current.id }
                          val next = hero.getOrNull((at + 1) % hero.size) ?: return@LaunchedEffect
                          if (next.cover.isBlank()) return@LaunchedEffect
                          context.imageLoader.enqueue(
                              ImageRequest.Builder(context)
                                  .data(next.cover)
                                  // 尺寸与 hero 实际约束一致，显示时才能命中内存缓存。
                                  .size(heroWidthPx, heroHeightPx)
                                  .build(),
                          )
                      }
                      Box(
                          Modifier
                              .fillMaxWidth()
                              // 高度写死：切换海报时容器尺寸不变，LazyColumn 不会重排，画面就不会上下跳。
                              .height(d(452))
                              .onFocusChanged { focus ->
                                  heroFocused = focus.hasFocus
                                  // 焦点真正离开 Hero 焦点组（如下移进片单）时，才恢复默认
                                  // bringIntoView 滚动，让片单之间的焦点浏览照常滚动。
                                  // 组内转移（浏览锚点→按钮、按钮→按钮）不会触发 hasFocus=false，
                                  // 抑制状态因而持续覆盖整个 Hero 内导航，不再中途露边/滚动。
                                  if (!focus.hasFocus) suppressHeroScroll.value = false
                                  // 焦点从「接着看」回到主视觉时，列表往往还停在 hero 被顶出屏幕的位置，
                                  // 聚焦元素只保证自身可见，hero 顶部仍在屏外。这里主动把首项拉回顶部。
                                  if (
                                      focus.hasFocus &&
                                      (listState.firstVisibleItemIndex != 0 ||
                                          listState.firstVisibleItemScrollOffset != 0)
                                  ) {
                                      // Hero 高度可能超过当前可视区域。子按钮获焦时，
                                      // BringIntoView 会把按钮滚入屏幕，导致 Hero 顶部被推出去。
                                      // 无论列表停在后续 item，还是停在第 0 项的中途，都强制回到完整首屏。
                                      // 关键：快速移焦会连发本次回调，先取消上一次回顶协程，
                                      // 保证同一时刻只有一个 scrollToItem，不与焦点自动滚动互相拉扯。
                                      heroScrollJob?.cancel()
                                      heroScrollJob = scope.launch { listState.scrollToItem(0) }
                                  }
                              }
                              // 把浏览锚点与三个操作按钮作为同一焦点组观察，
                              // 确保组内任一子项获得焦点时都暂停自动轮播。
                              .focusGroup(),
                      ) {
                        // 缩放相位提到切换动画外面：新旧两张海报共用同一个缩放值，
                        // 交叉淡入时才不会一张在放大、另一张在缩小——那看着就是整幅画面在抖。
                        val heroZoom = rememberInfiniteTransition(label = "hero-zoom").animateFloat(
                            initialValue = 1f,
                            targetValue = 1.06f,
                            animationSpec = infiniteRepeatable(tween(18000), RepeatMode.Reverse),
                            label = "hero-zoom",
                        )
                        // 浏览层「按确定进入操作」提示的呼吸相位：缓慢明暗，比静态灰字更抓眼，
                        // 又不会像流光那样抢戏——焦点还没进按钮层，只需暗示「这里可以按确定」。
                        val hintPulse by rememberInfiniteTransition(label = "hero-hint").animateFloat(
                            initialValue = 0.5f,
                            targetValue = 1f,
                            animationSpec = infiniteRepeatable(tween(1300), RepeatMode.Reverse),
                            label = "hero-hint-pulse",
                        )
                        // 独立于 Crossfade 的稳定焦点锚点：切换海报不会销毁浏览焦点。
                        // 只有在浏览层时左右键才切海报；确定键进入播放/收藏/详情按钮层。
                        Box(
                            Modifier
                                .align(Alignment.TopStart)
                                // 导航栏按「下」会直接请求这个入口焦点。
                                // 锚点放在 Hero 底部会触发 LazyColumn 的 bring-into-view，
                                // 为了露出这 2dp 焦点节点，整块 452dp Hero 就被向上推走。
                                // 放在顶部，让系统以 Hero 顶边作为可见目标。
                                .padding(start = ui.gutter, top = d(2))
                                .width(d(2))
                                .height(d(2))
                                // 「下」不指定自定义目标：firstShelfFocus 挂在第一排片单首卡
                                // （LazyColumn 懒组合 item）。滚到深处或数据刷新间隙该卡未 attach 时，
                                // 焦点引擎按 down 会直接 requestFocus 这个未挂载的 requester，抛
                                // "FocusRequester is not initialized"——这条调用在 dispatchKeyEvent
                                // 同步链内部，tryRequestFocus 的 runCatching 挡不住。改由默认几何搜索
                                // 下移，只搜索当前已 attach 的节点，落点仍是第一排首卡。
                                .then(if (upFocus != null) Modifier.focusProperties { up = upFocus } else Modifier)
                                .focusRequester(heroBrowseFocus)
                                .onFocusChanged { heroBrowseFocused = it.isFocused }
                                .onPreviewKeyEvent { event ->
                                    if (event.type != KeyEventType.KeyDown) {
                                        false
                                    } else {
                                        val currentIndex = hero.indexOfFirst {
                                            it.id == hero.getOrNull(state.heroIndex)?.id
                                        }.coerceAtLeast(0)
                                        when (event.key) {
                                            Key.DirectionLeft -> {
                                                if (hero.size > 1) onHeroIndex((currentIndex - 1 + hero.size) % hero.size)
                                                true
                                            }
                                            Key.DirectionRight -> {
                                                if (hero.size > 1) onHeroIndex((currentIndex + 1) % hero.size)
                                                true
                                            }
                                            Key.DirectionDown -> {
                                                // 安全下移：第一排首卡挂在懒组合 item 上，可能未 attach。
                                                // 用 tryRequestFocus（内部 runCatching）请求，失败返回 false
                                                // 放行默认几何搜索；绝不让焦点引擎直接裸调这个 requester——
                                                // 那是 dispatchKeyEvent 同步链，抛出的 IllegalStateException
                                                // 无法被业务层捕获，正是本次闪退的根因。
                                                firstShelfFocus?.tryRequestFocus() == true
                                            }
                                            Key.Enter, Key.NumPadEnter, Key.DirectionCenter -> {
                                                // 焦点从顶部锚点落到 Hero 底部按钮，requestFocus 默认的
                                                // bringIntoView 会把按钮「带入视口」、连带把整块 Hero 向上推。
                                                // Hero 本就完整显示，这次滚动纯属多余。进入按钮层时开启
                                                // 抑制（见 suppressHeroScroll），让焦点移动但画面纹丝不动。
                                                // Crossfade 目标节点可能刚 attach；失败时等布局完成再重试。
                                                scope.launch {
                                                    suppressHeroScroll.value = true
                                                    repeat(12) {
                                                        if (playFocus.tryRequestFocus()) return@repeat
                                                        withFrameNanos { }
                                                    }
                                                    // 抑制状态保持到焦点真正离开 Hero 焦点组为止：
                                                    // 由外层 focusGroup 的 onFocusChanged 在失焦时清除。
                                                    // 这样按钮之间左右移动（立即播放→加入收藏→详情）
                                                    // 同样不触发 bringIntoView 滚动，Hero 画面始终不动。
                                                }
                                                true
                                            }
                                            else -> false
                                        }
                                    }
                                }
                                .focusable(),
                        )
                        Crossfade(
                            targetState = current,
                            modifier = Modifier.fillMaxSize(),
                            // 纯淡入淡出，不做水平位移：整块 452dp 海报横移比淡入更像「画面在抖」。
                            animationSpec = tween(480),
                            label = "hero",
                        ) { series ->
                            // Crossfade 过渡期间旧、新两张 Hero 会同时存在。
                            // 只允许目标海报的按钮参与焦点搜索，防止 requester 命中即将销毁的旧按钮。
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .focusProperties { canFocus = series.id == current.id },
                            ) {
                            val progress = progressById[series.id]
                            HeroBanner(
                                series = series,
                                eyebrow = "红果精选 · 正在热播",
                                meta = buildList {
                                    series.tags.split(" ", "/", "·").filter { it.isNotBlank() }.take(3).forEach { add(it) }
                                    if (series.badge.isNotBlank()) add(series.badge)
                                },
                                summary = series.description.ifBlank { "全网热播短剧，打开即看。" },
                                // 已看完的剧：不画进度（位置已归零），文案直接报状态，
                                // 否则首屏会出现「一条空进度条 + 看至第 24 集」的错位组合。
                                progressPercent = progress?.takeIf { !it.completed && it.position > 0L }?.let {
                                    if (it.duration > 0) (it.position.toFloat() / it.duration).coerceIn(0f, 1f) else null
                                },
                                // Hero 上不显示总集数：这一行只回答「从哪接着看」，
                                // 措辞与全站统一成「看至第 N 集」；整部剧看完则说「已看完 · 共 N 集」。
                                resumeLabel = progress?.let {
                                    if (com.hongguotv.core.WatchState.isSeriesFinished(it)) {
                                        com.hongguotv.core.ProgressText.finished(it.episodeCount)
                                    } else {
                                        com.hongguotv.core.ProgressText.position(it.episodeIndex, it.position, it.completed)
                                    }
                                },
                                onPlay = { onPlay(series) },
                                onDetail = { onDetail(series) },
                                onFavorite = { onFavorite(series) },
                                isFavorite = series.id in favoriteIds,
                                height = d(452),
                                imageScale = heroZoom,
                                // hero 自己有一次整幅淡入，图片再叠一层 260ms crossfade 会变成双重淡入，
                                // 切换瞬间先暗一下再亮起来，看着像闪。这里交给 Crossfade 统一处理。
                                imageCrossfadeMillis = 0,
                                // hero 按钮的「下」同样不指定 firstShelfFocus：它挂在可懒组合/
                                // 可回收的第一排片单首卡上，未 attach 时焦点引擎内部 requestFocus
                                // 会抛 "FocusRequester is not initialized"（见 hero 瞄点处注释）。
                                // 交给默认几何搜索，落点仍是第一排，且只搜索已 attach 的节点。
                                downFocus = null,
                                playFocus = playFocus,
                                favoriteFocus = favoriteFocus,
                                detailFocus = detailFocus,
                                upFocus = upFocus,
                                heroEmphasis = true,
                            )
                            }
                        }
                        // 轮播指示条：当前项用一条会「走完」的细线。
                        // 必须钉在 hero 底部——它原先没有 align，Box 默认左上，整条跑到画面顶端，
                        // 就是用户看到的「顶部若隐若现的红线」。
                        Row(
                            Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .padding(horizontal = ui.gutter)
                                .padding(bottom = d(28)),
                            horizontalArrangement = Arrangement.spacedBy(d(8)),
                        ) {
                            hero.forEachIndexed { index, item ->
                                val active = item.id == current.id
                                val barWidth by animateDpAsState(
                                    targetValue = if (active) d(40) else d(14),
                                    animationSpec = androidx.compose.animation.core.tween(320),
                                    label = "hero-bar",
                                )
                                Box(
                                    Modifier
                                        // 轮播指示条只是状态展示，不能参与遥控器焦点——
                                        // 否则从 hero 按钮按下会掉进这条 3dp 细线，看起来就是「下不去」。
                                        .focusProperties { canFocus = false }
                                        .width(barWidth)
                                        .height(d(3))
                                        .clip(RoundedCornerShape(99.dp))
                                        .background(if (active) Rouge.Bright else Color(0x33FFFFFF))
                                        .clickable { onHeroIndex(index) },
                                )
                            }
                        }
                        // 浏览层获焦：不再给整块 Hero 描大金框（太抢眼、盖过海报本身），
                        // 改为只把右下角操作提示框成胶囊，并随呼吸明暗。极简对仗：
                        // 「左右键 切换 · 确定键 进入」，不堆宾语、清爽不挡画面。
                        // 焦点进按钮层后锚点失焦、提示整条消失，反馈接力给按钮的流光框。
                        if (heroBrowseFocused) {
                            Row(
                                Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(end = ui.gutter, bottom = d(20))
                                    // 胶囊边框 + 微暗底，让提示在任何海报亮度下都读得清；
                                    // 边框与文字共用呼吸相位 hintPulse，一起明暗而非各自闪。
                                    .background(Color(0x990B0D12), RoundedCornerShape(99.dp))
                                    .border(
                                        d(1.5f),
                                        Gold.Core.copy(alpha = (0.35f + 0.5f * hintPulse).coerceIn(0f, 1f)),
                                        RoundedCornerShape(99.dp),
                                    )
                                    .padding(horizontal = d(16), vertical = d(9))
                                    .focusProperties { canFocus = false },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val pulse = hintPulse
                                Text(
                                    "左右键",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Gold.Bright.copy(alpha = pulse),
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Spacer(Modifier.width(d(4)))
                                Text(
                                    "切换",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Gold.Bright.copy(alpha = pulse),
                                    fontWeight = FontWeight.Medium,
                                )
                                Spacer(Modifier.width(d(12)))
                                Text(
                                    "·",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Gold.Core.copy(alpha = (0.35f + 0.4f * pulse).coerceIn(0f, 1f)),
                                )
                                Spacer(Modifier.width(d(12)))
                                Text(
                                    "确定键",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Gold.Bright.copy(alpha = pulse),
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Spacer(Modifier.width(d(4)))
                                Text(
                                    "进入",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Gold.Bright.copy(alpha = pulse),
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                      }
                    }
                }
                itemsIndexed(state.visibleShelves, key = { _, shelf -> shelf.key }) { index, shelf ->
                    ShelfBlock(
                        shelf = shelf,
                        posterColumns = posterColumns,
                        progressById = progressById,
                        onPlay = onPlay,
                        onDetail = onDetail,
                        onResume = onResume,
                        onCollection = onCollection,
                        firstFocus = if (index == 0) firstShelfFocus else null,
                        // 闪退修复：第一排的「上」绝不指向 hero 瞄点（heroBrowseFocus）。
                        // 它挂在 LazyColumn item("hero") 上，滚到深处片单时会被回收解绑；
                        // 从深处快速上移到第一排后，焦点引擎沿 up 请求这个已解绑的 requester
                        // 就抛 "FocusRequester is not initialized"。改用导航项锚点（常驻 attach），
                        // 从任意深度上移都安全。
                        upFocus = if (index == 0) upFocus else null,
                    )
                }
                item(key = "footer") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = d(10)),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier
                                .width(d(40))
                                .height(d(1))
                                .background(Color(0x1FFFFFFF)),
                        )
                        Spacer(Modifier.height(d(14)))
                        Text(
                            "红果 TV · 只为好剧",
                            style = MaterialTheme.typography.labelSmall,
                            color = Paper.Tertiary,
                        )
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun ShelfBlock(
    shelf: Shelf,
    posterColumns: Int,
    progressById: Map<String, BackupProgress>,
    onPlay: (Series) -> Unit,
    onDetail: (Series) -> Unit,
    onResume: (Series) -> Unit,
    onCollection: (CollectionKind) -> Unit,
    firstFocus: FocusRequester? = null,
    upFocus: FocusRequester? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(d(16))) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = ui.gutter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionHeader(
                title = shelf.title,
                subtitle = shelf.subtitle,
                modifier = Modifier.weight(1f),
            )
            if (shelf.collection != null) {
                TvButton(
                    "查看全部",
                    onClick = { onCollection(shelf.collection) },
                    tone = ButtonTone.Quiet,
                )
            }
        }
        if (shelf.style == ShelfStyle.RESUME) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = ui.gutter),
                horizontalArrangement = Arrangement.spacedBy(d(18)),
            ) {
                itemsIndexed(shelf.entries, key = { _, entry -> entry.series.id }) { index, entry ->
                    ResumeCard(
                        series = entry.series,
                        label = entry.label.orEmpty(),
                        progress = entry.progress,
                        onClick = { onResume(entry.series) },
                        focusRequester = if (index == 0) firstFocus else null,
                        upFocus = upFocus,
                    )
                }
            }
        } else {
            // 用父容器实测宽度等分，而不是 Configuration 的 screenWidthDp：
            // 后者是取整的整数 dp，与经过 scale 缩放的 gutter/gap 混算会有小数误差，
            // 表现为「本该铺满 5 张，第 6 张却露一条」。剧场页的 Grid 走的是实测宽度，
            // 这里对齐同一口径，任何屏幕都刚好铺满、不多露。
            BoxWithConstraints {
                val cardWidth = shelfCardWidth(posterColumns, maxWidth)
                LazyRow(
                    contentPadding = PaddingValues(horizontal = ui.gutter),
                    horizontalArrangement = Arrangement.spacedBy(d(16)),
                ) {
                    itemsIndexed(shelf.entries, key = { _, entry -> entry.series.id }) { index, entry ->
                        PosterCard(
                            series = entry.series,
                            onClick = { onDetail(entry.series) },
                            // 竖卡第三行用 posterLabel：剧名下方已有「共 N 集」，
                            // 再用带总集数的 label 会在一张卡上写两遍集数。
                            subtitle = entry.posterLabel,
                            genre = entry.series.genreLabel(),
                            episodeTotal = entry.series.episodes.size,
                            progress = entry.progress,
                            rank = entry.rank,
                            completed = entry.completed,
                            width = cardWidth,
                            focusRequester = if (index == 0) firstFocus else null,
                            upFocus = upFocus,
                        )
                    }
                }
            }
        }
    }
}

/** 按「每行几部」把父容器实测宽度等分铺满（与剧场页 GridCells.Fixed 同口径）。
 *  [availableWidth] 必须传 BoxWithConstraints 的 maxWidth 实测值，不能用 screenWidthDp
 *  （后者是取整整数，与缩放后的 gutter/gap 混算会漏出下一条海报）。
 *  自动（0）跟随屏幕：compact 屏 5 列、大屏 6 列；手动沿用所选 3~8 列。 */
@Composable
@androidx.compose.runtime.ReadOnlyComposable
private fun shelfCardWidth(columns: Int, availableWidth: androidx.compose.ui.unit.Dp): androidx.compose.ui.unit.Dp {
    val effective = if (columns in 3..8) columns else if (ui.compact) 5 else 6
    val gap = d(16)
    return (availableWidth - ui.gutter * 2 - gap * (effective - 1)) / effective
}
