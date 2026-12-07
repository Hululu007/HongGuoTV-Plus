// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * 启动播放 feed 候选的落盘快照。
 *
 * 不复用 [CatalogSnapshot]：首页快照走 Series.toJson/fromJson，不含 [Series.episodes]，
 * 而启动选剧层必须带分集 vid 才能零 detail 起播——用首页那套存下来会丢光分集，
 * 命中缓存的剧起播时 episodes 为空被跳过，等于白存。
 *
 * 这里序列化整部剧的元数据：id/title/cover/contentType/episodes，外加简介与标签，
 * 与首页缓存字段保持一致，缓存命中后卡片信息与实时拉取无差别（简介按首页口径截断
 * 到 1500 字，避免单条过长）。12 部含分集约几十 KB，远低于 200KB 上限。
 * 存的是纯数字 vid 索引，不是签名播放地址——真实 mp4 地址每次起播仍由脚本实时解析。
 */
object StartupFeedSnapshot {
    private const val MAX_AGE = 7 * 24 * 60 * 60 * 1000L
    private const val MAX_ITEMS = 30
    private const val MAX_EPISODES = 400
    private const val MAX_DESCRIPTION = 1500
    private const val MAX_LENGTH = 200_000

    fun encode(items: List<Series>, now: Long): String {
        val rows = JSONArray()
        items.take(MAX_ITEMS).forEach { s ->
            val eps = JSONArray()
            s.episodes.take(MAX_EPISODES).forEach(eps::put)
            rows.put(JSONObject()
                .put("id", s.id)
                .put("title", s.title)
                .put("cover", s.cover)
                .put("description", s.description.take(MAX_DESCRIPTION))
                .put("tags", s.tags)
                .put("contentType", s.contentType.storedValue)
                .put("episodes", eps)
                .put("rank", s.rank)
                .put("heat", s.heat.take(24))
                .put("badgeText", s.badgeInfo.text)
                .put("badgeTextColor", s.badgeInfo.textColor)
                .put("badgeBgColors", JSONArray(s.badgeInfo.bgColors)))
        }
        return JSONObject().put("savedAt", now).put("items", rows).toString()
    }

    /** 解出的每条都保证带分集且 id/title 合法，供启动层直接起播；任何异常返回空。 */
    fun decode(value: String, now: Long): List<Series> = runCatching {
        require(value.length <= MAX_LENGTH)
        val o = JSONObject(value)
        require(now - o.getLong("savedAt") in 0..MAX_AGE)
        val rows = o.getJSONArray("items")
        require(rows.length() in 1..MAX_ITEMS)
        val items = (0 until rows.length()).map { i ->
            val r = rows.getJSONObject(i)
            val eps = r.optJSONArray("episodes")
            val episodes = if (eps == null) emptyList() else
                (0 until eps.length()).mapNotNull { j -> eps.optString(j).takeIf { it.isNotBlank() } }
            val badgeColors = r.optJSONArray("badgeBgColors")
            Series(
                id = r.str("id"),
                title = r.str("title"),
                cover = r.str("cover"),
                description = r.str("description"),
                tags = r.str("tags"),
                contentType = ContentType.fromStored(r.optString("contentType")),
                episodes = episodes,
                rank = r.optInt("rank"),
                heat = r.str("heat"),
                badgeInfo = DramaBadge(
                    text = r.str("badgeText"),
                    textColor = r.str("badgeTextColor"),
                    bgColors = if (badgeColors == null) emptyList() else
                        (0 until badgeColors.length()).map { badgeColors.optString(it) }.filter { it.isNotBlank() },
                ),
            )
        }
        // 只留带分集的剧：没分集的缓存项无法起播，留着只会拖慢命中判断。
        items.filter { it.id.matches(Regex("[0-9]{1,30}")) && it.title.isNotBlank() && it.episodes.isNotEmpty() }
            .distinctBy { it.id }
    }.getOrDefault(emptyList())
}
