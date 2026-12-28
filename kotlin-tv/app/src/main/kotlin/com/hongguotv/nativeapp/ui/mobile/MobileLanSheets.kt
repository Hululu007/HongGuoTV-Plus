// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hongguotv.core.LanModels
import com.hongguotv.core.LanProtocol
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.ui.data.LanState
import com.hongguotv.nativeapp.ui.data.TrustedTv
import kotlinx.coroutines.delay
import kotlin.concurrent.thread

/** 一次连接请求的目标：来自自动发现的电视，或手动输入的 IP（合成 Device）。 */
internal data class LanTarget(
    val device: LanProtocol.Device,
    val trusted: Boolean,
)

// ──────────────────────────────────────────────────────────────────────────────
// 通用小件
// ──────────────────────────────────────────────────────────────────────────────

@Composable
private fun LanSheetWidth(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) { content() }
}

@Composable
private fun LanSheetPrimary(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    Row(
        modifier
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (enabled) MobileColors.Accent else MobileColors.Line)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = if (enabled) Color.White else MobileColors.Subtle, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text,
            color = if (enabled) Color.White else MobileColors.Subtle,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun LanSheetGhost(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MobileColors.Card)
            .border(1.dp, MobileColors.Line, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun LanSheetNote(text: String, modifier: Modifier = Modifier) {
    Text(text, color = MobileColors.Subtle, fontSize = 11.5.sp, lineHeight = 17.sp, modifier = modifier)
}

/** 连接/分享等弹窗里的剧集摘要卡。 */
@Composable
private fun LanPlaybackCard(
    title: String,
    subtitle: String,
    cover: String,
    fallback: String,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(15.dp))
            .background(MobileColors.Cream)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MobileImage(
            url = cover.takeIf { it.isNotBlank() },
            modifier = Modifier
                .width(76.dp)
                .height(54.dp)
                .clip(RoundedCornerShape(11.dp)),
            fallback = fallback,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2)
            Spacer(Modifier.height(4.dp))
            Text(subtitle, color = MobileColors.Muted, fontSize = 12.sp, maxLines = 2)
        }
    }
}

// ──────────────────────────────────────────────────────────────────────────────
// 配对码弹窗：6 位输入，满 6 位自动校验；失败清空并提示
// ──────────────────────────────────────────────────────────────────────────────

