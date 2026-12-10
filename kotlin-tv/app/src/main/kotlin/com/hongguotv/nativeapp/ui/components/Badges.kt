// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.components

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.hongguotv.core.ContentType
import com.hongguotv.core.DramaBadge
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.ui.theme.Gold
import com.hongguotv.nativeapp.ui.theme.Rouge
import com.hongguotv.nativeapp.ui.theme.d
import com.hongguotv.nativeapp.ui.theme.ui

/**
 * 官方下发的 hex 颜色转 Compose Color。
 * 兼容 `#RRGGBB` / `#AARRGGBB` / 无 `#` 前缀；非法值返回 null，由调用方兜底色。
 *
 * 原先 PlayScreen 与这一层各有一份实现，海报角标统一后合并到这里。
 */
fun parseBadgeColor(raw: String): Color? {
    val hex = raw.trim().removePrefix("#")
    if (hex.length != 6 && hex.length != 8) return null
    if (hex.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
    return runCatching {
        if (hex.length == 6) Color(0xFF000000L or hex.toLong(16)) else Color(hex.toLong(16))
    }.getOrNull()
}

/**
 * 官方运营角标（爆剧 / 新剧 / 热播），用接口下发的渐变底色与文字色渲染。
 *
 * 这个角标在海报卡**左上角**，与名次并排；右上角专留给「我和这部剧的关系」（已看完 / 已预约）。
 * 这样一块海报上「它是什么」和「我看得怎么样」分居两侧，不再互相挤占。
 *
 * @return 无角标数据时不渲染任何内容，调用方可以直接无条件调用。
 */
@Composable
fun OfficialBadge(
    badge: DramaBadge,
    modifier: Modifier = Modifier,
    maxChars: Int = 8,
    /**
     * 背景框顶部下移量。labelSmall 的 lineHeight=1.2×字号，中文字符在行盒里
     * 上方留白比下方大，看着字偏下。这里**只把背景框的上边缘往下收**，不动 padding
     * （所以字的位置和框底都不变），让字在框里视觉居中。0=和旧版完全一致。
     */
    topTrim: Dp = d(2),
) {
    if (!badge.isUsable) return
    val colors = badge.bgColors.mapNotNull(::parseBadgeColor)
    val fill: Brush = when {
        colors.size >= 2 -> Brush.horizontalGradient(colors)
        colors.size == 1 -> Brush.horizontalGradient(listOf(colors[0], colors[0]))
        else -> SolidColor(Rouge.Core)
    }
    val textColor = parseBadgeColor(badge.textColor) ?: Color.White
    // d()/toPx() 是 composable 的，预算成 px 再交给 draw lambda（lambda 内不是 composable 上下文）。
    val trimPx = with(LocalDensity.current) { topTrim.toPx() }
    val radiusPx = with(LocalDensity.current) { d(7).toPx() }
    Text(
        badge.text.take(maxChars),
        style = MaterialTheme.typography.labelSmall,
        color = textColor,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            // 背景改成自己画：顶部内缩 topTrim，左右和底部仍贴边。
            // padding 一字未动 → 字的位置、框底与旧版完全相同，只有框顶下降。
            .drawBehind {
                drawRoundRect(
                    brush = fill,
                    topLeft = Offset(0f, trimPx),
                    size = Size(size.width, size.height - trimPx),
                    cornerRadius = CornerRadius(radiusPx),
                )
            }
            .padding(horizontal = d(8), vertical = d(3)),
    )
}

/**
 * 题材 chip：金边墨底 + 鎏金字。
 *
 * 这套配色出自「新剧预约」那张海报，现在是全站题材标签的唯一实现——
 * 日历、新剧预约、剧场、追剧、账户、搜索都走这里，改一次全站跟着变。
 *
 * 为什么题材不用官方角标那套渐变：题材是**作品的属性**，长期不变，要的是稳定可辨识；
 * 运营角标是**临时标签**（爆剧/新剧），要的是抓眼。两者混用会让整面货架闪成一片。
 *
 * [compact] 收紧内边距与字号，只给「一张卡要并排两枚标签」的窄卡用（新剧页的分类 + 题材）。
 * 两枚标准尺寸的 chip 并排比一枚多占约 10dp，在 6 列卡上正好把题材挤成省略号。
 */
@Composable
fun GenreChip(text: String, modifier: Modifier = Modifier, compact: Boolean = false) {
    if (text.isBlank()) return
    Text(
        text,
        color = Gold.Bright,
        style = MaterialTheme.typography.labelSmall.copy(fontSize = if (compact) 10.sp else 11.sp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(RoundedCornerShape(d(7)))
            .background(Color(0xB30B0D12))
            .border(d(1), Gold.Core.copy(0.75f), RoundedCornerShape(d(7)))
            .padding(horizontal = if (compact) d(7) else d(9), vertical = if (compact) d(3) else d(4)),
    )
}

/**
 * tags 里有时第一个词是**内容分类**而不是题材（「漫剧 都市」「真人剧 逆袭」）。
 *
 * 首页/剧场顶部已经用 tab 分好了真人剧、漫剧、AI 剧，海报左上角再写一遍分类等于
 * 把同一句话说了两遍，还占掉了题材的位置。所以这一层直接跳过它们，取真正的题材。
 * 全站只有这一处清单，新增分类只改这里。
 */
private val CONTENT_WORDS = setOf(
    "真人剧", "真人短剧", "真人", "真人版",
    "漫剧", "漫画剧", "漫画", "动漫", "动画",
    "AI剧", "AI短剧", "AI生成", "AI",
    "短剧", "微短剧", "电视剧", "网剧", "剧集",
)

/**
 * 内容分类的说法：真人剧 / 漫剧 / AI剧。
 *
 * 用「真人剧」而不是 [ContentType.label] 的「短剧」：剧场顶部 tab、收藏分组、日历角标
 * 全站都写「真人剧」，「短剧」只剩枚举里那个词，海报上不该冒出第二种叫法。
 */
fun ContentType.posterCategoryLabel(): String = when (this) {
    ContentType.SHORT -> "真人剧"
    ContentType.COMIC -> "漫剧"
    ContentType.AI -> "AI剧"
}

/**
 * tags 里的剧种词 → 全站统一叫法。
 *
 * 首页热门、剧场这些列表接口在 `sub_title_list` 里同时下发两项：
 * `data_type=32` 是剧种（真人剧 / 漫剧 / AI剧），`data_type=3` 是题材。脚本把两项
 * 一起拼进 tags，于是一条 tags 常常长成「漫剧 · 都市 · 复仇」。
 *
 * 这枚剧种词是**接口明说的**，比 `contentType` 数字可靠：列表接口普遍不下发
 * content_type（恒为 0），按 0 → 真人剧 兜底，整屏漫剧都会挂上「真人剧」牌——
 * 用户看到的就是「左上角还是真人剧这种兜底」。
 */
private val TAG_CATEGORY_WORDS = mapOf(
    "真人剧" to "真人剧", "真人短剧" to "真人剧", "真人" to "真人剧",
    "短剧" to "真人剧", "微短剧" to "真人剧", "电视剧" to "真人剧",
    "漫剧" to "漫剧", "漫画剧" to "漫剧", "漫画" to "漫剧",
    "动漫" to "漫剧", "动画" to "漫剧", "二次元" to "漫剧",
    "AI剧" to "AI剧", "AI短剧" to "AI剧", "AI生成" to "AI剧",
)

/**
 * 从 tags 里读出接口明说的剧种；读不出来返回空串（表示「不知道」，调用方别猜）。
 *
 * 与 [genreLabel] 是一对：那个取题材，这个取分类。同一串 tags 里两项分开取，
 * 才不会把「漫剧」当题材、或把「都市」当分类。
 */
fun Series.categoryFromTags(): String =
    tags.split(Regex("[\\s/·・‧•,，、|]+"))
        .asSequence()
        .map { it.trim() }
        .firstNotNullOfOrNull { TAG_CATEGORY_WORDS[it] }
        .orEmpty()

/**
 * 海报上那枚题材 chip 的文本：取 tags 里第一个**像题材**的词。
 *
 * 官方 tags 是「都市 逆袭 甜宠」这种串，整串塞进 chip 会被截成半句话，只取第一个词正好是主类型。
 * 分隔符不统一（空格 / 斜杠 / 逗号 / 各种中点符号都出现过），所以先把它们统一换成空格再切，
 * 否则遇到没覆盖到的中点会切不开，整串 tags 原样显示在 chip 里。
 *
 * 但首词不一定是题材：有的数据源把「真人剧」这类分类塞在最前，有的干脆把热度串
 * （「红果热度值8965万」）混进 tags。这些都会被 [looksLikeGenre] 跳过——
 * 左上角是「这是什么类型的剧」，出现一串数字或一个分类名，题材位置就白丢了。
 * 一首都找不到时返回空串，调用方据此不画这枚 chip（宁缺勿错）。
 */
fun Series.genreLabel(): String =
    tags.split(Regex("[\\s/·・‧•,，、|]+"))
        .asSequence()
        .map { it.trim() }
        .filter { it.isNotBlank() && it !in CONTENT_WORDS }
        .firstOrNull { it.looksLikeGenre() }
        ?.take(8)
        .orEmpty()

/**
 * 一个词像不像题材：短、无数字、不是热度文案。
 *
 * 题材几乎没有超过 6 个字的（「都市」「逆袭」「甜宠」「古装」「重生」），
 * 也不会自带数字或「万」——命中的基本都是从别处串进来的热度/更新信息。
 */
private fun String.looksLikeGenre(): Boolean {
    if (length !in 2..6) return false
    if (any { it.isDigit() }) return false
    if (contains("热度") || contains("万") || contains("更新") || contains("全")) return false
    return true
}

/**
 * 热度文本：去掉「红果热度值」「热度值」这类前缀，只留「7368万」。
 *
 * 接口下发的原始串是「红果热度值7368万」，直接塞进海报上的小 chip 会被前缀吃掉一半宽度，
 * 真正想看的数字反而被挤掉。前缀对用户没有信息量——热度条本来就长在海报上，谁都知道那是热度。
 * 为空返回空串，调用方据此跳过整枚 chip。
 */
fun Series.heatLabel(): String {
    // 剧场、搜索、收藏这些列表接口大多不下发 heat 字段，但同一个数字会从两个地方漏出来：
    //   1. remark：「红果热度值8965万」；
    //   2. tags：官方 sub_title_list 里混着的推荐语，同样是「红果热度值8965万」。
    // 第 2 条正是「多少万」以前出现在左上角的原因——那时它被当成题材塞进了 chip。
    // 现在题材位把它过滤掉了（它确实不是题材），数字就该回到它该在的热度 chip 上，
    // 而不是跟着一起消失。剧场最早能看到的「8965万 · 共 80 集」就是这一行。
    val raw = heat.trim()
        .ifBlank { findHeat(badge) }
        .ifBlank { findHeat(tags) }
    if (raw.isBlank()) return ""
    val stripped = raw.removePrefix("红果").removePrefix("热度值").removePrefix("热度").trim()
    return (stripped.ifBlank { raw }).take(10)
}

/** 从一段自由文本里抠出热度数字（含单位）。两种语序都见过：「热度值8965万」「8965万热度」。 */
private fun findHeat(text: String): String {
    if (text.isBlank()) return ""
    HEAT_PATTERNS.forEach { pattern ->
        pattern.find(text)?.let { return it.value.trim() }
    }
    return ""
}

/** 热度句：「红果热度值8965万」「热度 1234.5万」「8965万热度」。只认带单位的数字，避免误伤集数。 */
private val HEAT_PATTERNS = listOf(
    Regex("""(?:红果)?热度值?\s*[0-9]+(?:\.[0-9]+)?\s*[万亿]"""),
    Regex("""[0-9]+(?:\.[0-9]+)?\s*[万亿]\s*热度"""),
)

/**
 * 热度 chip：红金渐变底 + 一道白光扫过。
 *
 * 配色与流光照搬「新剧预约」的预约人数标签——同一类东西（一个数字，越大越值得点），
 * 用同一套视觉语言，用户不用重新学一遍。
 *
 * [shimmer] 控制那道扫光：剧场一屏二十多部、每部都带热度值，二十多个无限动画同时空转
 * 在 TV 上会白掉帧。所以海报卡只在**聚焦时**让它扫，其余时候是静态红金渐变——
 * 信息一样读得到，代价降到零。
 */
@Composable
fun HeatChip(
    text: String,
    modifier: Modifier = Modifier,
    shimmer: Boolean = false,
    /** 同 [OfficialBadge.topTrim]：只把背景框顶部下移，字与框底不动。0=旧版。 */
    topTrim: Dp = d(2),
) {
    if (text.isBlank()) return
    if (shimmer) ShimmeringHeatChip(text, modifier, topTrim) else StaticHeatChip(text, modifier, topTrim)
}

@Composable
private fun StaticHeatChip(text: String, modifier: Modifier, topTrim: Dp) {
    val trimPx = with(LocalDensity.current) { topTrim.toPx() }
    val radiusPx = with(LocalDensity.current) { d(6).toPx() }
    Box(
        modifier
            .clip(RoundedCornerShape(d(6)))
            // 背景顶部内缩 topTrim，padding 不变 → 字与框底原位，只有框顶下降。
            .drawBehind {
                drawRoundRect(
                    brush = HeatBrush,
                    topLeft = Offset(0f, trimPx),
                    size = Size(size.width, size.height - trimPx),
                    cornerRadius = CornerRadius(radiusPx),
                )
            }
            .padding(horizontal = d(7), vertical = d(2)),
    ) {
        HeatText(text)
    }
}

@Composable
private fun ShimmeringHeatChip(text: String, modifier: Modifier, topTrim: Dp) {
    val uiScale = ui.scale
    val sweep = rememberShimmerSweep()
    val trimPx = with(LocalDensity.current) { topTrim.toPx() }
    val radiusPx = with(LocalDensity.current) { d(6).toPx() }
    Box(
        modifier
            .clip(RoundedCornerShape(d(6)))
            // 背景顶部内缩 topTrim，padding 不变 → 字与框底原位，只有框顶下降。
            .drawBehind {
                drawRoundRect(
                    brush = HeatBrush,
                    topLeft = Offset(0f, trimPx),
                    size = Size(size.width, size.height - trimPx),
                    cornerRadius = CornerRadius(radiusPx),
                )
            }
            // 流光用 drawWithContent 画，不参与测量：早前用 fillMaxSize 子项做流光，
            // 会把 wrap-content 的标签撑满父宽，红金底铺满整张海报。
            // topLeft/size 把扫光限制在内缩后的框内，扫光不会漏到框顶上方的透明区。
            .drawWithContent {
                drawContent()
                val halfPx = 20f * uiScale * density
                val x = sweep * size.width
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, Color.White.copy(0.5f), Color.Transparent),
                        startX = x - halfPx,
                        endX = x + halfPx,
                    ),
                    topLeft = Offset(0f, trimPx),
                    size = Size(size.width, size.height - trimPx),
                )
            }
            .padding(horizontal = d(7), vertical = d(2)),
    ) {
        HeatText(text)
    }
}

