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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawRoundRect
import com.hongguotv.nativeapp.ui.theme.Gold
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

/**
 * Hero 按钮获焦时的金色流光边框：一圈常驻金框 + 一段沿框流动的高亮光带。
 *
 * 没有沿圆角矩形周长精确计算路径——那需要在四个圆角上做切线拼接，代码量大且易错。
 * 这里用线性渐变横向扫过「描边」来模拟绕框流动：光带经过时，上下两条边会被同时点亮，
 * 视觉上就是一段金光沿着按钮边框走。周期两端渐变全透明，Restart 回起点无接缝。
 *
 * 只做绘制、不参与焦点语义，叠在按钮 border 之上即可。
 *
 * @param progress 0f..1f 的循环相位，由调用方的无限动画驱动。
 * @param strokePx 描边宽度（px）。
 * @param cornerRadiusPx 圆角半径（px），胶囊按钮传高度的一半。
 */
fun DrawScope.drawFlowingGoldFrame(
    progress: Float,
    strokePx: Float,
    cornerRadiusPx: Float,
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    // 向内缩一个描边宽度：让整个描边（含描边外发光）都落在按钮 bounds 内，
    // 否则会被上层 .clip(shape) 裁掉一半，金框看着忽粗忽细。
    val inset = strokePx * 1.4f
    val bw = (w - inset * 2f).coerceAtLeast(1f)
    val bh = (h - inset * 2f).coerceAtLeast(1f)
    val topLeft = Offset(inset, inset)
    val radiusPx = (cornerRadiusPx - inset).coerceAtLeast(0f)
    val radius = CornerRadius(radiusPx, radiusPx)
    val box = Size(bw, bh)
    // 常驻金框：低饱和渐变，和 App 里其它金色元素（eyebrow / 评分徽标）同色系。
    drawRoundRect(
        brush = Brush.horizontalGradient(
            listOf(Gold.Deep, Gold.Core, Gold.Bright, Gold.Core, Gold.Deep),
        ),
        topLeft = topLeft,
        size = box,
        cornerRadius = radius,
        style = Stroke(width = strokePx),
    )
    // 流动高亮：光带宽度约为按钮宽的 40%，两端全透明，扫到边界自然淡出。
    val band = (bw * 0.4f).coerceAtLeast(1f)
    val x = -band + (bw + band) * progress
    drawRoundRect(
        brush = Brush.linearGradient(
            colors = listOf(
                Color.Transparent,
                Gold.Bright.copy(alpha = 0f),
                Gold.Bright,
                Gold.Bright.copy(alpha = 0f),
                Color.Transparent,
            ),
            startX = x,
            startY = 0f,
            endX = x + band,
            endY = bh,
        ),
        topLeft = topLeft,
        size = box,
        cornerRadius = radius,
        style = Stroke(width = strokePx * 1.6f),
    )
}