@Composable
internal fun BoxScope.LanPairSheet(
    vm: AppViewModel,
    target: LanTarget,
    onDismiss: () -> Unit,
) {
    val state by vm.lan.state.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    var pin by remember(target.device.id) { mutableStateOf("") }
    var error by remember(target.device.id) { mutableStateOf("") }
    var submitting by remember(target.device.id) { mutableStateOf(false) }
    var success by remember(target.device.id) { mutableStateOf(false) }
    // 自绘光标只在配对码输入框真正拿到焦点时才呼吸；点取消/提交后自动熄灭。
    val focusInteraction = remember { MutableInteractionSource() }
    val pinFocused by focusInteraction.collectIsFocusedAsState()
    val motion = rememberInfiniteTransition(label = "lanPairKey")
    val caretAlpha by motion.animateFloat(
        initialValue = 0.92f,
        targetValue = 0.10f,
        animationSpec = infiniteRepeatable(tween(760, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "lanCaretAlpha",
    )
    val slotGlow by motion.animateFloat(
        initialValue = 0.22f,
        targetValue = 0.72f,
        animationSpec = infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "lanSlotGlow",
    )

    LaunchedEffect(target.device.id) {
        delay(180)
        runCatching { focusRequester.requestFocus() }
    }
    // 连接成功（已连上本目标）：短暂展示成功态后关闭弹窗。
    val connected = state.connected
    val isConnected = connected != null &&
        (connected.id == target.device.id || connected.address == target.device.address)
    LaunchedEffect(isConnected) {
        if (!isConnected) return@LaunchedEffect
        submitting = false
        success = true
        error = ""
        delay(380)
        onDismiss()
    }
    // 配对失败：pairingWith 回到 null 且还没连上 → 清空输入、给出原因。
    LaunchedEffect(submitting, state.pairingWith, isConnected, state.pairMessage) {
        if (!submitting || isConnected) return@LaunchedEffect
        val stillConnecting = state.pairingWith != null && state.pairingWith?.address == target.device.address
        if (stillConnecting) return@LaunchedEffect
        submitting = false
        val raw = state.pairMessage
        // 「已与 xx 配对」表示配对成功、连接态稍后到；不当作失败。
        if (raw.startsWith("已与")) return@LaunchedEffect
        pin = ""
        error = when {
            raw.contains("配对码") -> "配对码不匹配，已清空，请核对电视上显示的 6 位配对码"
            raw.isNotBlank() && !raw.startsWith("正在连接") -> raw
            else -> "配对码不匹配，已清空，请核对电视上显示的 6 位配对码"
        }
        runCatching { focusRequester.requestFocus() }
    }
    // 兜底：配对成功后连接态若迟迟不到（如电视端恰好断开），复位提交态，避免弹窗卡在「正在校验」。
    LaunchedEffect(submitting, isConnected) {
        if (!submitting || isConnected) return@LaunchedEffect
        delay(12_000L)
        if (submitting) {
            submitting = false
            pin = ""
            error = "连接超时，请确认电视端已打开并重试"
            runCatching { focusRequester.requestFocus() }
        }
    }

    fun submit() {
        if (submitting || pin.length != 6) return
        keyboard?.hide()
        error = ""
        submitting = true
        vm.lan.connect(target.device, pin = pin)
    }

    MobileSheet(
        visible = true,
        onDismiss = { if (!submitting) onDismiss() },
        maxHeightFraction = 0.86f,
    ) {
        MobileSheetTitle("输入配对码", "${target.device.name} · ${target.device.address}")
        Spacer(Modifier.height(6.dp))
        LanSheetWidth {
            Column {
                // 目标电视摘要
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(15.dp))
                        .background(MobileColors.Cream)
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MobileColors.SoftAccent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Tv, null, tint = MobileColors.Accent, modifier = Modifier.size(19.dp))
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            target.device.name,
                            color = MobileColors.Ink,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "${target.device.address} · 首次连接，需要电视端 6 位配对码",
                            color = MobileColors.Muted,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text("配对码", color = MobileColors.Ink, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                // 6 格显示 + 透明输入层：输入满 6 位自动提交校验
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clickable { runCatching { focusRequester.requestFocus() } },
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        repeat(6) { index ->
                            val ch = pin.getOrNull(index)
                            val current = pinFocused && index == pin.length.coerceAtMost(5) &&
                                !submitting && error.isEmpty() && !success
                            LanPairSlot(
                                char = ch,
                                current = current,
                                caretAlpha = if (pinFocused) caretAlpha else 0f,
                                glowAlpha = if (pinFocused) slotGlow else 0f,
                                failed = error.isNotEmpty(),
                                success = success,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    BasicTextField(
                        value = pin,
                        onValueChange = { raw ->
                            if (success) return@BasicTextField
                            val next = raw.filter { it.isDigit() }.take(6)
                            pin = next
                            error = ""
                            if (next.length == 6) submit()
                        },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
                        cursorBrush = SolidColor(Color.Transparent),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.NumberPassword,
                            imeAction = ImeAction.Done,
                        ),
                        interactionSource = focusInteraction,
                        modifier = Modifier
                            .matchParentSize()
                            .focusRequester(focusRequester),
                    )
                }
                Spacer(Modifier.height(9.dp))
                // 状态行：固定最小高度，避免提示出现时整块跳一下
                Box(Modifier.fillMaxWidth().height(20.dp), contentAlignment = Alignment.CenterStart) {
                    when {
                        success -> Text(
                            "配对成功，正在连接电视…",
                            color = MobileColors.AccentText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        error.isNotBlank() -> Text(
                            error,
                            color = MobileColors.Danger,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        submitting -> Text(
                            "正在校验配对码…",
                            color = MobileColors.Muted,
                            fontSize = 12.sp,
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                LanSheetNote("配对码显示在电视「互联」页「手机互动」，输入满 6 位自动校验并连接；不匹配会清空重输。")
                Spacer(Modifier.height(14.dp))
                LanSheetGhost("取消", onClick = { if (!submitting) onDismiss() }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

/** 单格配对码：已填数字轻微弹入，当前格呼吸描边 + 闪烁光标。 */
@Composable
private fun RowScope.LanPairSlot(
    char: Char?,
    current: Boolean,
    caretAlpha: Float,
    glowAlpha: Float,
    failed: Boolean,
    success: Boolean,
    modifier: Modifier = Modifier,
) {
    val digitScale by animateFloatAsState(
        targetValue = if (char != null) 1f else 0.72f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "lanDigitScale",
    )
    val borderColor = when {
        success -> MobileColors.Accent
        failed -> MobileColors.Danger
        current -> MobileColors.Accent.copy(alpha = glowAlpha)
        char != null -> MobileColors.AccentBorder
        else -> MobileColors.Line
    }
    Box(
        modifier
            .height(54.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(
                when {
                    failed -> MobileColors.Danger.copy(alpha = 0.07f)
                    char != null -> MobileColors.SoftAccent
                    else -> MobileColors.CanvasDeep
                },
            )
            .border(if (current) 1.4.dp else 1.dp, borderColor, RoundedCornerShape(13.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (char != null) {
            Text(
                char.toString(),
                color = if (failed) MobileColors.Danger else MobileColors.Ink,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.graphicsLayer {
                    scaleX = digitScale
                    scaleY = digitScale
                },
            )
        } else if (current) {
            Box(
                Modifier
                    .width(2.dp)
                    .height(20.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(MobileColors.Accent.copy(alpha = caretAlpha)),
            )
        }
    }
}

// ──────────────────────────────────────────────────────────────────────────────
// 附近电视列表 + 手动 IP（未连接页与「切换电视」弹窗共用）
// ──────────────────────────────────────────────────────────────────────────────

@Composable
internal fun LanDeviceRows(
    devices: List<LanProtocol.Device>,
    trustedDevices: List<TrustedTv>,
    onConnect: (LanProtocol.Device) -> Unit,
) {
    if (devices.isEmpty()) {
        // 空态：居中呼吸点 + 明确结论 + 下一步提示，避免用户面对一行灰字不知所措。
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MobileColors.CanvasDeep)
                .border(0.8.dp, MobileColors.Line, RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LanStageStatusDot(active = true, gold = false)
            Spacer(Modifier.height(8.dp))
            Text(
                "还没有发现电视",
                color = MobileColors.Ink,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "确认两端连同一个 Wi-Fi，电视已打开 App 并进入「互联」；可点上方刷新图标重新扫描，或在下方手动输入电视 IP 和 6 位配对码。",
                color = MobileColors.Muted,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                textAlign = TextAlign.Center,
            )
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        devices.forEach { device ->
            val trusted = trustedDevices.any { it.id == device.id || (it.address == device.address && it.port == device.tcpPort) }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(17.dp))
                    .background(MobileColors.CanvasDeep)
                    .border(
                        1.dp,
                        if (trusted) MobileColors.AccentBorder else MobileColors.Line,
                        RoundedCornerShape(17.dp),
                    )
                    .clickable { onConnect(device) }
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (trusted) MobileColors.Accent else MobileColors.Card),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Tv,
                        null,
                        tint = if (trusted) Color.White else MobileColors.Accent,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        device.name,
                        color = MobileColors.Ink,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "${device.address}:${device.tcpPort}",
                        color = MobileColors.Muted,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (trusted) MobileColors.SoftAccent else MobileColors.Cream)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                ) {
                    Text(
                        if (trusted) "已信任" else "需配对",
                        color = if (trusted) MobileColors.AccentText else MobileColors.Muted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.width(8.dp))
                // 子节点自己消费点击，不会与外层整行点击重复触发。
                Box(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (trusted) MobileColors.Accent else MobileColors.Card)
                        .border(
                            1.dp,
                            if (trusted) MobileColors.Accent else MobileColors.Line,
                            RoundedCornerShape(10.dp),
                        )
                        .clickable { onConnect(device) }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "连接",
                        color = if (trusted) Color.White else MobileColors.Ink,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

/** 手动 IP 输入框 + 连接；只填 IP 时端口默认 9899。 */
@Composable
internal fun LanManualIpRow(
    ip: String,
    onIpChange: (String) -> Unit,
    feedback: String,
    onConnect: () -> Unit,
    fieldModifier: Modifier = Modifier,
) {
    Column(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = ip,
            onValueChange = onIpChange,
            modifier = Modifier
                .fillMaxWidth()
                .then(fieldModifier),
            label = { Text("电视 IP 或 IP:端口", fontSize = 12.sp) },
            placeholder = { Text("如 192.168.1.8", fontSize = 12.sp) },
            singleLine = true,
            // 用 Ascii 键盘：IP 需要小数点（以及可选的 :端口），Number 键盘常没有点号。
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
            shape = RoundedCornerShape(14.dp),
            colors = lanTextFieldColors(),
        )
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(MobileColors.Accent)
                .clickable(onClick = onConnect),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("连接", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
        }
        if (feedback.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(feedback, color = MobileColors.Danger, fontSize = 11.5.sp, lineHeight = 16.sp)
        }
    }
}

@Composable
private fun lanTextFieldColors() = TextFieldDefaults.colors(
    focusedTextColor = MobileColors.Ink,
    unfocusedTextColor = MobileColors.Ink,
    focusedContainerColor = MobileColors.CanvasDeep,
    unfocusedContainerColor = MobileColors.CanvasDeep,
    focusedIndicatorColor = MobileColors.Accent,
    // 未聚焦也保持可见描边，一眼能看出这是可输入区域。
    unfocusedIndicatorColor = MobileColors.Muted.copy(alpha = 0.55f),
    focusedLabelColor = MobileColors.Accent,
    unfocusedLabelColor = MobileColors.Muted,
    cursorColor = MobileColors.Accent,
)

// ──────────────────────────────────────────────────────────────────────────────
// 切换其他电视
// ──────────────────────────────────────────────────────────────────────────────

@Composable
internal fun BoxScope.LanSwitchTvSheet(
    devices: List<LanProtocol.Device>,
    trustedDevices: List<com.hongguotv.nativeapp.ui.data.TrustedTv>,
    connectedId: String?,
    ipInput: String,
    onIpChange: (String) -> Unit,
    ipFeedback: String,
    onDismiss: () -> Unit,
    onConnectDevice: (LanProtocol.Device) -> Unit,
    onManualConnect: () -> Unit,
) {
    MobileSheet(
        visible = true,
        onDismiss = onDismiss,
        maxHeightFraction = 0.86f,
    ) {
        MobileSheetTitle(
            if (connectedId != null) "切换其他电视" else "连接电视",
            "已信任电视点连接直接成功，新电视会弹出 6 位配对码",
        )
        Spacer(Modifier.height(6.dp))
        LanSheetWidth {
            Column {
                val others = devices.filter { it.id != connectedId }
                LanDeviceRows(devices = others, trustedDevices = trustedDevices, onConnect = onConnectDevice)
                Spacer(Modifier.height(14.dp))
                Text("手动输入 IP", color = MobileColors.Ink, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(7.dp))
                LanManualIpRow(ip = ipInput, onIpChange = onIpChange, feedback = ipFeedback, onConnect = onManualConnect)
                Spacer(Modifier.height(7.dp))
                LanSheetNote("只需填电视的 IP，端口默认使用 ${LanProtocol.DEFAULT_TCP_PORT}")
                Spacer(Modifier.height(16.dp))
                LanSheetGhost("关闭", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

// ──────────────────────────────────────────────────────────────────────────────
// 应用内遥控弹窗
// ──────────────────────────────────────────────────────────────────────────────

@Composable
internal fun BoxScope.LanRemoteSheet(
    vm: AppViewModel,
    state: LanState,
    onDismiss: () -> Unit,
    onOpenAdbRemote: () -> Unit,
) {
    val pb = state.remotePlayback?.takeIf { it.seriesId.isNotBlank() }
    MobileSheet(
        visible = true,
        onDismiss = onDismiss,
        maxHeightFraction = 0.9f,
    ) {
        MobileSheetTitle("应用内遥控", "仅控制红果TV应用内的播放与界面")
        Spacer(Modifier.height(4.dp))
        LanSheetWidth {
            Column {
                LanRemoteDial { code -> vm.lan.sendCommand(LanProtocol.Action.KEY, keyCode = code) }
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LanRemoteActionButton(
                        label = "返回",
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        modifier = Modifier.weight(1f),
                    ) { vm.lan.sendCommand(LanProtocol.Action.KEY, keyCode = android.view.KeyEvent.KEYCODE_BACK) }
                    LanRemoteActionButton(
                        label = "菜单",
                        icon = null,
                        modifier = Modifier.weight(1f),
                    ) { vm.lan.sendCommand(LanProtocol.Action.KEY, keyCode = android.view.KeyEvent.KEYCODE_MENU) }
                    LanRemoteActionButton(
                        label = if (pb?.playing == true) "暂停" else "播放",
                        icon = null,
                        modifier = Modifier.weight(1f),
                    ) { vm.lan.sendCommand(LanProtocol.Action.TOGGLE_PLAY) }
                }
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("电视音量", color = MobileColors.Ink, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Text("每次 ±1 档", color = MobileColors.Subtle, fontSize = 11.sp)
                }
                Spacer(Modifier.height(8.dp))
                LanRemoteVolumeRow(
                    volume = pb?.volume ?: 50,
                    volumeLevel = pb?.volumeLevel ?: -1,
                    volumeMax = pb?.volumeMax ?: 0,
                    onVolume = { vm.lan.sendCommand(LanProtocol.Action.VOLUME, volume = it) },
                )
                Spacer(Modifier.height(6.dp))
                LanSheetNote("与电视音量实时同步 · 静音后再点可恢复原音量")
                Spacer(Modifier.height(14.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MobileColors.CanvasDeep)
                        .border(1.dp, MobileColors.Line, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    LanSheetNote("方向、确定、返回、菜单只作用于红果TV应用内。电视主页、电源等系统级按键请使用 ADB 遥控。")
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenAdbRemote)
                            .padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Terminal, null, tint = MobileColors.Accent, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "前往 ADB 全局遥控",
                            color = MobileColors.AccentText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Icon(
                            Icons.Rounded.ChevronRight,
                            null,
                            tint = MobileColors.AccentText,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun LanRemoteActionButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .height(42.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MobileColors.CanvasDeep)
            .border(1.dp, MobileColors.Line, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = MobileColors.Ink, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(label, color = MobileColors.Ink, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
    }
}

// ──────────────────────────────────────────────────────────────────────────────
// 视频流转：手机 ↔ 电视
// ──────────────────────────────────────────────────────────────────────────────

@Composable
internal fun BoxScope.LanHandoffToPhoneSheet(
    pb: LanModels.Playback,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    MobileSheet(visible = true, onDismiss = onDismiss, maxHeightFraction = 0.7f) {
        MobileSheetTitle("视频流转至手机", "接力当前进度，两端不会同时出声")
        Spacer(Modifier.height(10.dp))
        LanSheetWidth {
            Column {
                LanPlaybackCard(
                    title = "《${pb.title.ifBlank { "电视正在播放" }}》",
                    subtitle = "第 ${pb.episodeIndex + 1} 集 · 从 ${formatLanTime(pb.positionMs)} 继续播放",
                    cover = pb.cover,
                    fallback = pb.title.take(1),
                )
                Spacer(Modifier.height(12.dp))
                LanSheetNote("确认后手机会接手当前剧集与进度，电视自动暂停，不会同时出声。")
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LanSheetGhost("取消", onClick = onDismiss, modifier = Modifier.weight(1f))
                    LanSheetPrimary(
                        "确认流转到手机",
                        onClick = onConfirm,
                        modifier = Modifier.weight(2f),
                        icon = Icons.Rounded.Cast,
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
internal fun BoxScope.LanHandoffToTvSheet(
    recent: LanModels.Playback?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    MobileSheet(visible = true, onDismiss = onDismiss, maxHeightFraction = 0.7f) {
        MobileSheetTitle("视频流转", "把手机上最近观看的进度交给电视")
        Spacer(Modifier.height(10.dp))
        LanSheetWidth {
            Column {
                Text("手机端最近观看", color = MobileColors.Ink, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                if (recent != null) {
                    LanPlaybackCard(
                        title = "《${recent.title.ifBlank { "手机最近观看" }}》",
                        subtitle = "第 ${recent.episodeIndex + 1} 集 · 看到 ${formatLanTime(recent.positionMs)}",
                        cover = recent.cover,
                        fallback = recent.title.take(1),
                    )
                    Spacer(Modifier.height(12.dp))
                    LanSheetNote("流转的是手机端最近观看，与电视自己的「继续观看」互不覆盖。确认后电视从 ${formatLanTime(recent.positionMs)} 接着播，手机自动停止播放。")
                } else {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(15.dp))
                            .background(MobileColors.Cream)
                            .padding(vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("手机端暂无最近观看记录", color = MobileColors.Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text("先在手机播放页打开一部剧，再回来流转", color = MobileColors.Subtle, fontSize = 11.5.sp)
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LanSheetGhost("取消", onClick = onDismiss, modifier = Modifier.weight(1f))
                    LanSheetPrimary(
                        "确认流转到电视",
                        onClick = onConfirm,
                        modifier = Modifier.weight(2f),
                        enabled = recent != null,
                        icon = Icons.Rounded.Cast,
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

// ──────────────────────────────────────────────────────────────────────────────
// 传送文件 / 更新电视红果TV
// ──────────────────────────────────────────────────────────────────────────────

/**
 * 把本机安装包复制到缓存后走局域网发给电视；电视端红果TV 收包后申请安装未知应用并拉起系统安装器。
 * 整包复制可能几十 MB，放后台线程做，复制完再回主线程发起传输，避免点按后输入/列表卡顿。
 */
internal fun lanPushLocalApk(context: Context, vm: AppViewModel) {
    if (vm.lan.hasActiveTransfer()) {
        vm.toast("正在传输中，请稍候")
        return
    }
    val appContext = context.applicationContext
    val main = Handler(Looper.getMainLooper())
    thread(name = "lan-push-apk", start = true) {
        val outcome = runCatching {
            val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
            val src = java.io.File(appContext.applicationInfo.sourceDir)
            val name = "HongGuoTV-${info.versionName.orEmpty().ifBlank { "local" }}.apk"
            val dst = java.io.File(appContext.cacheDir, name)
            src.copyTo(dst, overwrite = true)
            dst
        }
        main.post {
            outcome.onSuccess { vm.lan.sendFile(it) }
                .onFailure { vm.toast("准备本机安装包失败：${it.message ?: "未知错误"}") }
        }
    }
}

@Composable
private fun LanPushRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    action: String,
    primary: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(if (primary) MobileColors.SoftAccent else MobileColors.CanvasDeep),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = if (primary) MobileColors.Accent else MobileColors.Muted, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = MobileColors.Ink, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = MobileColors.Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(
            Modifier
                .clip(RoundedCornerShape(9.dp))
                .background(if (primary) MobileColors.SoftAccent else MobileColors.CanvasDeep)
                .padding(horizontal = 10.dp, vertical = 5.dp),
        ) {
            Text(
                action,
                color = if (primary) MobileColors.AccentText else MobileColors.Ink,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
internal fun BoxScope.LanFilePushSheet(
    vm: AppViewModel,
    state: LanState,
    onPickFile: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val versionName = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
    }
    MobileSheet(visible = true, onDismiss = onDismiss, maxHeightFraction = 0.72f) {
        MobileSheetTitle("传送文件到电视", "走局域网文件块传输；电视端保存到 Download/红果TV")
        Spacer(Modifier.height(10.dp))
        LanSheetWidth {
            Column {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .mobileCard(16.dp),
                ) {
                    LanPushRow(
                        icon = Icons.Rounded.FolderZip,
                        title = "HongGuoTV-${versionName.ifBlank { "local" }}.apk",
                        subtitle = "手机当前安装包",
                        action = "发送",
                        primary = true,
                    ) {
                        onDismiss()
                        lanPushLocalApk(context, vm)
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(MobileColors.Line))
                    LanPushRow(
                        icon = Icons.Rounded.UploadFile,
                        title = "选择手机里的文件",
                        subtitle = "照片、视频、文档、安装包均可",
                        action = "发送",
                        primary = false,
                    ) {
                        onDismiss()
                        onPickFile()
                    }
                }
                Spacer(Modifier.height(10.dp))
                LanSheetNote("发送 APK 后，电视上的红果TV 会自动申请「安装未知应用」权限并拉起系统安装器，由遥控器确认安装。")
                if (state.transferStatus.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(state.transferStatus, color = MobileColors.AccentText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(16.dp))
                LanSheetGhost("关闭", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
internal fun BoxScope.LanUpdateSheet(
    vm: AppViewModel,
    state: LanState,
    tvVersionName: String,
    localVersionName: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    MobileSheet(visible = true, onDismiss = onDismiss, maxHeightFraction = 0.66f) {
        MobileSheetTitle("更新电视红果TV", "仅手机版本高于电视时显示此入口")
        Spacer(Modifier.height(10.dp))
        LanSheetWidth {
            Column {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(15.dp))
                        .background(MobileColors.Cream)
                        .padding(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            tvVersionName,
                            color = MobileColors.Ink,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("→", color = MobileColors.Muted, fontSize = 14.sp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            localVersionName,
                            color = MobileColors.AccentText,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    LanSheetNote("通过局域网将手机端安装包推送到电视，送达后由电视端红果TV 申请安装并拉起系统安装器，不会清除观看数据。")
                }
                if (state.transferStatus.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(state.transferStatus, color = MobileColors.AccentText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LanSheetGhost("稍后再说", onClick = onDismiss, modifier = Modifier.weight(1f))
                    LanSheetPrimary(
                        "开始局域网推送",
                        onClick = {
                            onDismiss()
                            lanPushLocalApk(context, vm)
                        },
                        modifier = Modifier.weight(2f),
                        icon = Icons.Rounded.UploadFile,
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

// ──────────────────────────────────────────────────────────────────────────────
// 通用二次确认（删除信任设备 / 危险操作）
// ──────────────────────────────────────────────────────────────────────────────

@Composable
internal fun LanConfirmDialog(
    title: String,
    message: String,
    okText: String,
    danger: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, color = MobileColors.Ink, fontWeight = FontWeight.Bold) },
        text = {
            Text(message, color = MobileColors.Muted, fontSize = 12.5.sp, lineHeight = 19.sp)
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    okText,
                    color = if (danger) MobileColors.Danger else MobileColors.AccentText,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = MobileColors.Muted)
            }
        },
        containerColor = MobileColors.Card,
    )
}
