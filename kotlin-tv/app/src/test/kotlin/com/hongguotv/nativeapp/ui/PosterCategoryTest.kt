// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui

import com.hongguotv.core.ContentType
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.ui.components.categoryFromTags
import com.hongguotv.nativeapp.ui.components.displayTitle
import com.hongguotv.nativeapp.ui.components.genreLabel
import com.hongguotv.nativeapp.ui.components.heatLabel
import com.hongguotv.nativeapp.ui.components.seasonLabel
import com.hongguotv.nativeapp.ui.components.posterCategoryLabel
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 新剧页（新剧推荐 / 上新日历 / 新剧预约）左上角的**两枚**标签：分类 + 题材。
 *
 * 这三页没有「真人剧 / 漫剧」tab，分类必须由海报自己标；但两者是**两个维度**，
 * 分别画成独立的 chip，不拼成「真人剧 · 都市」那种合体字符串（读不出是两个维度，
 * 窄卡还会被截成「真人…」）。
 */
class PosterCategoryTest {

    @Test
    fun `分类按全站叫法，真人剧不是短剧`() {
        assertEquals("真人剧", ContentType.SHORT.posterCategoryLabel())
        assertEquals("漫剧", ContentType.COMIC.posterCategoryLabel())
        assertEquals("AI剧", ContentType.AI.posterCategoryLabel())
    }

    @Test
    fun `题材来自 tags，且跳过混在里面的分类词`() {
        val series = Series(id = "1", title = "漫剧测试", tags = "漫剧 · 都市 · 复仇", contentType = ContentType.COMIC)
        // tags 首词是分类，题材要跳到「都市」——否则两枚 chip 会写同一句话。
        assertEquals("都市", series.genreLabel())
        assertEquals("漫剧", series.contentType.posterCategoryLabel())
    }

    @Test
    fun `没有 tags 时只画分类`() {
        val series = Series(id = "2", title = "没标签的新剧", tags = "", contentType = ContentType.SHORT)
        assertEquals("", series.genreLabel())
        assertEquals("真人剧", series.contentType.posterCategoryLabel())
    }

    @Test
    fun `tags 里的剧种词才是接口明说的分类`() {
        // 列表接口把 sub_title_list 的 data_type=32（剧种）与 data_type=3（题材）拼进同一条 tags，
        // 分类要认这一枚，不能按 content_type 兜底——那条链路普遍是 0，一兜全是真人剧。
        assertEquals("漫剧", Series(id = "3", title = "a", tags = "漫剧 · 都市 · 复仇").categoryFromTags())
        assertEquals("真人剧", Series(id = "4", title = "b", tags = "真人剧 · 逆袭").categoryFromTags())
        assertEquals("AI剧", Series(id = "5", title = "c", tags = "AI剧 · 玄幻仙侠").categoryFromTags())
    }

    @Test
    fun `tags 里只有题材时不猜分类`() {
        // 认不出来就返回空串，让海报只画题材那枚。留白比挂一块错牌强。
        assertEquals("", Series(id = "6", title = "d", tags = "都市 · 逆袭 · 甜宠").categoryFromTags())
    }

    @Test
    fun `tags 里的热度串回到热度 chip，而不是题材`() {
        // 剧场的 tags 里混着官方推荐语（红果热度值8965万）。题材位必须跳过它，
        // 但数字不能跟着丢——剧场最早那行「8965万 · 共 80 集」就是从这串里来的。
        val series = Series(id = "8", title = "剧场热门", tags = "红果热度值8965万 · 都市")
        assertEquals("都市", series.genreLabel())
        assertEquals("8965万", series.heatLabel())
    }

    @Test
    fun `remark 里的热度也能抠出来`() {
        assertEquals("8965万", Series(id = "9", title = "a", badge = "红果热度值8965万").heatLabel())
        // 只有集数时不能误判成热度
        assertEquals("", Series(id = "10", title = "b", badge = "全 80 集").heatLabel())
    }

    @Test
    fun `季号从剧名里提取，中英文数字都认`() {
        assertEquals("第一季", Series(id = "1", title = "贴地武夫，谁教他练剑起飞的！第一季").seasonLabel())
        assertEquals("第三季", Series(id = "2", title = "废土黑作坊：从造一级弹开始第三季").seasonLabel())
        assertEquals("第12季", Series(id = "3", title = "某某第12季").seasonLabel())
        assertEquals("", Series(id = "4", title = "没有季号的剧").seasonLabel())
    }

    @Test
    fun `有热度时剧名剥掉季号，没热度时保留`() {
        // 热播榜剧名自带季号且带热度，不剥的话「7129万热度」和「第一季」会同框。
        val withSeason = Series(id = "1", title = "贴地武夫，谁教他练剑起飞的！第一季")
        assertEquals("贴地武夫，谁教他练剑起飞的！", withSeason.displayTitle(keepSeason = false))
        assertEquals("贴地武夫，谁教他练剑起飞的！第一季", withSeason.displayTitle(keepSeason = true))

        val arabic = Series(id = "2", title = "某某第12季")
        assertEquals("某某", arabic.displayTitle(keepSeason = false))

        // 没有季号时原样返回
        assertEquals("没有季号的剧", Series(id = "3", title = "没有季号的剧").displayTitle(keepSeason = false))
    }
}
