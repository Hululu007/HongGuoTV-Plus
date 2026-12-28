// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguotv.nativeapp.AdbConsole
import com.hongguotv.nativeapp.AdbLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

// ──────────────────────────────────────────────────────────────────────────────
// ADB 调试台通用小组件（所有 ADB 子页共用）
// ──────────────────────────────────────────────────────────────────────────────

/** 调试台用到的轻量提示：直接走系统 Toast，不依赖 AppViewModel。 */
internal fun adbToast(context: Context, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

/** 复制文本到剪贴板并提示。 */
internal fun adbCopy(context: Context, value: String, toast: String = "已复制：$value") {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("hongguo", value))
    adbToast(context, toast)
}

@Composable
internal fun AdbSectionHead(
    title: String,
    modifier: Modifier = Modifier,
    meta: String? = null,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        if (!meta.isNullOrBlank()) {
            Text(meta, color = MobileColors.Subtle, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        }
        if (!actionText.isNullOrBlank() && onAction != null) {
            if (!meta.isNullOrBlank()) Text(" · ", color = MobileColors.Subtle, fontSize = 11.sp)
            Text(
                actionText,
                color = MobileColors.AccentText,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
internal fun AdbHairline(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(MobileColors.Line),
    )
}

/** 圆角方块图标：管理入口、文件/应用行、保存结果卡通用。 */
@Composable
internal fun AdbIconSquare(
    icon: ImageVector,
    tint: Color,
    background: Color,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    radius: Dp = 10.dp,
    iconSize: Dp = 18.dp,
) {
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(radius))
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(iconSize))
    }
}

