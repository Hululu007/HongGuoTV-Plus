// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hongguotv.nativeapp.ui.data.ApiStatusState
import com.hongguotv.nativeapp.ui.data.tint
import com.hongguotv.nativeapp.ui.theme.Gold
import com.hongguotv.nativeapp.ui.theme.d

/**
 * 品牌标记：四叶接口状态灯。
 *
 * 四片光叶朝向同一圆心，顺时针分别对应首页、搜索、播放、剧场。
 * 正常时是青玉绿，异常胭脂红，检测中鎏金，未检测暖金——未检测不用灰色，
 * 否则冷启动第一眼会像「坏了」。中心保留一颗鎏金核，让它同时是品牌 logo。
 * 检测中或聚焦（选中）时叶片缓慢旋转，其余时间固定在 45°；辉光与中心核持续明暗呼吸，聚焦时外环点亮。
 */
@Composable
fun ApiStatusBrandMark(
    state: ApiStatusState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp? = null,
) {
    val side = size ?: d(46)
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val animation = rememberInfiniteTransition(label = "api-brand")
    val spin by animation.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(5200, easing = LinearEasing), RepeatMode.Restart),
        label = "api-brand-spin",
    )
    // 呼吸幅度放大到 0.5~1，让平时（叶片不转时）的灯也有明显的明暗起伏。
    val breath by animation.animateFloat(
        initialValue = 0.50f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "api-brand-breath",
    )
    val accent = state.overall.tint()

    Box(
        modifier
            .size(side)
            .clip(CircleShape)
            .semantics { contentDescription = "接口状态 · ${state.summary}" }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(side)) {
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val radius = this.size.minDimension / 2f

            // 状态色辉光：平时随呼吸明显明暗起伏（发光感），聚焦时整体更亮。
            val glowAlpha = if (focused) 0.30f + 0.22f * breath else 0.10f + 0.26f * breath
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accent.copy(alpha = glowAlpha),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = radius * (0.92f + 0.16f * breath),
                ),
                radius = radius * (0.92f + 0.16f * breath),
                center = center,
            )
            drawCircle(
                color = if (focused) Gold.Bright.copy(alpha = 0.82f) else accent.copy(alpha = 0.20f),
                radius = radius - 1.dp.toPx(),
                center = center,
                style = Stroke(width = if (focused) 1.5.dp.toPx() else 0.9.dp.toPx()),
            )
            drawCircle(
                color = Color(0x12FFFFFF),
                radius = radius * 0.70f,
                center = center,
                style = Stroke(width = 0.7.dp.toPx()),
            )

            val rotation = if (state.running || focused) spin else 45f
            val leafBase = radius * 0.18f
            val leafTip = radius * 0.74f
            val halfWidth = radius * 0.235f
            repeat(4) { leaf ->
                val probe = state.probes.getOrNull(leaf)
                val color = probe?.status?.tint() ?: Gold.Deep
                rotate(degrees = rotation + leaf * 90f, pivot = center) {
                    val path = Path().apply {
                        moveTo(center.x, center.y - leafBase)
                        cubicTo(
                            center.x + halfWidth, center.y - leafBase - radius * 0.10f,
                            center.x + halfWidth * 0.66f, center.y - leafTip + radius * 0.08f,
                            center.x, center.y - leafTip,
                        )
                        cubicTo(
                            center.x - halfWidth * 0.66f, center.y - leafTip + radius * 0.08f,
                            center.x - halfWidth, center.y - leafBase - radius * 0.10f,
                            center.x, center.y - leafBase,
                        )
                        close()
                    }
                    drawPath(
                        path,
                        brush = Brush.linearGradient(
                            colors = listOf(color.copy(alpha = 0.95f), color.copy(alpha = 0.26f)),
                            start = Offset(center.x, center.y - leafBase),
                            end = Offset(center.x, center.y - leafTip),
                        ),
                    )
                    drawPath(path, color = color.copy(alpha = 0.42f), style = Stroke(width = 0.7.dp.toPx()))
                }
            }

            // 中心鎏金核：品牌识别点，也是「四叶朝向同一圆心」的视觉锚，随呼吸一起明灭。
            drawCircle(Gold.Deep.copy(alpha = 0.22f + 0.20f * breath), radius = radius * 0.20f, center = center)
            drawCircle(Color(0x2EFFFFFF), radius = radius * 0.13f, center = center)
            drawCircle(Gold.Core.copy(alpha = 0.62f + 0.36f * breath), radius = radius * 0.105f, center = center)
            drawCircle(Color.White.copy(alpha = 0.55f + 0.40f * breath), radius = radius * 0.035f, center = center)
        }
    }
}
