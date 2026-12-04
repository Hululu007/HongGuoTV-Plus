// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.player

/**
 * 调试模式（播放信息第 4 档）在屏幕上展示的播放诊断快照。
 * 由 [PlayerSession] 在心跳里生成，界面只读；一组一组地铺在视频左侧，带半透明背景。
 */
/** 值的语义色：0 普通 1 健康(玉绿) 2 提醒(琥珀) 3 异常(胭脂红) 4 强调(鎏金)。 */
data class DebugRow(val label: String, val value: String, val tone: Int = 0)

/** column=0 左列，column=1 右列；面板据此分两栏铺开。 */
data class DebugSection(val title: String, val rows: List<DebugRow>, val column: Int = 0)

data class PlaybackDebugInfo(
    val sections: List<DebugSection> = emptyList(),
    val updatedAt: String = "",
    /** 播放进度单独抽出，在面板顶部整行展示，不再挤在多列里被省略号截断。 */
    val progressText: String = "",
    /** 0f..1f 播放比例；<0 表示时长未知，不画进度条。 */
    val progressRatio: Float = -1f,
)