/** 主操作按钮：实心强调色胶囊（危险操作切红）。 */
@Composable
internal fun AdbAccentButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    danger: Boolean = false,
    height: Dp = 48.dp,
    radius: Dp = 14.dp,
    fontSize: TextUnit = 13.sp,
) {
    Row(
        modifier
            .height(height)
            .clip(RoundedCornerShape(radius))
            .background(
                when {
                    !enabled -> MobileColors.Subtle
                    danger -> MobileColors.Danger
                    else -> MobileColors.Accent
                },
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, color = Color.White, fontSize = fontSize, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** 次操作按钮：卡片底 + 描边；contentColor 传 null 走默认墨色。 */
@Composable
internal fun AdbGhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    contentColor: Color? = null,
    height: Dp = 48.dp,
    radius: Dp = 14.dp,
    fontSize: TextUnit = 13.sp,
) {
    val shape = RoundedCornerShape(radius)
    val tint = when {
        !enabled -> MobileColors.Subtle
        contentColor != null -> contentColor
        else -> MobileColors.Ink
    }
    Row(
        modifier
            .height(height)
            .clip(shape)
            .background(MobileColors.Card)
            .border(1.dp, MobileColors.Line, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = if (enabled) tint else MobileColors.Subtle, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(text, color = tint, fontSize = fontSize, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** 行内小按钮（启动 / 停止 / 上一级 / 断开 ADB 等）。 */
@Composable
internal fun AdbMiniButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    accent: Boolean = false,
    danger: Boolean = false,
) {
    val shape = RoundedCornerShape(9.dp)
    val textColor = when {
        !enabled -> MobileColors.Subtle
        danger -> MobileColors.Danger
        accent -> MobileColors.AccentText
        else -> MobileColors.InkSoft
    }
    val background = if (accent && enabled) MobileColors.SoftAccent else MobileColors.Cream
    val borderColor = when {
        accent && enabled -> Color.Transparent
        danger && enabled -> MobileColors.Danger.copy(alpha = 0.3f)
        else -> MobileColors.Line
    }
    Row(
        modifier
            .clip(shape)
            .background(background)
            .border(1.dp, borderColor, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = if (enabled) textColor else MobileColors.Subtle, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(text, color = textColor, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
internal fun AdbMiniBadge(text: String, accent: Boolean = false) {
    val shape = RoundedCornerShape(5.dp)
    Box(
        Modifier
            .clip(shape)
            .background(if (accent) MobileColors.SoftAccent else MobileColors.Cream)
            .border(1.dp, if (accent) MobileColors.AccentBorder else MobileColors.Line, shape)
            .padding(horizontal = 5.dp, vertical = 1.dp),
    ) {
        Text(
            text,
            color = if (accent) MobileColors.AccentText else MobileColors.Muted,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/** 可选中的小胶囊：终端分类、文件快捷目录、应用过滤。 */
@Composable
internal fun AdbChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier
            .clip(shape)
            .background(if (active) MobileColors.SoftAccent else MobileColors.Card)
            .border(1.dp, if (active) MobileColors.AccentBorder else MobileColors.Line, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
    ) {
        Text(
            label,
            color = when {
                active -> MobileColors.AccentText
                danger -> MobileColors.Danger
                else -> MobileColors.Muted
            },
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
internal fun adbFieldColors() = TextFieldDefaults.colors(
    focusedTextColor = MobileColors.Ink,
    unfocusedTextColor = MobileColors.Ink,
    focusedContainerColor = MobileColors.CanvasDeep,
    unfocusedContainerColor = MobileColors.CanvasDeep,
    focusedIndicatorColor = MobileColors.Accent,
    unfocusedIndicatorColor = MobileColors.Muted.copy(alpha = 0.55f),
    focusedLabelColor = MobileColors.Accent,
    unfocusedLabelColor = MobileColors.Muted,
    cursorColor = MobileColors.Accent,
)

/** 分段页签 / 子分段：奶油底槽 + 选中卡片。 */
@Composable
internal fun AdbSegmented(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    icons: List<ImageVector?>? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(13.dp))
            .background(MobileColors.Cream)
            .border(1.dp, MobileColors.Line, RoundedCornerShape(13.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEachIndexed { index, label ->
            val active = index == selected
            Row(
                Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (active) MobileColors.Card else Color.Transparent)
                    .clickable { onSelect(index) },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val icon = icons?.getOrNull(index)
                if (icon != null) {
                    Icon(
                        icon,
                        null,
                        tint = if (active) MobileColors.Ink else MobileColors.Muted,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    label,
                    color = if (active) MobileColors.Ink else MobileColors.Muted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 错误提示条（可带一个「知道了 / 重试」文字按钮）。 */
@Composable
internal fun AdbErrorNote(
    text: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(13.dp))
            .background(MobileColors.Card)
            .border(1.dp, MobileColors.Danger.copy(alpha = 0.4f), RoundedCornerShape(13.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(MobileColors.Danger),
        )
        Spacer(Modifier.width(9.dp))
        Text(
            text,
            color = MobileColors.Ink,
            fontSize = 11.5.sp,
            lineHeight = 17.sp,
            modifier = Modifier.weight(1f),
        )
        if (!actionText.isNullOrBlank() && onAction != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                actionText,
                color = MobileColors.AccentText,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
    }
}

/** 已保存结果卡：截屏与录屏归档后展示文件名与保存位置。 */
@Composable
internal fun AdbSavedCard(saved: AdbConsole.SavedFile, subtitle: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MobileColors.Cream)
            .border(1.dp, MobileColors.Line, RoundedCornerShape(14.dp))
            .padding(horizontal = 11.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AdbIconSquare(
            Icons.Rounded.Check,
            MobileColors.AccentText,
            MobileColors.SoftAccent,
            size = 30.dp,
            radius = 9.dp,
            iconSize = 16.dp,
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                saved.name,
                color = MobileColors.Ink,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                subtitle,
                color = MobileColors.Muted,
                fontSize = 10.5.sp,
                lineHeight = 15.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 红果TV 安装包传输 / 安装进度条：概览卡与应用管理页共用。 */
@Composable
internal fun AdbTransferProgress(status: AdbLink.Status, modifier: Modifier = Modifier) {
    val progress by animateFloatAsState(
        targetValue = status.transferPercent.coerceAtLeast(0) / 100f,
        animationSpec = tween(160),
        label = "adbTransferProgress",
    )
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MobileColors.CanvasDeep)
            .border(1.dp, MobileColors.Line, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (status.installing) "正在电视上安装" else "传输安装包",
                color = MobileColors.Ink,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.weight(1f))
            if (status.installing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(15.dp),
                    strokeWidth = 2.dp,
                    color = MobileColors.Accent,
                )
            } else if (status.transferPercent >= 0) {
                Text(
                    "${status.transferPercent}%",
                    color = MobileColors.AccentText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(MobileColors.Line),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(if (status.installing) 1f else progress.coerceIn(0f, 1f))
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(MobileColors.Accent),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            when {
                status.installing -> "正在电视上安装，完成后可启动并配对，请稍候…"
                status.totalBytes > 0L -> buildString {
                    append(formatAdbMb(status.transferredBytes))
                    append(" / ")
                    append(formatAdbMb(status.totalBytes))
                    if (status.speedText.isNotBlank()) append(" · ").append(status.speedText)
                }
                else -> "正在准备安装包…"
            },
            color = MobileColors.Muted,
            fontSize = 11.sp,
        )
    }
}

internal fun formatAdbMb(bytes: Long): String =
    String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))

// ──────────────────────────────────────────────────────────────────────────────
// ADB 调试台主体：四页签（概览 / 终端 / 截屏录屏 / 管理）
// ──────────────────────────────────────────────────────────────────────────────

internal enum class AdbTab(val label: String) {
    OVERVIEW("概览"),
    TERMINAL("终端"),
    SCREEN("截屏录屏"),
    MANAGE("管理"),
}

@Composable
internal fun AdbConsolePane(
    tab: AdbTab,
    onTab: (AdbTab) -> Unit,
    status: AdbLink.Status,
    terminalState: AdbTerminalState,
    screenState: AdbScreenUiState,
    scope: CoroutineScope,
    onDisconnect: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenFiles: () -> Unit,
    onInstall: () -> Unit,
    onLaunch: () -> Unit,
    onRefresh: () -> Unit,
    onOpenInstaller: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        AdbSegmented(
            options = AdbTab.entries.map { it.label },
            selected = tab.ordinal,
            onSelect = { onTab(AdbTab.entries[it]) },
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            when (tab) {
                AdbTab.OVERVIEW -> AdbOverviewTab(
                    status = status,
                    onDisconnect = onDisconnect,
                    onInstall = onInstall,
                    onLaunch = onLaunch,
                    onRefresh = onRefresh,
                    onOpenInstaller = onOpenInstaller,
                )
                AdbTab.TERMINAL -> AdbTerminalTab(status = status, state = terminalState, scope = scope)
                AdbTab.SCREEN -> AdbScreenTab(state = screenState, scope = scope)
                AdbTab.MANAGE -> AdbManageTab(onOpenApps = onOpenApps, onOpenFiles = onOpenFiles)
            }
        }
    }
}

// ──────────────────────────────────────────────────────────────────────────────
// 概览：设备卡 → 健康状态（3 秒轮询）→ 设备信息 → 红果TV 安装与启动
// ──────────────────────────────────────────────────────────────────────────────

@Composable
private fun AdbOverviewTab(
    status: AdbLink.Status,
    onDisconnect: () -> Unit,
    onInstall: () -> Unit,
    onLaunch: () -> Unit,
    onRefresh: () -> Unit,
    onOpenInstaller: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var health by remember { mutableStateOf<AdbConsole.Health?>(null) }
    var healthError by remember { mutableStateOf("") }
    var manualSampling by remember { mutableStateOf(false) }
    var cpuTrace by remember { mutableStateOf<List<Int>>(emptyList()) }
    var memTrace by remember { mutableStateOf<List<Int>>(emptyList()) }
    var storageTrace by remember { mutableStateOf<List<Int>>(emptyList()) }
    var tempTrace by remember { mutableStateOf<List<Int>>(emptyList()) }
    var specs by remember { mutableStateOf<List<AdbConsole.InfoGroup>?>(null) }
    var specsError by remember { mutableStateOf("") }
    // 手动「立即采样」与 3 秒轮询可能同时触发；串行化避免同一次采样往趋势里追加两次。
    val healthSampleLock = remember { Mutex() }

    fun appendTrace(old: List<Int>, value: Int): List<Int> =
        if (value < 0) old else (old + value).takeLast(8)

    suspend fun sampleHealth() {
        healthSampleLock.withLock {
            AdbConsole.health()
                .onSuccess { h ->
                    health = h
                    healthError = ""
                    cpuTrace = appendTrace(cpuTrace, h.cpuPercent)
                    memTrace = appendTrace(memTrace, h.memPercent)
                    storageTrace = appendTrace(storageTrace, h.storagePercent)
                    tempTrace = appendTrace(tempTrace, h.tempC)
                }
                .onFailure { e ->
                    healthError = e.message?.takeIf { it.isNotBlank() } ?: "健康状态采样失败，请检查 ADB 连接"
                }
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            sampleHealth()
            delay(3_000L)
        }
    }

    LaunchedEffect(status.host, status.port) {
        AdbConsole.specs()
            .onSuccess {
                specs = it
                specsError = ""
            }
            .onFailure { e ->
                specs = emptyList()
                specsError = e.message?.takeIf { it.isNotBlank() } ?: "读取设备信息失败"
            }
    }

    val pal = LocalMobilePalette.current
    val okColor = if (pal.isDark) Color(0xFF4CC38A) else Color(0xFF279B65)
    val warnColor = if (pal.isDark) Color(0xFFE79B3A) else Color(0xFFB7791F)
    val base = Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp)
        .padding(bottom = 24.dp)

    Column(base, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AdbDeviceCard(status = status, uptimeText = health?.uptimeText.orEmpty(), onDisconnect = onDisconnect)
        AdbSectionHead(
            title = "健康状态",
            meta = "3 秒轮询",
            actionText = if (manualSampling) "采样中…" else "立即采样",
            onAction = {
                if (!manualSampling) {
                    manualSampling = true
                    scope.launch {
                        sampleHealth()
                        manualSampling = false
                        adbToast(context, "已重新采样 CPU / 内存 / 存储 / 温度")
                    }
                }
            },
        )
        val h = health
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AdbHealthCard(
                label = "CPU 占用",
                icon = Icons.Rounded.Memory,
                value = if (h != null && h.cpuPercent >= 0) "${h.cpuPercent}" else "--",
                unit = "%",
                sub = h?.cpuSpec?.ifBlank { "实时采样" } ?: "—",
                percent = h?.cpuPercent ?: -1,
                color = okColor,
                trace = cpuTrace,
                modifier = Modifier.weight(1f),
            )
            AdbHealthCard(
                label = "运行内存",
                icon = Icons.Rounded.Layers,
                value = if (h != null && h.memPercent >= 0) "${h.memPercent}" else "--",
                unit = "%",
                sub = if (h != null && h.memTotalMb > 0L) {
                    "已用 ${AdbConsole.formatSize(h.memUsedMb * 1024L * 1024L)} / ${AdbConsole.formatSize(h.memTotalMb * 1024L * 1024L)}"
                } else "—",
                percent = h?.memPercent ?: -1,
                color = MobileColors.Accent,
                trace = memTrace,
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AdbHealthCard(
                label = "机身存储",
                icon = Icons.Rounded.Storage,
                value = if (h != null && h.storagePercent >= 0) "${h.storagePercent}" else "--",
                unit = "%",
                sub = if (h != null && h.storageTotalGb > 0.0) {
                    String.format(
                        Locale.US,
                        "可用 %.1f / %.0f GB",
                        (h.storageTotalGb - h.storageUsedGb).coerceAtLeast(0.0),
                        h.storageTotalGb,
                    )
                } else "—",
                percent = h?.storagePercent ?: -1,
                color = okColor,
                trace = storageTrace,
                modifier = Modifier.weight(1f),
            )
            AdbHealthCard(
                label = "SoC 温度",
                icon = Icons.Rounded.Thermostat,
                value = if (h != null && h.tempC >= 0) "${h.tempC}" else "--",
                unit = "°C",
                sub = when {
                    h == null || h.tempC < 0 -> "—"
                    h.tempC > 65 -> "thermal_zone0 · 偏高"
                    else -> "thermal_zone0 · 正常"
                },
                percent = h?.tempC?.takeIf { it >= 0 } ?: -1,
                color = if (h != null && h.tempC > 65) MobileColors.Danger else warnColor,
                trace = tempTrace,
                modifier = Modifier.weight(1f),
            )
        }
        if (healthError.isNotBlank()) {
            AdbErrorNote(text = healthError)
        }

        AdbSectionHead(
            title = "设备信息",
            meta = "点按复制",
            actionText = "复制全部",
            onAction = {
                val groups = specs.orEmpty()
                if (groups.isEmpty()) {
                    adbToast(context, "设备信息尚未读取完成")
                } else {
                    val all = groups.flatMap { it.rows }.joinToString("\n") { "${it.first}: ${it.second}" }
                    adbCopy(context, all, "全部设备信息已复制")
                }
            },
        )
        when {
            specs == null -> AdbInfoPlaceholder("正在读取设备信息…")
            specsError.isNotBlank() -> AdbErrorNote(text = specsError, actionText = "重试", onAction = {
                specs = null
                specsError = ""
                scope.launch {
                    AdbConsole.specs()
                        .onSuccess { specs = it }
                        .onFailure { e ->
                            specs = emptyList()
                            specsError = e.message?.takeIf { it.isNotBlank() } ?: "读取设备信息失败"
                        }
                }
            })
            else -> specs.orEmpty().forEach { group ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .mobileCard(18.dp)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Text(
                        group.title,
                        color = MobileColors.AccentText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(2.dp))
                    group.rows.forEachIndexed { index, (key, value) ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { adbCopy(context, value, "已复制：$value") }
                                .padding(vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(key, color = MobileColors.Muted, fontSize = 11.5.sp, modifier = Modifier.width(88.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                value,
                                color = MobileColors.Ink,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.End,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (index < group.rows.lastIndex) AdbHairline()
                    }
                }
            }
        }

        AdbSectionHead(title = "电视端红果TV")
        AdbHongguoCard(
            status = status,
            onInstall = onInstall,
            onLaunch = onLaunch,
            onRefresh = onRefresh,
            onOpenInstaller = onOpenInstaller,
        )
    }
}

@Composable
private fun AdbDeviceCard(status: AdbLink.Status, uptimeText: String, onDisconnect: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .mobileCard(20.dp)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AdbIconSquare(
                Icons.Rounded.Tv,
                MobileColors.AccentText,
                MobileColors.SoftAccent,
                size = 38.dp,
                radius = 11.dp,
                iconSize = 20.dp,
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    buildString {
                        append(status.deviceModel.ifBlank { "Android TV" })
                        if (status.androidVersion.isNotBlank()) append(" · Android ${status.androidVersion}")
                    },
                    color = MobileColors.Ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    "${status.host}:${status.port}",
                    color = MobileColors.Muted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                )
            }
            Box(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(MobileColors.SoftAccent)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text("已连接", color = MobileColors.AccentText, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(12.dp))
        AdbHairline()
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "已开机运行 ${uptimeText.ifBlank { "…" }}",
                color = MobileColors.Muted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            AdbMiniButton(
                text = "断开 ADB",
                onClick = onDisconnect,
                icon = Icons.Rounded.PowerSettingsNew,
                danger = true,
            )
        }
    }
}

@Composable
private fun AdbHealthCard(
    label: String,
    icon: ImageVector,
    value: String,
    unit: String,
    sub: String,
    percent: Int,
    color: Color,
    trace: List<Int>,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .mobileCard(16.dp)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = MobileColors.InkSoft, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Icon(icon, null, tint = MobileColors.Muted, modifier = Modifier.size(13.dp))
        }
        Spacer(Modifier.height(7.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                value,
                color = MobileColors.Ink,
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = FontFamily.Monospace,
                lineHeight = 26.sp,
            )
            if (value != "--") {
                Text(
                    unit,
                    color = MobileColors.Muted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 2.dp, bottom = 3.dp),
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            sub,
            color = MobileColors.Muted,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        // 进度条固定占满整行；折线图放到下一行并固定预留高度，
        // 避免采样/重新采样时突现的 mini 折线挤压进度条宽度，导致四张卡片的条长短不一、错位。
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(CircleShape)
                .background(MobileColors.Cream),
        ) {
            if (percent > 0) {
                Box(
                    Modifier
                        .fillMaxWidth(percent.coerceIn(0, 100) / 100f)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(color),
                )
            }
        }
        Spacer(Modifier.height(5.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(16.dp),
        ) {
            // 只有至少 3 次采样且数值有变化才画趋势线：稳定值画出来是一条与进度条同色的细横线，
            // 容易误看成「第二条绿条」。数据平稳时改用灰色文字说明，折线本身也降低透明度并带采样点。
            if (trace.size >= 3 && trace.distinct().size >= 2) {
                AdbSparkline(
                    values = trace,
                    color = color,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (trace.size >= 2) {
                Text(
                    "趋势平稳 · 近 ${trace.size} 次",
                    color = MobileColors.Subtle,
                    fontSize = 9.sp,
                    modifier = Modifier.align(Alignment.CenterStart),
                )
            }
        }
    }
}

@Composable
private fun AdbSparkline(values: List<Int>, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val stroke = 1.4.dp.toPx()
        val inset = stroke / 2f + 1.5f
        val w = (size.width - inset * 2f).coerceAtLeast(1f)
        val h = (size.height - inset * 2f).coerceAtLeast(1f)
        val stepX = w / (values.size - 1).coerceAtLeast(1)
        val points = values.mapIndexed { index, v ->
            val ratio = v.coerceIn(0, 100) / 100f
            Offset(inset + index * stepX, inset + h - ratio * h)
        }
        // 淡淡的面积填充让它是「趋势图」而不是一条细绿条，和上方进度条有明确区分。
        val area = Path().apply {
            moveTo(points.first().x, inset + h)
            points.forEach { lineTo(it.x, it.y) }
            lineTo(points.last().x, inset + h)
            close()
        }
        drawPath(area, color.copy(alpha = 0.14f))
        points.forEachIndexed { index, point ->
            if (index > 0) {
                drawLine(
                    color = color.copy(alpha = 0.55f),
                    start = points[index - 1],
                    end = point,
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
            drawCircle(
                color = color.copy(alpha = 0.85f),
                radius = stroke * 0.95f,
                center = point,
            )
        }
    }
}

@Composable
private fun AdbInfoPlaceholder(text: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .mobileCard(18.dp)
            .padding(vertical = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = MobileColors.Muted, fontSize = 12.sp)
    }
}

@Composable
private fun AdbHongguoCard(
    status: AdbLink.Status,
    onInstall: () -> Unit,
    onLaunch: () -> Unit,
    onRefresh: () -> Unit,
    onOpenInstaller: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .mobileCard(20.dp)
            .padding(15.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AdbIconSquare(
                Icons.Rounded.Download,
                MobileColors.AccentText,
                MobileColors.SoftAccent,
                size = 34.dp,
                radius = 10.dp,
                iconSize = 17.dp,
            )
            Spacer(Modifier.width(9.dp))
            Text("红果TV 安装与启动", color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            when {
                status.appInstalled -> AdbMiniBadge("已安装", accent = true)
                status.installBlocked -> AdbMiniBadge("需电视确认")
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            when {
                status.appInstalled -> "电视已安装红果TV，可启动后回「连接电视」配对解锁视频流转与数据同步。"
                status.installBlocked && status.installerOpened ->
                    "电视系统拦截了 ADB 安装，已在电视上打开系统安装界面，请用遥控器确认。"
                status.installBlocked ->
                    "电视系统拦截了 ADB 安装，APK 已推送到电视本地目录，可点下方「在电视上打开安装」或在文件管理中打开。"
                status.installerOpened ->
                    "ADB 静默安装未完成，已在电视上打开系统安装界面，请用遥控器确认。"
                else -> "把当前安装包推送到电视 /sdcard/Download/红果TV/ 并尝试安装。"
            },
            color = MobileColors.Muted,
            fontSize = 11.5.sp,
            lineHeight = 17.sp,
        )
        if (status.transferring || status.installing) {
            Spacer(Modifier.height(12.dp))
            AdbTransferProgress(status)
        }
        if (!status.appInstalled && !status.busy && status.apkPathOnTv.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MobileColors.SoftAccent)
                    .border(1.dp, MobileColors.AccentBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    "本地安装路径：${status.apkPathOnTv}\n" + if (status.installerOpened) {
                        "已在电视上唤起系统安装器，请用遥控器确认；若界面被关闭，可点下方按钮重新打开。"
                    } else {
                        "可点下方「在电视上打开安装」唤起系统安装器，也可在电视「文件管理」中打开，装完点刷新。"
                    },
                    color = MobileColors.AccentText,
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp,
                )
            }
            Spacer(Modifier.height(8.dp))
            AdbGhostButton(
                text = if (status.installerOpened) "再次在电视上打开安装" else "在电视上打开安装",
                onClick = onOpenInstaller,
                icon = Icons.Rounded.Tv,
                enabled = !status.busy,
                modifier = Modifier.fillMaxWidth(),
                height = 44.dp,
                fontSize = 12.5.sp,
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (status.appInstalled) {
                AdbAccentButton(
                    text = "启动红果TV",
                    onClick = onLaunch,
                    icon = Icons.Rounded.PlayArrow,
                    enabled = !status.busy,
                    modifier = Modifier.weight(1f),
                    height = 44.dp,
                    fontSize = 12.5.sp,
                )
            } else {
                AdbAccentButton(
                    text = if (status.busy) "处理中…" else "推送并安装",
                    onClick = onInstall,
                    icon = Icons.Rounded.UploadFile,
                    enabled = !status.busy,
                    modifier = Modifier.weight(1f),
                    height = 44.dp,
                    fontSize = 12.5.sp,
                )
            }
            AdbGhostButton(
                text = "刷新状态",
                onClick = onRefresh,
                icon = Icons.Rounded.Refresh,
                enabled = !status.busy,
                height = 44.dp,
                fontSize = 12.5.sp,
            )
        }
    }
}

// ──────────────────────────────────────────────────────────────────────────────
// 管理：应用管理 / 文件管理入口
// ──────────────────────────────────────────────────────────────────────────────

@Composable
private fun AdbManageTab(onOpenApps: () -> Unit, onOpenFiles: () -> Unit) {
    var storage by remember { mutableStateOf<AdbConsole.Storage?>(null) }
    LaunchedEffect(Unit) {
        AdbConsole.storage("/sdcard").onSuccess { storage = it }
    }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AdbSectionHead(title = "电视上的内容", meta = "均可读可写")
        AdbManageCard(
            icon = Icons.Rounded.Apps,
            title = "应用管理",
            subtitle = "查看应用信息，启动、停止、停用与卸载",
            stat = null,
            onClick = onOpenApps,
        )
        AdbManageCard(
            icon = Icons.Rounded.FolderOpen,
            title = "文件管理",
            subtitle = "浏览存储，上传、拉取与删除",
            stat = storage?.takeIf { it.totalBytes > 0L }?.let { s ->
                String.format(
                    Locale.US,
                    "%.1f / %.0f GB",
                    s.usedBytes / (1024.0 * 1024.0 * 1024.0),
                    s.totalBytes / (1024.0 * 1024.0 * 1024.0),
                )
            },
            onClick = onOpenFiles,
        )
        Text(
            "停用应用、卸载应用、删除文件等操作会在执行前二次确认；列表实时读取自电视，不经过云端。",
            color = MobileColors.Subtle,
            fontSize = 11.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(horizontal = 3.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun AdbManageCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    stat: String?,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .mobileCard(18.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AdbIconSquare(
            icon,
            MobileColors.AccentText,
            MobileColors.SoftAccent,
            size = 46.dp,
            radius = 13.dp,
            iconSize = 22.dp,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = MobileColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(3.dp))
            Text(subtitle, color = MobileColors.Muted, fontSize = 11.sp, lineHeight = 16.sp)
        }
        if (!stat.isNullOrBlank()) {
            Spacer(Modifier.width(8.dp))
            Text(
                stat,
                color = MobileColors.Muted,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(6.dp))
        Icon(Icons.Rounded.ChevronRight, null, tint = MobileColors.Subtle, modifier = Modifier.size(16.dp))
    }
}
