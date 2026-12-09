// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.components

import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hongguotv.core.RotationScope
import com.hongguotv.core.VideoRotation
import com.hongguotv.nativeapp.ui.idleAware
import com.hongguotv.nativeapp.ui.theme.Gold
import com.hongguotv.nativeapp.ui.theme.Ink
import com.hongguotv.nativeapp.ui.theme.Paper
import com.hongguotv.nativeapp.ui.theme.Rouge
import com.hongguotv.nativeapp.ui.theme.d

/** 统一的弹窗容器：深色玻璃卡片 + 顶部细金线，任何页面调用都保持同一气质。 */
@Composable
fun AppDialog(
    title: String,
    message: String? = null,
    confirmText: String = "确定",
    dismissText: String? = "取消",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    /**
     * 播控旋转角度（0/90/180/270）：播放页把播控整体转向画面时，弹窗是独立 Window，
     * 不接这个角度就会「主体竖着、弹窗横着」。卡片本身小且居中，绕自身中心转即可，
     * 不需要像全屏覆盖层那样对调尺寸。
     */
    rotation: Int = 0,
    content: (@Composable () -> Unit)? = null,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val confirmFocus = remember { FocusRequester() }
        Column(
            Modifier
                .then(
                    if (rotation != 0) Modifier.graphicsLayer { rotationZ = rotation.toFloat() } else Modifier
                )
                .widthIn(min = d(420), max = d(560))
                .clip(RoundedCornerShape(d(24)))
                // 无人观看：Dialog 是独立 Window，主窗口遮罩盖不到，跟着全局阶段压暗；
                // 变暗时第一下按键只点亮、不交给按钮，避免看清前误操作。
                .idleAware()
                .background(Brush.verticalGradient(listOf(Color(0xFF171B24), Color(0xFF0E1118))))
                .border(d(1f), Color(0x26FFFFFF), RoundedCornerShape(d(24)))
                .padding(d(30)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .width(d(46))
                    .height(d(3))
                    .clip(RoundedCornerShape(99.dp))
                    .background(Brush.horizontalGradient(listOf(Rouge.Bright, Gold.Core))),
            )
            Spacer(Modifier.height(d(20)))
            Text(title, style = MaterialTheme.typography.headlineSmall, color = Paper.Pure, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            if (!message.isNullOrBlank()) {
                Spacer(Modifier.height(d(12)))
                Text(
                    message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Paper.Secondary,
                    textAlign = TextAlign.Center,
                )
            }
            if (content != null) {
                Spacer(Modifier.height(d(18)))
                content()
            }
            Spacer(Modifier.height(d(26)))
            Row(horizontalArrangement = Arrangement.spacedBy(d(12)), verticalAlignment = Alignment.CenterVertically) {
                if (dismissText != null) {
                    TvButton(dismissText, onDismiss, tone = ButtonTone.Ghost)
                }
                TvButton(
                    confirmText,
                    onConfirm,
                    tone = ButtonTone.Primary,
                    focusRequester = confirmFocus,
                )
            }
        }
        LaunchedEffect(Unit) { runCatching { confirmFocus.requestFocus() } }
    }
}

data class Choice(val key: String, val label: String, val hint: String? = null)