@Composable
private fun HeatText(text: String) {
    Text(
        text,
        color = Color.White,
        // 9sp + 更紧的内距：追剧页是 8 列窄卡，热度 chip 与「共 N 集」并排时，
        // 原来的 10sp/8dp 内距会把整行顶出卡宽，chip 被裁掉一截，看着就是「挡住」。
        // 热度是第二顺位信息，宁可在窄卡上缩小，也不能压住剧名和集数。
        // 用 ui.sp(9) 而非写死 9.sp：字号随界面缩放一起放大，窄卡是同比例放大、不会撑破。
        style = MaterialTheme.typography.labelSmall.copy(fontSize = ui.sp(9f), fontWeight = FontWeight.Bold),
        maxLines = 1,
        // 必须显式省略：默认 Clip 会在 Row 的剩余宽度里把「8965万」裁成「896」，
        // 数字缺一位比缩小一号更难读。
        overflow = TextOverflow.Ellipsis,
        softWrap = false,
    )
}

/** 红金渐变：胭脂红 → 琥珀金，与新剧预约的预约人数标签同一套。 */
private val HeatBrush = Brush.horizontalGradient(listOf(Rouge.Core, Color(0xFFE8A860)))

/**
 * 扫光位置（-1.4 → 1.4）。只在真的要流光时才建动画时钟：
 * 网格里几十张卡，不流光的卡连这个 transition 都不存在。
 */
