// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 电视、盒子、手机的屏幕密度差异很大：同一份 dp 在 960dp 宽的面板和 1920dp 宽的面板上
 * 观感完全不同。这里以 1280×720dp 为设计基准，按较短边等比缩放，
 * 让字号、圆角、留白在所有设备上保持同样的视觉比例。
 */
data class UiMetrics(val scale: Float, val compact: Boolean) {
    val gutter: Dp get() = (if (compact) 28.dp else 44.dp) * scale
    val railGap: Dp get() = 24.dp * scale
    val cardRadius: Dp get() = 14.dp * scale
    val heroRadius: Dp get() = 26.dp * scale

    fun dp(value: Float): Dp = (value * scale).dp
    fun dp(value: Int): Dp = (value * scale).dp
    fun sp(value: Float): TextUnit = (value * scale).sp
}

val LocalUiMetrics = compositionLocalOf { UiMetrics(1f, false) }

val ui: UiMetrics
    @Composable @ReadOnlyComposable get() = LocalUiMetrics.current

/** 设计稿数值 → 当前屏幕尺寸。 */
@Composable
@ReadOnlyComposable
fun d(value: Number): Dp = ui.dp(value.toFloat())

/**
 * 横滑货架的卡片宽度：按「每行几部」把父容器实测宽度等分铺满。
 *
 * 全站横滑货架（首页热播、剧场、账号页继续观看/收藏/预约）都走这一份算法，
 * 保证同一台设备上同一个「海报列数」设置下，卡宽处处一致。
 *
 * [availableWidth] 必须传 BoxWithConstraints 的 maxWidth 实测值，不能用
 * screenWidthDp（取整整数，与缩放后的 gutter/gap 混算会多露一条）。
 * 自动（0）跟随屏幕：compact 屏 5 列、大屏 6 列；手动沿用所选 3~8 列。
 */
@Composable
@ReadOnlyComposable
fun shelfCardWidth(columns: Int, availableWidth: Dp): Dp {
    val effective = if (columns in 3..8) columns else if (ui.compact) 5 else 6
    val gap = d(16)
    return (availableWidth - ui.gutter * 2 - gap * (effective - 1)) / effective
}