/** 单选弹窗：清晰度、倍速、主题等设置共用。 */
@Composable
fun ChoiceDialog(
    title: String,
    choices: List<Choice>,
    selected: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    /** 播控旋转角度，含义同 [AppDialog.rotation]。 */
    rotation: Int = 0,
) {
    // 打开即把焦点落到当前选中项。原来这里是空的 LaunchedEffect，弹窗没有任何选项获焦，
    // 焦点高亮（选项条）要等用户按几次方向键、焦点偶然落到某项才出现，看起来像「卡了一下」。
    val initialFocus = remember { FocusRequester() }
    val selectedIndex = choices.indexOfFirst { it.key == selected }.coerceAtLeast(0)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .then(
                    if (rotation != 0) Modifier.graphicsLayer { rotationZ = rotation.toFloat() } else Modifier
                )
                .widthIn(min = d(360), max = d(460))
                .clip(RoundedCornerShape(d(24)))
                // 无人观看：独立 Window，跟主窗口一起压暗，并回报按键唤醒。
                .idleAware()
                .background(Brush.verticalGradient(listOf(Color(0xFF171B24), Color(0xFF0E1118))))
                .border(d(1f), Color(0x26FFFFFF), RoundedCornerShape(d(24)))
                .padding(d(26)),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = Paper.Pure, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(d(16)))
            Column(verticalArrangement = Arrangement.spacedBy(d(8))) {
                choices.forEachIndexed { index, choice ->
                    val active = choice.key == selected
                    ChoiceRow(choice, active, if (index == selectedIndex) initialFocus else null) {
                        onSelect(choice.key)
                    }
                }
            }
            Spacer(Modifier.height(d(12)))
            TextButtonRow("关闭", onDismiss)
        }
        LaunchedEffect(Unit) { initialFocus.tryRequestFocus() }
    }
}

/**
 * 画面旋转罗盘弹窗：四个角度按方位排布（0°上/90°右/180°下/270°左），中心显示当前角度。
 * 焦点与选中分离——方向键移动焦点（按方位跳、置灰跳过），OK 才写入设置且不关闭弹窗，
 * 可连续调整；范围栏左右键即时切换（横竖/360），下键回罗盘，0° 再按上到范围栏。
 * 用单一 focusable 节点自管理焦点槽位，避免 Compose 默认焦点系统在圆形布局上跑偏。
 */
// 罗盘专用暖橙红色板：对齐最初设计稿的 #ff5a5f 系，不改全局玫红主题。
private val RotPrimary = Color(0xFFFF5A5F)
private val RotWarm = Color(0xFFFF7A5C)
private val RotSoft = Color(0xFFFF8A7A)