@Composable
internal fun rememberShimmerSweep(): Float {
    val infinite = rememberInfiniteTransition(label = "shimmer-sweep")
    val sweep by infinite.animateFloat(
        initialValue = -1.4f,
        targetValue = 1.4f,
        animationSpec = infiniteRepeatable(tween(2200)),
        label = "shimmer-sweep-x",
    )
    return sweep
}

/**
 * 从 remark 里抠出总集数：「全 80 集」「更新至第 12 集」「共 24 集」都能命中。
 *
 * 剧场、搜索、收藏这些列表接口只给封面和一句 remark，不下发 episodes 数组，
 * 于是 `Series.episodes.size` 恒为 0、「共 N 集」永远画不出来。而 remark 里恰恰
 * 常常写着集数——这是列表页唯一免费拿得到的集数来源，不用额外发详情请求。
 * 返回 0 表示没找到。
 */
fun Series.badgeEpisodeCount(): Int =
    Regex("(\\d{1,4})\\s*集").find(badge)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0

/**
 * 一句话是不是只在说集数（「全80集」「更新至第12集」「共 24 集」）。
 *
 * 这种文案不能在「共 N 集」旁边再占一行：说的是同一件事，一张卡上写两遍。
 * 海报第二行已经有固定的集数位，判据放在这里，组件与角标解析共用一套。
 */
