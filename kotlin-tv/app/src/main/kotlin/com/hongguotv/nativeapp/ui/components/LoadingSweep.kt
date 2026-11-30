// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.hongguotv.nativeapp.ui.theme.Rouge
import com.hongguotv.nativeapp.ui.theme.d

/**
 * 标签切换时的加载提示：一条细槽里扫过一段渐变光带。
 *
 * 用无限动画而不是静态百分比——静态条看着「永远差一截」，像卡住了；
 * 匀速扫动的光带一眼就能看出「还活着、在干活」。周期结束时光带两端都是
 * 全透明，Restart 回起点不会出现接缝。
 *
 * 只放在「旧列表还在、新数据没回来」的窗口：首屏空态由 LoadingState 负责，
 * 加载更多由列表尾部的占位负责，三者互不重叠。
 */
@Composable
fun LoadingSweep(
    modifier: Modifier = Modifier,
    accent: Color = Rouge.Bright,
    durationMs: Int = 1800,
    label: String = "loading-sweep",
) {
    val transition = rememberInfiniteTransition(label = label)
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMs, easing = LinearEasing), RepeatMode.Restart),
        label = "$label-progress",
    )
    Canvas(modifier.fillMaxWidth().height(d(3))) {
        // 轨道底色
        drawRect(color = Color(0x14FFFFFF))
        // 光带：两端透明，中段渐亮，扫到边界自然淡出。
        val band = size.width * 0.32f
        val x = -band + (size.width + band) * progress
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color.Transparent,
                    accent.copy(alpha = 0.35f),
                    accent,
                    accent.copy(alpha = 0.35f),
                    Color.Transparent,
                ),
                startX = x,
                endX = x + band,
            ),
            topLeft = Offset(x, 0f),
            size = Size(band, size.height),
        )
    }
}