@Composable
fun RotationDialog(
    scope: RotationScope,
    rotation: VideoRotation,
    onScope: (RotationScope) -> Unit,
    onRotation: (VideoRotation) -> Unit,
    onDismiss: () -> Unit,
) {
    var curScope by remember { mutableStateOf(scope) }
    // 横竖模式下历史若停在 90/180（范围外角度），打开时把角度也兜底到 0°，
    // 否则置灰的 90/180 会直接显示成选中态（红边+底色），看起来"还能被选中"。
    var curAngle by remember {
        mutableStateOf(
            if (scope == RotationScope.HORIZONTAL_VERTICAL &&
                (rotation == VideoRotation.R90 || rotation == VideoRotation.R180)
            ) VideoRotation.R0 else rotation
        )
    }
    // 打开时焦点落在当前角度；横竖模式下历史上若有 90/180 则兜底到 0°。
    val initialSlot = if (scope == RotationScope.HORIZONTAL_VERTICAL &&
        (rotation == VideoRotation.R90 || rotation == VideoRotation.R180)) 0 else rotation.degree
    var focusSlot by remember { mutableIntStateOf(initialSlot) } // -1 表示焦点在范围栏
    val dialFocus = remember { FocusRequester() }
    // drawBehind 的绘制 lambda 非 composable，尺寸在这里按密度换算成 px 再传进去。
    val density = LocalDensity.current
    val ringInsetPx = with(density) { d(24).toPx() }
    val hairPx = with(density) { d(1f).toPx() }
    val dashPx = with(density) { floatArrayOf(d(5).toPx(), d(6).toPx()) }
    val angleStrokePx = with(density) { d(1.5f).toPx() }

    fun isDisabled(slot: Int) = curScope == RotationScope.HORIZONTAL_VERTICAL && (slot == 90 || slot == 180)

    fun applyScope(target: RotationScope) {
        if (target == curScope) return
        curScope = target
        onScope(target) // ViewModel 内已把 90/180 归 0°
        if (target == RotationScope.HORIZONTAL_VERTICAL &&
            (curAngle == VideoRotation.R90 || curAngle == VideoRotation.R180)) {
            curAngle = VideoRotation.R0
            focusSlot = 0
        }
    }

    fun confirmAngle(slot: Int) {
        if (isDisabled(slot)) return
        val target = VideoRotation.fromDegree(slot)
        curAngle = target
        onRotation(target)
    }

    val previewSlot = if (focusSlot >= 0) focusSlot else curAngle.degree

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .widthIn(min = d(420), max = d(520))
                .clip(RoundedCornerShape(d(24)))
                .idleAware()
                .background(Brush.verticalGradient(listOf(Color(0xFF171B24), Color(0xFF0E1118))))
                .border(d(1f), Color(0x26FFFFFF), RoundedCornerShape(d(24)))
                .padding(d(24)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .width(d(46))
                    .height(d(3))
                    .clip(RoundedCornerShape(99.dp))
                    .background(Brush.horizontalGradient(listOf(RotPrimary, RotWarm))),
            )
            Spacer(Modifier.height(d(14)))
            Text("画面旋转", style = MaterialTheme.typography.titleLarge, color = Paper.Pure, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(d(16)))

            // 范围栏：焦点在此（focusSlot = -1）时，左=横竖、右=360，下键回罗盘。
            Row(
                Modifier
                    .then(if (focusSlot < 0) Modifier.shadow(d(12), RoundedCornerShape(d(14)), spotColor = RotPrimary) else Modifier)
                    .clip(RoundedCornerShape(d(14)))
                    .border(d(1.2f), if (focusSlot < 0) RotPrimary else Color(0x33FFFFFF), RoundedCornerShape(d(14)))
                    .background(Color(0x12000000)),
            ) {
                listOf(RotationScope.HORIZONTAL_VERTICAL, RotationScope.FULL).forEach { s ->
                    val sel = curScope == s
                        Box(
                            Modifier
                                .background(if (sel) Color(0x33FF5A5F) else Color.Transparent)
                                .pointerInput(s) { detectTapGestures { applyScope(s) } }
                                .padding(horizontal = d(18), vertical = d(10)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                s.label,
                                color = if (sel) RotSoft else Paper.Tertiary,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                }
            }
            Spacer(Modifier.height(d(18)))

            // 罗盘：单一 focusable 节点，方向键按方位跳槽位，置灰项跳过不动。
            // 设计稿的三层圆线（外圈实线 + 径向红晕 + 内虚线圈）在这里一次画出：
            // 之前只剩一个空 Box，角度块像悬在页面上，没有"表盘"的整体感。
            Box(
                Modifier
                    .size(d(300))
                    .drawBehind {
                        val r = size.minDimension / 2f
                        // 表盘外圈 + 淡红径向晕
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(Color(0x10FF5A5F), Color(0x00000000)),
                                radius = r,
                            ),
                            radius = r,
                        )
                        drawCircle(color = Color(0x20FFFFFF), radius = r, style = Stroke(width = hairPx))
                        // 内虚线环：与外圈之间留出间隙，形成一圈刻度轨道。
                        drawCircle(
                            color = Color(0x1FFFFFFF),
                            radius = r - ringInsetPx,
                            style = Stroke(
                                width = hairPx,
                                pathEffect = PathEffect.dashPathEffect(dashPx),
                            ),
                        )
                    }
                    .onKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                        when (event.nativeKeyEvent.keyCode) {
                            KeyEvent.KEYCODE_BACK -> { onDismiss(); true }
                            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                                if (focusSlot >= 0) confirmAngle(focusSlot)
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_UP -> {
                                if (focusSlot == 0) focusSlot = -1 // 0° 再按上进范围栏
                                else if (!isDisabled(0)) focusSlot = 0
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_DOWN -> {
                                if (focusSlot < 0) focusSlot = if (!isDisabled(curAngle.degree)) curAngle.degree else 0
                                else if (!isDisabled(180)) focusSlot = 180
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_LEFT -> {
                                if (focusSlot < 0) applyScope(RotationScope.HORIZONTAL_VERTICAL)
                                else if (!isDisabled(270)) focusSlot = 270
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                if (focusSlot < 0) applyScope(RotationScope.FULL)
                                else if (!isDisabled(90)) focusSlot = 90
                                true
                            }
                            else -> false
                        }
                    }
                    .focusRequester(dialFocus)
                    .focusable(),
            ) {
                // 指针：绕中心旋转，指向预览角度。
                // 容器从 d(190) 收到 d(150)：原尺寸的指针外端会伸进角度块内部
                // （块内缘距中心约 78dp，而指针外端到了 95dp），角度块背景半透明盖不住，
                // 于是在选中框里透出一条红/黑渐变小块。缩短后指针停在块内缘之前，只指不穿。
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .size(d(150))
                        .graphicsLayer { rotationZ = previewSlot.toFloat() },
                ) {
                    Box(
                        Modifier
                            .align(Alignment.TopCenter)
                            .size(d(8), d(26))
                            .clip(RoundedCornerShape(d(4)))
                            // 设计稿指针：外端实心暖红、内端渐隐，指示当前预览角度。
                            .background(Brush.verticalGradient(listOf(RotPrimary, Color(0x00FF5A5F)))),
                    )
                }
                // 中心圆：显示预览角度。
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .size(d(120))
                        .clip(CircleShape)
                        .background(Brush.radialGradient(listOf(Color(0xFF2A2F3D), Color(0xFF12151D))))
                        .border(d(1f), Color(0x33FFFFFF), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            VideoRotation.fromDegree(previewSlot).label,
                            color = RotSoft,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.headlineMedium,
                        )
                        Text("当前角度", color = Paper.Tertiary, style = MaterialTheme.typography.labelSmall)
                    }
                }
                // 四个角度块：正圆，与同心圆轨道同一形状语言；选中=红边，焦点=外发光，置灰=半透明。
                // 原先是圆角方形，四个方块摆在圆环上让整圈圆线显得"不那么圆"，改成正圆后视觉统一。
                for (slot in listOf(0, 90, 180, 270)) {
                    val disabled = isDisabled(slot)
                    val selected = curAngle.degree == slot
                    val focused = focusSlot == slot
                    val align = when (slot) {
                        0 -> Alignment.TopCenter
                        90 -> Alignment.CenterEnd
                        180 -> Alignment.BottomCenter
                        else -> Alignment.CenterStart
                    }
                    Box(
                        Modifier
                            .align(align)
                            .size(d(76))
                            // 整个圆块用 Canvas 绘制：真机上若用 clip(LocalShape)/shadow 的
                            // outline 做填充，硬件加速会把它光栅化成八边形（红圈里那个深色块）。
                            // 改成 drawCircle 后填充/描边/光晕全是路径绘制，必然是正圆。
                            .drawBehind {
                                val r = size.minDimension / 2f
                                // 焦点外发光：暖红径向晕，替代原 Modifier.shadow。
                                if (focused) {
                                    drawCircle(
                                        brush = Brush.radialGradient(
                                            colors = listOf(Color(0x00FF5A5F), RotPrimary.copy(0.42f)),
                                            radius = r,
                                        ),
                                        radius = r,
                                    )
                                }
                                // 填充：选中态不额外铺红底，维持淡底，靠描边+光晕+白字区分。
                                drawCircle(
                                    color = if (disabled) Color(0x08FFFFFF) else Color(0x10FFFFFF),
                                    radius = r - angleStrokePx,
                                )
                                // 描边圆：焦点 > 选中 > 普通。
                                drawCircle(
                                    color = when {
                                        focused -> RotPrimary
                                        selected -> RotWarm.copy(0.85f)
                                        else -> Color(0x33FFFFFF)
                                    },
                                    radius = r - angleStrokePx / 2f,
                                    style = Stroke(width = angleStrokePx),
                                )
                            }
                            // disabled 必须进 key：切到横竖后它 false→true，若 key 仍是 slot，
                            // pointerInput 闭包不会重启、仍捕获旧的 false，点置灰项就会执行
                            // focusSlot=slot 让焦点落到 90/180，出现"置灰项还能被选中"。
                            .pointerInput(slot, disabled) {
                                detectTapGestures {
                                    if (!isDisabled(slot)) { focusSlot = slot; confirmAngle(slot) }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "${slot}°",
                            color = when {
                                disabled -> Paper.Tertiary.copy(0.4f)
                                selected || focused -> Paper.Pure
                                else -> Paper.Secondary
                            },
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            Spacer(Modifier.height(d(6)))
            // 当前范围下播放页旋转图标的点击行为，直接写在弹窗里，不必进设置页猜。
            Text(
                if (curScope == RotationScope.HORIZONTAL_VERTICAL)
                    "播放页旋转图标点击后 0° · 270° 切换"
                else
                    "播放页旋转图标点击后 0° · 90° · 180° · 270° 切换",
                color = Paper.Tertiary,
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(d(12)))
            TextButtonRow("关闭", onDismiss)
        }
        LaunchedEffect(Unit) { runCatching { dialFocus.requestFocus() } }
    }
}

@Composable
private fun ChoiceRow(
    choice: Choice,
    selected: Boolean,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clip(RoundedCornerShape(d(12)))
            .background(
                when {
                    focused -> Color(0x1FFFFFFF)
                    selected -> Rouge.Veil
                    else -> Color(0x08FFFFFF)
                },
            )
            .border(
                d(1.2f),
                when {
                    focused -> Rouge.Bright
                    selected -> Rouge.Core.copy(0.5f)
                    else -> Color.Transparent
                },
                RoundedCornerShape(d(12)),
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = d(16), vertical = d(12)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(d(18))
                .clip(CircleShape)
                .border(d(1.5f), if (selected) Rouge.Bright else Paper.Tertiary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(Modifier.size(d(9)).clip(CircleShape).background(Rouge.Bright))
            }
        }
        Spacer(Modifier.width(d(14)))
        Text(choice.label, style = MaterialTheme.typography.bodyLarge, color = if (selected) Paper.Pure else Paper.Secondary)
        Spacer(Modifier.weight(1f))
        if (choice.hint != null) {
            Text(choice.hint, style = MaterialTheme.typography.bodySmall, color = Paper.Tertiary)
        }
    }
}