internal fun String.isEpisodeOnlyText(): Boolean {
    val trimmed = trim()
    if (trimmed.isBlank() || Regex("(\\d{1,4})\\s*集").find(trimmed) == null) return false
    return Regex("^(全|更新至|已更新至|共|已更新)?\\s*\\d{1,4}\\s*集$").matches(trimmed)
}

/**
 * remark 整串只是在说集数（「全80集」「更新至第12集」）。
 *
 * 这种 badge 不该再占一枚 chip：集数已经固定显示在它右边（「共 80 集」），
 * 两句话说的是同一件事，并排就是一张卡上写了两遍。
 */
internal fun Series.badgeIsEpisodeOnly(): Boolean = badge.isEpisodeOnlyText()

/** 名次小胶囊「No.3」，跟在官方角标右侧。
 *
 * 与榜单页那张 16:9 大卡的分工：那页用 displayLarge 大字自己画名次（名次是主角），
 * 海报卡上的名次只是货架上的辅助信息，用小胶囊，避免和官方角标抢视觉重量。
 */
@Composable
fun RankChip(rank: Int, modifier: Modifier = Modifier) {
    val color = when (rank) {
        1 -> Gold.Bright
        2 -> Color(0xFF9FCFFF)
        else -> Color(0xFFF0A878)
    }
    Text(
        "No.$rank",
        style = MaterialTheme.typography.labelSmall,
        color = color,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(d(7)))
            .background(Color(0xD9090B10))
            .padding(horizontal = d(7), vertical = d(3)),
    )
}

