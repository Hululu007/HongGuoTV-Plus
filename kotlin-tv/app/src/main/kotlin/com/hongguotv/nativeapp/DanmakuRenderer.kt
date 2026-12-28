// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import com.hongguotv.core.CommentFocusItem
import com.hongguotv.core.DanmakuLoader

/** 播放会话使用的弹幕渲染器契约，共享数据源、时钟与偏好。 */
interface DanmakuRenderer {
    fun applyPrefs(opacityPct: Int, font: Int, speed: Int, rows: Int)
    fun setColorMode(mode: Int)
    fun setMergeRepeat(enabled: Boolean)
    /**
     * 下发合并规则偏好。焦点弹幕永远带 ×N，[showN] 只控制滚动弹幕的 ×N；
     * [windowSec] 为合并/焦点共用的统计时间窗，[threshold] 为焦点触发条数，
     * [holdSteps] 为焦点定格总时长（单位 0.5 秒）。
     */
    fun setMergeRules(showN: Boolean, focus: Boolean, windowSec: Int, threshold: Int, holdSteps: Int) {}
    /**
     * 下发焦点外观偏好。[scaleIdx] 字号倍数档（联动普通字号），[slotsIdx] 同屏数量档，
     * [posIdx] 位置样式档（四面环绕/上方横排/左右两侧/随机铺满），
     * [fontColorMode] 字体色模式，[bgMode] 背景配色（0 推荐 / 1..32 指定 / 33 随机），
     * [bgAlphaIdx] 背景透明度档（作用于胶囊底色，不影响文字）。
     */
    fun setFocusAppearance(scaleIdx: Int, slotsIdx: Int, fontColorMode: Int, bgMode: Int, bgAlphaIdx: Int = 3, posIdx: Int = 0) {}
    fun setBlockedFilter(filter: (String) -> Boolean)
    /** 注入当前集普通评论（正文 + 点赞数，已按点赞降序）作为评论焦点来源；空列表表示本集不弹。 */
    fun submitCommentFocus(items: List<CommentFocusItem>) {}
    /** 剧集评论是否参与互动补位。彩蛋档恒不参与，与本开关无关。 */
    fun setCommentFocus(enabled: Boolean) {}
    fun bind(
        loader: DanmakuLoader,
        position: () -> Long,
        needMore: (Long) -> Unit = {},
        playing: Boolean = true,
        playingProvider: () -> Boolean = { playing },
    )
    fun setPlaybackActive(active: Boolean)
    fun seekTo(positionMs: Long)
    fun unbind()

    /** 页面级驱动开关：仅进出播放页调用，与集级 bind/unbind 解耦。 */
    fun activate(active: Boolean) {}

    /**
     * 局域网实时弹幕：以墙钟时间独立叠加播放，不进入官方弹幕调度与缓冲。
     * [position] 落点区域 0=随机/1=上部/2=中部/3=下部（区域内随机选行）；
     * [repeat] 自定义 ×N（热度值），是否升格为焦点弹幕由本端全局焦点设置判定。
     * 字号与颜色由本端播放页当前设置决定，不由报文指定。
     */
    fun showRemote(
        text: String,
        color: Int? = null,
        position: Int = 0,
        repeat: Int = 1,
    ) {}

    /** 诊断快照，供心跳日志确认弹幕状态。 */
    fun diagnostics(): String = "n/a"

    /**
     * 近期因轨道挤满排不下而被丢弃的官方弹幕（文本、原始时间点、热度倍数），
     * 供局域网心跳上报手机端「互动弹幕一键生成」优先选用电视端真实没排进去的弹幕。
     */
    fun recentDroppedDanmaku(): List<com.hongguotv.core.LanModels.DroppedDanmaku> = emptyList()

    /**
     * 此刻正常显示的真实官方弹幕只读快照（文本、原始时间点、热度、是否焦点），
     * 供手机端「一键生成」作为本集真实候选；读取不得影响官方弹幕排轨与显示。
     */
    fun recentVisibleDanmaku(): List<com.hongguotv.core.LanModels.DroppedDanmaku> = emptyList()
}