/**
 * 遥控器友好的连续滑块弹窗：焦点自动落在滑轨上，左右键按 step 微调，
 * 确定/完成键提交并关闭。每一步都实时回调 onPreview，用于所见即所得的即时缩放。
 * 用于界面缩放等需要平滑调节（而非离散选项）的场景。
 */
@Composable
fun SliderDialog(
    title: String,
    value: Int,
    min: Int,
    max: Int,
    step: Int,
    format: (Int) -> String,
    onPreview: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var current by remember(value) { mutableIntStateOf(value) }
    val trackFocus = remember { FocusRequester() }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    LaunchedEffect(Unit) { runCatching { trackFocus.requestFocus() } }

    fun move(delta: Int) {
        val next = (current + delta).coerceIn(min, max)
        if (next != current) {
            current = next
            onPreview(next)
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .widthIn(min = d(360), max = d(480))
                .clip(RoundedCornerShape(d(24)))
                // 无人观看：独立 Window，跟随全局阶段压暗并吞掉唤醒用的第一下输入。
                .idleAware()
                .background(Brush.verticalGradient(listOf(Color(0xFF171B24), Color(0xFF0E1118))))
                .border(d(1f), Color(0x26FFFFFF), RoundedCornerShape(d(24)))
                .padding(d(26)),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = Paper.Pure, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(d(20)))
            Text(
                format(current),
                style = MaterialTheme.typography.displaySmall,
                color = if (focused) Rouge.Bright else Paper.Pure,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            Spacer(Modifier.height(d(20)))

            // 滑轨：focusable 节点，方向键左右调档；点击轨道任意位置也能直接跳转。
            // onKeyEvent 必须在 focusable 之前，才能拦截焦点节点的按键。
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(d(44))
                    .clip(RoundedCornerShape(d(12)))
                    .onKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                        when (event.nativeKeyEvent.keyCode) {
                            KeyEvent.KEYCODE_DPAD_LEFT -> { move(-step); true }
                            KeyEvent.KEYCODE_DPAD_RIGHT -> { move(step); true }
                            else -> false // 上/下与确定键交给系统做焦点移动 / 触发完成按钮
                        }
                    }
                    .focusRequester(trackFocus)
                    .focusable(interactionSource = interaction)
                    .pointerInput(min, max, step) {
                        detectTapGestures { offset ->
                            val ratio = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            val raw = min + ratio * (max - min)
                            val snapped = min + ((raw - min) / step + 0.5f).toInt() * step
                            val next = snapped.coerceIn(min, max)
                            if (next != current) {
                                current = next
                                onPreview(next)
                            }
                        }
                    },
                contentAlignment = Alignment.CenterStart,
            ) {
                val thumb = d(22)
                val fraction = (current - min).toFloat() / (max - min).toFloat()
                // 轨道底线
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(d(8))
                        .clip(RoundedCornerShape(d(4)))
                        .background(Color(0x1FFFFFFF)),
                )
                // 已填充段
                Box(
                    Modifier
                        .width(maxWidth * fraction)
                        .height(d(8))
                        .clip(RoundedCornerShape(d(4)))
                        .background(Rouge.Core),
                )
                // 滑块圆点
                Box(
                    Modifier
                        .offset(x = (maxWidth * fraction) - thumb / 2)
                        .size(thumb)
                        .clip(CircleShape)
                        .background(if (focused) Rouge.Bright else Paper.Pure)
                        .border(d(2f), Rouge.Core, CircleShape),
                )
            }
            // 刻度提示
            Text(
                "◀ 左键 −$step%　　右键 +$step% ▶",
                style = MaterialTheme.typography.bodySmall,
                color = Paper.Tertiary,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            Spacer(Modifier.height(d(16)))
            TextButtonRow("完成", onDismiss)
        }
    }
}