/**
 * 季号：从剧名里提取「第一季 / 第二季 / 第3季 / 第12季」这类后缀。
 *
 * 剧场/榜单的列表接口只下发剧种一个词，「第几季」只写在剧名里（脚本那边的 tags
 * 常常也是空的）。旧版把整串副标题铺在剧名下方，季号自然可见；改成 chip 拆分后
 * 必须显式把它捞出来，否则一张卡上只剩热度、季号彻底消失。
 * 阿拉伯数字与中文数字都认，返回「第X季」原样，取不到返回空串。
 */
private val SEASON_IN_TITLE = Regex("""第[0-9一二三四五六七八九十百零两]+季""")

fun Series.seasonLabel(): String =
    SEASON_IN_TITLE.find(title)?.value.orEmpty()

/**
 * 海报上真正显示的剧名：有热度时把剧名里的「第X季」剥掉。
 *
 * 热播榜的剧名自带季号（「贴地武夫…第一季」「持械入宋：第十一季」），而同一部剧
 * 第二行又有热度 chip。季号角标虽然已做热度/季号二选一，但剧名原样显示会把季号
 * 又带回画面，结果「7129万热度」和「第一季」同时出现——用户要的是只留一个。
 * 有热度时热度是更硬的信息，剧名只留主标题；没热度时才保留剧名里的季号（此时
 * 它是这部剧唯一的季信息）。
 */
fun Series.displayTitle(keepSeason: Boolean): String =
    if (keepSeason) title else SEASON_IN_TITLE.replace(title, "").trim()
