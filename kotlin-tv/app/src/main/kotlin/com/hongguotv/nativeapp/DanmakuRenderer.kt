// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import com.hongguotv.core.DanmakuLoader

/** 播放会话使用的弹幕渲染器契约，共享数据源、时钟与偏好。 */
interface DanmakuRenderer {
    fun applyPrefs(opacityPct: Int, font: Int, speed: Int, rows: Int)
    fun setColorMode(mode: Int)
    fun setMergeRepeat(enabled: Boolean)
    fun setBlockedFilter(filter: (String) -> Boolean)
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

    /** 页面级驱动开关，对齐上游 foreground：仅进出播放页调用，与集级 bind/unbind 解耦。 */
    fun activate(active: Boolean) {}

    /** 诊断快照，供心跳日志确认弹幕状态。 */
    fun diagnostics(): String = "n/a"
}