@Composable
private fun TextButtonRow(text: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(d(12)))
            .background(if (focused) Color(0x14FFFFFF) else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(vertical = d(11)),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (focused) Paper.Pure else Paper.Tertiary)
    }
}

/** 轻提示：贴底居中，自动消失，不打断焦点。 */
@Composable
fun ToastHost(message: String?, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible = message != null,
        enter = fadeIn() + slideInVertically { it / 3 },
        exit = fadeOut() + slideOutVertically { it / 3 },
        modifier = modifier,
    ) {
        Row(
            Modifier
                .clip(RoundedCornerShape(d(999)))
                .background(Color(0xE6141820))
                .border(d(1f), Color(0x1FFFFFFF), RoundedCornerShape(d(999)))
                .padding(horizontal = d(20), vertical = d(11)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(d(6))
                    .clip(CircleShape)
                    .background(Rouge.Bright),
            )
            Spacer(Modifier.width(d(10)))
            Text(message.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = Paper.Primary)
        }
    }
}

/**
 * 全局统一的「需要登录」弹窗：主按钮「去登录」跳账号页，次按钮「返回」关闭。
 * 所有需要登录才能执行的动作（预约/取消/收藏等）共用它，避免各页面各写一套提示。
 */
@Composable
fun LoginPromptDialog(
    message: String,
    onGoLogin: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppDialog(
        title = "需要登录",
        message = message.ifBlank { "这个操作需要先登录账号。" },
        confirmText = "去登录",
        dismissText = "返回",
        onConfirm = onGoLogin,
        onDismiss = onDismiss,
    )
}

/** 全屏加载遮罩，用于切集、解析播放地址等不能立即完成的动作。 */
@Composable
fun LoadingOverlay(label: String, visible: Boolean) {
    AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.fillMaxSize().background(Color(0x99040508)), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PulseDots()
                Spacer(Modifier.height(d(16)))
                Text(label, style = MaterialTheme.typography.bodyMedium, color = Paper.Secondary)
            }
        }
    }
}
